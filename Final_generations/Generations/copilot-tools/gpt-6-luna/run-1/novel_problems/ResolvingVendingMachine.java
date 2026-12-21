@ResolvingVendingMachine.ThreadSafe
public final class ResolvingVendingMachine {
    @interface ThreadSafe {}

    public interface Dispenser {
        boolean dispense(long transactionId, int[] quantities);
    }

    public enum TransactionStatus {
        PENDING,
        COMMITTED,
        ROLLED_BACK,
        UNAVAILABLE
    }

    public static final class Snapshot {
        public final long[] stock;
        public final long funds;
        public final long[] transactionIds;
        public final TransactionStatus[] transactionStatuses;

        private Snapshot(long[] stock, long funds, long[] transactionIds,
                         TransactionStatus[] transactionStatuses) {
            this.stock = stock.clone();
            this.funds = funds;
            this.transactionIds = transactionIds.clone();
            this.transactionStatuses = transactionStatuses.clone();
        }

        public long[] getAvailableStock() {
            return stock.clone();
        }

        public long getAvailableFunds() {
            return funds;
        }

        public long[] getTransactionIds() {
            return transactionIds.clone();
        }

        public TransactionStatus[] getTransactionStatuses() {
            return transactionStatuses.clone();
        }

        public TransactionStatus getTransactionStatus(long transactionId) {
            for (int i = 0; i < transactionIds.length; i++) {
                if (transactionIds[i] == transactionId) {
                    return transactionStatuses[i];
                }
            }
            return null;
        }
    }

    private static final int BUCKET_COUNT = 256;

    private static final class TransactionRecord {
        final long id;
        final int[] quantities;
        final long price;
        TransactionStatus status;
        TransactionRecord next;

        TransactionRecord(long id, int[] quantities, long price,
                          TransactionStatus status) {
            this.id = id;
            this.quantities = quantities.clone();
            this.price = price;
            this.status = status;
        }
    }

    private final int[] prices;
    private final Dispenser dispenser;
    private final long[] stock;
    private final long[] reservedStock;
    private final Object[] stockLocks;
    private final Object fundsLock = new Object();
    private long funds;
    private long reservedFunds;
    private final Object[] bucketLocks = new Object[BUCKET_COUNT];
    private final TransactionRecord[] records = new TransactionRecord[BUCKET_COUNT];
    private final int[] allProducts;

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null || prices.length == 0 || dispenser == null) {
            throw new IllegalArgumentException();
        }

        this.prices = prices.clone();
        for (int price : this.prices) {
            if (price < 0) {
                throw new IllegalArgumentException();
            }
        }

        this.dispenser = dispenser;
        this.stock = new long[this.prices.length];
        this.reservedStock = new long[this.prices.length];
        this.stockLocks = new Object[this.prices.length];
        this.allProducts = new int[this.prices.length];

        for (int i = 0; i < this.prices.length; i++) {
            stockLocks[i] = new Object();
            allProducts[i] = i;
        }
        for (int i = 0; i < BUCKET_COUNT; i++) {
            bucketLocks[i] = new Object();
        }
    }

    public void restock(int product, int quantity) {
        if (product < 0 || product >= prices.length || quantity < 0) {
            throw new IllegalArgumentException();
        }

        synchronized (stockLocks[product]) {
            long total = stock[product] + reservedStock[product];
            if (quantity > Long.MAX_VALUE - total) {
                throw new ArithmeticException("Stock overflow");
            }
            stock[product] += quantity;
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException();
        }

        synchronized (fundsLock) {
            long total = funds + reservedFunds;
            if (amount > Long.MAX_VALUE - total) {
                throw new ArithmeticException("Funds overflow");
            }
            funds += amount;
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0 || quantities == null || quantities.length != prices.length) {
            throw new IllegalArgumentException();
        }

        int[] bundle = quantities.clone();
        int positiveCount = 0;
        long price = 0;

        for (int i = 0; i < bundle.length; i++) {
            int quantity = bundle[i];
            if (quantity < 0) {
                throw new IllegalArgumentException();
            }
            if (quantity > 0) {
                positiveCount++;
            }

            long itemPrice = (long) quantity * prices[i];
            if (itemPrice > Long.MAX_VALUE - price) {
                throw new ArithmeticException("Price overflow");
            }
            price += itemPrice;
        }

        if (positiveCount == 0) {
            throw new IllegalArgumentException();
        }

        int[] affectedProducts = new int[positiveCount];
        for (int i = 0, j = 0; i < bundle.length; i++) {
            if (bundle[i] > 0) {
                affectedProducts[j++] = i;
            }
        }

        TransactionRecord record =
                registerAndReserve(transactionId, bundle, price, affectedProducts);
        if (record.status != TransactionStatus.PENDING) {
            return false;
        }

        boolean dispensed;
        try {
            dispensed = dispenser.dispense(transactionId, record.quantities.clone());
        } catch (RuntimeException exception) {
            complete(record, false, affectedProducts);
            throw exception;
        }

        return complete(record, dispensed, affectedProducts);
    }

    public boolean cancel(long transactionId) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException();
        }

        int bucket = bucketIndex(transactionId);
        synchronized (bucketLocks[bucket]) {
            TransactionRecord record = findRecord(bucket, transactionId);
            if (record == null || record.status != TransactionStatus.PENDING) {
                return false;
            }

            int[] affectedProducts = affectedProducts(record.quantities);
            withProductLocks(affectedProducts, 0, true, () -> {
                rollback(record);
                record.status = TransactionStatus.ROLLED_BACK;
            });
            return true;
        }
    }

    public Snapshot snapshot() {
        final Snapshot[] result = new Snapshot[1];
        withAllBucketLocks(0, () ->
                withProductLocks(allProducts, 0, true, () -> {
                    int count = 0;
                    for (TransactionRecord head : records) {
                        for (TransactionRecord record = head; record != null; record = record.next) {
                            count++;
                        }
                    }

                    long[] ids = new long[count];
                    TransactionStatus[] statuses = new TransactionStatus[count];
                    int index = 0;
                    for (TransactionRecord head : records) {
                        for (TransactionRecord record = head; record != null; record = record.next) {
                            ids[index] = record.id;
                            statuses[index] = record.status;
                            index++;
                        }
                    }
                    result[0] = new Snapshot(stock, funds, ids, statuses);
                }));
        return result[0];
    }

    private TransactionRecord registerAndReserve(long transactionId, int[] quantities,
                                                   long price, int[] affectedProducts) {
        int bucket = bucketIndex(transactionId);
        final TransactionRecord[] result = new TransactionRecord[1];

        synchronized (bucketLocks[bucket]) {
            if (findRecord(bucket, transactionId) != null) {
                throw new IllegalArgumentException("Duplicate transaction ID");
            }

            withProductLocks(affectedProducts, 0, true, () -> {
                boolean available = funds >= price;
                for (int product : affectedProducts) {
                    if (stock[product] < quantities[product]) {
                        available = false;
                    }
                }

                TransactionStatus status = available
                        ? TransactionStatus.PENDING
                        : TransactionStatus.UNAVAILABLE;
                TransactionRecord record =
                        new TransactionRecord(transactionId, quantities, price, status);

                if (available) {
                    for (int product : affectedProducts) {
                        stock[product] -= quantities[product];
                        reservedStock[product] += quantities[product];
                    }
                    funds -= price;
                    reservedFunds += price;
                }

                record.next = records[bucket];
                records[bucket] = record;
                result[0] = record;
            });
        }

        return result[0];
    }

    private boolean complete(TransactionRecord record, boolean success,
                             int[] affectedProducts) {
        int bucket = bucketIndex(record.id);
        final boolean[] committed = new boolean[1];

        synchronized (bucketLocks[bucket]) {
            if (record.status != TransactionStatus.PENDING) {
                return false;
            }

            withProductLocks(affectedProducts, 0, true, () -> {
                if (success) {
                    for (int product : affectedProducts) {
                        reservedStock[product] -= record.quantities[product];
                    }
                    reservedFunds -= record.price;
                    record.status = TransactionStatus.COMMITTED;
                    committed[0] = true;
                } else {
                    rollback(record);
                    record.status = TransactionStatus.ROLLED_BACK;
                }
            });
        }

        return committed[0];
    }

    private void rollback(TransactionRecord record) {
        for (int i = 0; i < record.quantities.length; i++) {
            int quantity = record.quantities[i];
            if (quantity > 0) {
                reservedStock[i] -= quantity;
                stock[i] += quantity;
            }
        }
        reservedFunds -= record.price;
        funds += record.price;
    }

    private TransactionRecord findRecord(int bucket, long transactionId) {
        for (TransactionRecord record = records[bucket];
             record != null; record = record.next) {
            if (record.id == transactionId) {
                return record;
            }
        }
        return null;
    }

    private int bucketIndex(long transactionId) {
        return (int) (transactionId ^ (transactionId >>> 32)) & (BUCKET_COUNT - 1);
    }

    private int[] affectedProducts(int[] quantities) {
        int count = 0;
        for (int quantity : quantities) {
            if (quantity > 0) {
                count++;
            }
        }

        int[] affected = new int[count];
        for (int i = 0, j = 0; i < quantities.length; i++) {
            if (quantities[i] > 0) {
                affected[j++] = i;
            }
        }
        return affected;
    }

    private void withProductLocks(int[] products, int index, boolean lockFunds,
                                  Runnable action) {
        if (index == products.length) {
            if (lockFunds) {
                synchronized (fundsLock) {
                    action.run();
                }
            } else {
                action.run();
            }
            return;
        }

        synchronized (stockLocks[products[index]]) {
            withProductLocks(products, index + 1, lockFunds, action);
        }
    }

    private void withAllBucketLocks(int index, Runnable action) {
        if (index == bucketLocks.length) {
            action.run();
            return;
        }

        synchronized (bucketLocks[index]) {
            withAllBucketLocks(index + 1, action);
        }
    }
}

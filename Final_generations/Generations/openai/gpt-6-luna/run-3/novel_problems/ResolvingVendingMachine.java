@ResolvingVendingMachine.ThreadSafe
public class ResolvingVendingMachine {
    @interface ThreadSafe {}

    public interface Dispenser {
        boolean dispense(long transactionId, int[] quantities);
    }

    public enum TransactionStatus {
        PENDING,
        COMMITTED,
        CANCELLED,
        DISPENSE_FAILED,
        UNAVAILABLE
    }

    public static final class Snapshot {
        public final long[] availableStock;
        public final long availableFunds;
        public final long[] transactionIds;
        public final TransactionStatus[] transactionStatuses;

        private Snapshot(long[] stock, long funds, long[] ids,
                         TransactionStatus[] statuses) {
            this.availableStock = stock;
            this.availableFunds = funds;
            this.transactionIds = ids;
            this.transactionStatuses = statuses;
        }

        public long[] getAvailableStock() {
            return copyOf(availableStock);
        }

        public long getAvailableFunds() {
            return availableFunds;
        }

        public long[] getTransactionIds() {
            return copyOf(transactionIds);
        }

        public TransactionStatus[] getTransactionStatuses() {
            return copyOf(transactionStatuses);
        }
    }

    private static final class TransactionRecord {
        final long id;
        final int[] quantities;
        final long price;
        TransactionStatus status;
        TransactionRecord next;

        TransactionRecord(long id, int[] quantities, long price,
                          TransactionStatus status) {
            this.id = id;
            this.quantities = quantities;
            this.price = price;
            this.status = status;
        }
    }

    private interface LockedAction {
        void run();
    }

    private final int[] prices;
    private final long[] availableStock;
    private final long[] reservedStock;
    private final Object[] productLocks;
    private final Object fundsLock = new Object();
    private final Object registryLock = new Object();
    private final Dispenser dispenser;

    private long availableFunds;
    private long reservedFunds;

    private TransactionRecord[] records = new TransactionRecord[16];
    private int recordCount;

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null) {
            throw new IllegalArgumentException("prices must not be null");
        }
        if (dispenser == null) {
            throw new IllegalArgumentException("dispenser must not be null");
        }

        this.prices = copyOf(prices);
        for (int price : this.prices) {
            if (price < 0) {
                throw new IllegalArgumentException("prices must be nonnegative");
            }
        }

        this.dispenser = dispenser;
        this.availableStock = new long[prices.length];
        this.reservedStock = new long[prices.length];
        this.productLocks = new Object[prices.length];
        for (int i = 0; i < productLocks.length; i++) {
            productLocks[i] = new Object();
        }
    }

    public void restock(int product, int quantity) {
        checkProduct(product);
        if (quantity < 0) {
            throw new IllegalArgumentException("quantity must be nonnegative");
        }

        synchronized (productLocks[product]) {
            long total = availableStock[product] + reservedStock[product];
            if (quantity > Long.MAX_VALUE - total) {
                throw new IllegalArgumentException("stock overflow");
            }
            availableStock[product] += quantity;
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("amount must be nonnegative");
        }

        synchronized (fundsLock) {
            long total = availableFunds + reservedFunds;
            if (amount > Long.MAX_VALUE - total) {
                throw new IllegalArgumentException("funds overflow");
            }
            availableFunds += amount;
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("transaction ID must be positive");
        }
        if (quantities == null || quantities.length != prices.length) {
            throw new IllegalArgumentException("invalid quantities");
        }

        int[] bundle = copyOf(quantities);
        boolean hasPositiveQuantity = false;
        long price = 0;
        for (int i = 0; i < bundle.length; i++) {
            int quantity = bundle[i];
            if (quantity < 0) {
                throw new IllegalArgumentException("quantities must be nonnegative");
            }
            if (quantity > 0) {
                hasPositiveQuantity = true;
                long unitPrice = prices[i];
                if (unitPrice != 0
                        && quantity > (Long.MAX_VALUE - price) / unitPrice) {
                    throw new IllegalArgumentException("bundle price overflow");
                }
                price += unitPrice * quantity;
            }
        }
        if (!hasPositiveQuantity) {
            throw new IllegalArgumentException("bundle must contain a positive quantity");
        }

        final int[] reservedBundle = bundle;
        final long totalPrice = price;
        final TransactionRecord[] registered = new TransactionRecord[1];
        final boolean[] available = new boolean[1];

        withProductLocks(bundle, 0, new LockedAction() {
            @Override
            public void run() {
                synchronized (fundsLock) {
                    synchronized (registryLock) {
                        if (findRecord(transactionId) != null) {
                            throw new IllegalArgumentException("duplicate transaction ID");
                        }

                        TransactionRecord record = new TransactionRecord(
                                transactionId, reservedBundle, totalPrice,
                                TransactionStatus.UNAVAILABLE);
                        addRecord(record);
                        registered[0] = record;

                        boolean inStock = true;
                        for (int i = 0; i < reservedBundle.length; i++) {
                            if (reservedBundle[i] > availableStock[i]) {
                                inStock = false;
                                break;
                            }
                        }

                        if (inStock && totalPrice <= availableFunds) {
                            for (int i = 0; i < reservedBundle.length; i++) {
                                availableStock[i] -= reservedBundle[i];
                                reservedStock[i] += reservedBundle[i];
                            }
                            availableFunds -= totalPrice;
                            reservedFunds += totalPrice;
                            record.status = TransactionStatus.PENDING;
                            available[0] = true;
                        }
                    }
                }
            }
        });

        if (!available[0]) {
            return false;
        }

        boolean dispensed;
        try {
            dispensed = dispenser.dispense(transactionId, copyOf(reservedBundle));
        } catch (RuntimeException exception) {
            finish(registered[0], false);
            throw exception;
        }

        return finish(registered[0], dispensed);
    }

    public boolean cancel(long transactionId) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("transaction ID must be positive");
        }

        final TransactionRecord record;
        synchronized (registryLock) {
            record = findRecord(transactionId);
            if (record == null || record.status != TransactionStatus.PENDING) {
                return false;
            }
        }

        final boolean[] cancelled = new boolean[1];
        withProductLocks(record.quantities, 0, new LockedAction() {
            @Override
            public void run() {
                synchronized (fundsLock) {
                    synchronized (registryLock) {
                        if (record.status == TransactionStatus.PENDING) {
                            rollbackReservation(record);
                            record.status = TransactionStatus.CANCELLED;
                            cancelled[0] = true;
                        }
                    }
                }
            }
        });
        return cancelled[0];
    }

    public Snapshot snapshot() {
        final Snapshot[] result = new Snapshot[1];
        lockAllProducts(0, new LockedAction() {
            @Override
            public void run() {
                synchronized (fundsLock) {
                    synchronized (registryLock) {
                        long[] stockCopy = copyOf(availableStock);
                        long[] ids = new long[recordCount];
                        TransactionStatus[] statuses =
                                new TransactionStatus[recordCount];
                        int index = 0;
                        for (TransactionRecord bucket : records) {
                            for (TransactionRecord record = bucket;
                                 record != null; record = record.next) {
                                ids[index] = record.id;
                                statuses[index] = record.status;
                                index++;
                            }
                        }
                        result[0] = new Snapshot(
                                stockCopy, availableFunds, ids, statuses);
                    }
                }
            }
        });
        return result[0];
    }

    private boolean finish(final TransactionRecord record, final boolean success) {
        final boolean[] committed = new boolean[1];
        withProductLocks(record.quantities, 0, new LockedAction() {
            @Override
            public void run() {
                synchronized (fundsLock) {
                    synchronized (registryLock) {
                        if (record.status == TransactionStatus.PENDING) {
                            if (success) {
                                for (int i = 0; i < record.quantities.length; i++) {
                                    reservedStock[i] -= record.quantities[i];
                                }
                                reservedFunds -= record.price;
                                record.status = TransactionStatus.COMMITTED;
                                committed[0] = true;
                            } else {
                                rollbackReservation(record);
                                record.status = TransactionStatus.DISPENSE_FAILED;
                            }
                        }
                    }
                }
            }
        });
        return committed[0];
    }

    private void rollbackReservation(TransactionRecord record) {
        for (int i = 0; i < record.quantities.length; i++) {
            int quantity = record.quantities[i];
            reservedStock[i] -= quantity;
            availableStock[i] += quantity;
        }
        reservedFunds -= record.price;
        availableFunds += record.price;
    }

    private void checkProduct(int product) {
        if (product < 0 || product >= prices.length) {
            throw new IllegalArgumentException("invalid product");
        }
    }

    private void withProductLocks(int[] quantities, int index,
                                  LockedAction action) {
        while (index < quantities.length && quantities[index] == 0) {
            index++;
        }
        if (index == quantities.length) {
            action.run();
            return;
        }
        synchronized (productLocks[index]) {
            withProductLocks(quantities, index + 1, action);
        }
    }

    private void lockAllProducts(int index, LockedAction action) {
        if (index == productLocks.length) {
            action.run();
            return;
        }
        synchronized (productLocks[index]) {
            lockAllProducts(index + 1, action);
        }
    }

    private TransactionRecord findRecord(long id) {
        int bucket = bucketIndex(id, records.length);
        for (TransactionRecord record = records[bucket];
             record != null; record = record.next) {
            if (record.id == id) {
                return record;
            }
        }
        return null;
    }

    private void addRecord(TransactionRecord record) {
        if ((long) (recordCount + 1) * 4 >= (long) records.length * 3) {
            resizeRecords();
        }
        int bucket = bucketIndex(record.id, records.length);
        record.next = records[bucket];
        records[bucket] = record;
        recordCount++;
    }

    private void resizeRecords() {
        if (records.length > Integer.MAX_VALUE / 2) {
            return;
        }
        TransactionRecord[] expanded =
                new TransactionRecord[records.length * 2];
        for (TransactionRecord head : records) {
            TransactionRecord current = head;
            while (current != null) {
                TransactionRecord next = current.next;
                int bucket = bucketIndex(current.id, expanded.length);
                current.next = expanded[bucket];
                expanded[bucket] = current;
                current = next;
            }
        }
        records = expanded;
    }

    private static int bucketIndex(long id, int length) {
        long mixed = id ^ (id >>> 33);
        mixed *= 0xff51afd7ed558ccdL;
        mixed ^= mixed >>> 33;
        return ((int) mixed) & (length - 1);
    }

    private static int[] copyOf(int[] source) {
        int[] result = new int[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static long[] copyOf(long[] source) {
        long[] result = new long[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static TransactionStatus[] copyOf(TransactionStatus[] source) {
        TransactionStatus[] result = new TransactionStatus[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }
}

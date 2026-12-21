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
        CANCELLED,
        UNAVAILABLE
    }

    public static final class Snapshot {
        private final int[] availableStock;
        private final long availableFunds;
        private final long[] transactionIds;
        private final TransactionStatus[] transactionStatuses;

        private Snapshot(int[] availableStock, long availableFunds,
                         long[] transactionIds, TransactionStatus[] transactionStatuses) {
            this.availableStock = availableStock.clone();
            this.availableFunds = availableFunds;
            this.transactionIds = transactionIds.clone();
            this.transactionStatuses = transactionStatuses.clone();
        }

        public int[] availableStock() {
            return availableStock.clone();
        }

        public long availableFunds() {
            return availableFunds;
        }

        public long[] transactionIds() {
            return transactionIds.clone();
        }

        public TransactionStatus[] transactionStatuses() {
            return transactionStatuses.clone();
        }

        public TransactionStatus statusFor(long transactionId) {
            for (int i = 0; i < transactionIds.length; i++) {
                if (transactionIds[i] == transactionId) {
                    return transactionStatuses[i];
                }
            }
            return null;
        }
    }

    private interface LockedAction {
        void run();
    }

    private static final class TransactionRecord {
        private final long id;
        private final int[] quantities;
        private final long price;
        private TransactionStatus status;

        private TransactionRecord(long id, int[] quantities, long price) {
            this.id = id;
            this.quantities = quantities.clone();
            this.price = price;
            this.status = TransactionStatus.PENDING;
        }
    }

    private final int[] prices;
    private final int[] availableStock;
    private final int[] reservedStock;
    private final Object[] productLocks;
    private final Object fundsLock = new Object();
    private final Object registryLock = new Object();
    private final Dispenser dispenser;

    private long availableFunds;
    private long reservedFunds;
    private TransactionRecord[] records = new TransactionRecord[16];
    private int recordCount;

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null || dispenser == null) {
            throw new IllegalArgumentException("Prices and dispenser must not be null");
        }

        this.prices = prices.clone();
        for (int price : this.prices) {
            if (price < 0) {
                throw new IllegalArgumentException("Prices must be nonnegative");
            }
        }

        this.dispenser = dispenser;
        this.availableStock = new int[this.prices.length];
        this.reservedStock = new int[this.prices.length];
        this.productLocks = new Object[this.prices.length];
        for (int i = 0; i < this.productLocks.length; i++) {
            this.productLocks[i] = new Object();
        }
    }

    public void restock(int product, int quantity) {
        if (product < 0 || product >= prices.length) {
            throw new IllegalArgumentException("Invalid product");
        }
        if (quantity < 0) {
            throw new IllegalArgumentException("Quantity must be nonnegative");
        }

        synchronized (productLocks[product]) {
            long totalStock = (long) availableStock[product] + reservedStock[product];
            if (quantity > Integer.MAX_VALUE - totalStock) {
                throw new ArithmeticException("Stock overflow");
            }
            availableStock[product] += quantity;
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Amount must be nonnegative");
        }

        synchronized (fundsLock) {
            long totalFunds = availableFunds + reservedFunds;
            if (amount > Long.MAX_VALUE - totalFunds) {
                throw new ArithmeticException("Funds overflow");
            }
            availableFunds += amount;
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("Transaction ID must be positive");
        }
        if (quantities == null || quantities.length != prices.length) {
            throw new IllegalArgumentException("Bundle must contain one quantity per product");
        }

        int[] bundle = quantities.clone();
        int positiveCount = 0;
        long cost = 0;
        for (int i = 0; i < bundle.length; i++) {
            int quantity = bundle[i];
            if (quantity < 0) {
                throw new IllegalArgumentException("Quantities must be nonnegative");
            }
            if (quantity > 0) {
                positiveCount++;
                long price = prices[i];
                if (price != 0 && quantity > Long.MAX_VALUE / price) {
                    throw new ArithmeticException("Bundle price overflow");
                }
                long productCost = price * quantity;
                if (productCost > Long.MAX_VALUE - cost) {
                    throw new ArithmeticException("Bundle price overflow");
                }
                cost += productCost;
            }
        }
        if (positiveCount == 0) {
            throw new IllegalArgumentException("Bundle must contain a positive quantity");
        }

        int[] lockedProducts = new int[positiveCount];
        for (int i = 0, j = 0; i < bundle.length; i++) {
            if (bundle[i] > 0) {
                lockedProducts[j++] = i;
            }
        }

        final TransactionRecord[] transaction = new TransactionRecord[1];
        final boolean[] reserved = new boolean[1];

        withProductLocks(lockedProducts, 0, new LockedAction() {
            @Override
            public void run() {
                synchronized (registryLock) {
                    if (findRecord(transactionId) != null) {
                        throw new IllegalArgumentException("Transaction ID has already been used");
                    }

                    TransactionRecord record = new TransactionRecord(transactionId, bundle, cost);
                    appendRecord(record);
                    transaction[0] = record;

                    boolean available = availableFunds >= cost;
                    for (int i = 0; available && i < bundle.length; i++) {
                        if (availableStock[i] < bundle[i]) {
                            available = false;
                        }
                    }

                    if (!available) {
                        record.status = TransactionStatus.UNAVAILABLE;
                        return;
                    }

                    for (int i = 0; i < bundle.length; i++) {
                        availableStock[i] -= bundle[i];
                        reservedStock[i] += bundle[i];
                    }
                    availableFunds -= cost;
                    reservedFunds += cost;
                    reserved[0] = true;
                }
            }
        });

        if (!reserved[0]) {
            return false;
        }

        boolean dispensed;
        try {
            dispensed = dispenser.dispense(transactionId, bundle.clone());
        } catch (RuntimeException exception) {
            finish(transaction[0], false);
            throw exception;
        }

        return finish(transaction[0], dispensed);
    }

    public boolean cancel(long transactionId) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("Transaction ID must be positive");
        }

        TransactionRecord record;
        synchronized (registryLock) {
            record = findRecord(transactionId);
        }
        if (record == null) {
            return false;
        }

        final boolean[] cancelled = new boolean[1];
        withProductLocks(productsIn(record.quantities), 0, new LockedAction() {
            @Override
            public void run() {
                synchronized (registryLock) {
                    if (record.status != TransactionStatus.PENDING) {
                        return;
                    }
                    rollback(record, TransactionStatus.CANCELLED);
                    cancelled[0] = true;
                }
            }
        });
        return cancelled[0];
    }

    public Snapshot snapshot() {
        int[] allProducts = new int[prices.length];
        for (int i = 0; i < allProducts.length; i++) {
            allProducts[i] = i;
        }

        final Snapshot[] result = new Snapshot[1];
        withProductLocks(allProducts, 0, new LockedAction() {
            @Override
            public void run() {
                synchronized (registryLock) {
                    long[] ids = new long[recordCount];
                    TransactionStatus[] statuses = new TransactionStatus[recordCount];
                    for (int i = 0; i < recordCount; i++) {
                        ids[i] = records[i].id;
                        statuses[i] = records[i].status;
                    }
                    result[0] = new Snapshot(availableStock, availableFunds, ids, statuses);
                }
            }
        });
        return result[0];
    }

    private boolean finish(TransactionRecord record, boolean success) {
        final boolean[] committed = new boolean[1];
        withProductLocks(productsIn(record.quantities), 0, new LockedAction() {
            @Override
            public void run() {
                synchronized (registryLock) {
                    if (record.status != TransactionStatus.PENDING) {
                        return;
                    }
                    if (success) {
                        for (int i = 0; i < record.quantities.length; i++) {
                            reservedStock[i] -= record.quantities[i];
                        }
                        reservedFunds -= record.price;
                        record.status = TransactionStatus.COMMITTED;
                        committed[0] = true;
                    } else {
                        rollback(record, TransactionStatus.ROLLED_BACK);
                    }
                }
            }
        });
        return committed[0];
    }

    private void rollback(TransactionRecord record, TransactionStatus finalStatus) {
        for (int i = 0; i < record.quantities.length; i++) {
            int quantity = record.quantities[i];
            availableStock[i] += quantity;
            reservedStock[i] -= quantity;
        }
        availableFunds += record.price;
        reservedFunds -= record.price;
        record.status = finalStatus;
    }

    private int[] productsIn(int[] quantities) {
        int count = 0;
        for (int quantity : quantities) {
            if (quantity > 0) {
                count++;
            }
        }
        int[] products = new int[count];
        for (int i = 0, j = 0; i < quantities.length; i++) {
            if (quantities[i] > 0) {
                products[j++] = i;
            }
        }
        return products;
    }

    private TransactionRecord findRecord(long transactionId) {
        for (int i = 0; i < recordCount; i++) {
            if (records[i].id == transactionId) {
                return records[i];
            }
        }
        return null;
    }

    private void appendRecord(TransactionRecord record) {
        if (recordCount == records.length) {
            int newLength = records.length <= Integer.MAX_VALUE / 2
                    ? records.length * 2
                    : Integer.MAX_VALUE;
            if (newLength <= records.length) {
                throw new IllegalStateException("Transaction registry is full");
            }
            TransactionRecord[] expanded = new TransactionRecord[newLength];
            System.arraycopy(records, 0, expanded, 0, recordCount);
            records = expanded;
        }
        records[recordCount++] = record;
    }

    private void withProductLocks(int[] products, int index, LockedAction action) {
        if (index == products.length) {
            synchronized (fundsLock) {
                action.run();
            }
            return;
        }

        synchronized (productLocks[products[index]]) {
            withProductLocks(products, index + 1, action);
        }
    }
}

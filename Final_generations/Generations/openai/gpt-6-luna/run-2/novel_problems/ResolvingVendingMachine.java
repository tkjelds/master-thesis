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
        public final long[] availableStock;
        public final long availableFunds;
        public final long[] transactionIds;
        public final TransactionStatus[] transactionStatuses;

        private Snapshot(long[] stock, long funds, long[] ids, TransactionStatus[] statuses) {
            this.availableStock = copyLongs(stock);
            this.availableFunds = funds;
            this.transactionIds = copyLongs(ids);
            this.transactionStatuses = copyStatuses(statuses);
        }

        public long[] getAvailableStock() {
            return copyLongs(availableStock);
        }

        public long getAvailableFunds() {
            return availableFunds;
        }

        public long[] getTransactionIds() {
            return copyLongs(transactionIds);
        }

        public TransactionStatus[] getTransactionStatuses() {
            return copyStatuses(transactionStatuses);
        }
    }

    private static final class TransactionRecord {
        final long id;
        final int[] quantities;
        final long price;
        TransactionStatus status;

        TransactionRecord(long id, int[] quantities, long price, TransactionStatus status) {
            this.id = id;
            this.quantities = quantities;
            this.price = price;
            this.status = status;
        }
    }

    private final Object stateLock = new Object();
    private final int[] prices;
    private final Dispenser dispenser;
    private final long[] availableStock;
    private final long[] reservedStock;
    private long availableFunds;
    private long reservedFunds;
    private TransactionRecord[] records = new TransactionRecord[8];
    private int recordCount;

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null) {
            throw new IllegalArgumentException("prices must not be null");
        }
        if (dispenser == null) {
            throw new IllegalArgumentException("dispenser must not be null");
        }

        this.prices = new int[prices.length];
        for (int i = 0; i < prices.length; i++) {
            if (prices[i] < 0) {
                throw new IllegalArgumentException("prices must be nonnegative");
            }
            this.prices[i] = prices[i];
        }

        this.dispenser = dispenser;
        this.availableStock = new long[prices.length];
        this.reservedStock = new long[prices.length];
    }

    public void restock(int product, int quantity) {
        if (product < 0 || product >= prices.length) {
            throw new IllegalArgumentException("invalid product");
        }
        if (quantity < 0) {
            throw new IllegalArgumentException("quantity must be nonnegative");
        }

        synchronized (stateLock) {
            long total = checkedAdd(availableStock[product], reservedStock[product]);
            checkedAdd(total, quantity);
            availableStock[product] += quantity;
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("amount must be nonnegative");
        }

        synchronized (stateLock) {
            long total = checkedAdd(availableFunds, reservedFunds);
            checkedAdd(total, amount);
            availableFunds += amount;
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("transaction ID must be positive");
        }
        if (quantities == null || quantities.length != prices.length) {
            throw new IllegalArgumentException("quantities must contain one entry per product");
        }

        int[] requested = new int[quantities.length];
        boolean hasPositiveQuantity = false;
        long price = 0;
        for (int i = 0; i < quantities.length; i++) {
            int quantity = quantities[i];
            if (quantity < 0) {
                throw new IllegalArgumentException("quantities must be nonnegative");
            }
            requested[i] = quantity;
            if (quantity > 0) {
                hasPositiveQuantity = true;
            }

            int unitPrice = prices[i];
            if (unitPrice != 0 && quantity > (Long.MAX_VALUE - price) / unitPrice) {
                throw new ArithmeticException("bundle price overflow");
            }
            price += (long) unitPrice * quantity;
        }
        if (!hasPositiveQuantity) {
            throw new IllegalArgumentException("bundle must contain a positive quantity");
        }

        synchronized (stateLock) {
            if (findRecord(transactionId) >= 0) {
                throw new IllegalArgumentException("transaction ID has already been used");
            }
            ensureRecordCapacity();
            TransactionRecord record = new TransactionRecord(
                    transactionId, requested, price, TransactionStatus.UNAVAILABLE);
            records[recordCount++] = record;

            for (int i = 0; i < requested.length; i++) {
                if (availableStock[i] < requested[i]) {
                    return false;
                }
            }
            if (availableFunds < price) {
                return false;
            }

            for (int i = 0; i < requested.length; i++) {
                availableStock[i] -= requested[i];
                reservedStock[i] += requested[i];
            }
            availableFunds -= price;
            reservedFunds += price;
            record.status = TransactionStatus.PENDING;
        }

        boolean dispensed;
        try {
            dispensed = dispenser.dispense(transactionId, copyInts(requested));
        } catch (RuntimeException exception) {
            synchronized (stateLock) {
                int index = findRecord(transactionId);
                if (index >= 0 && records[index].status == TransactionStatus.PENDING) {
                    rollback(records[index]);
                }
            }
            throw exception;
        }

        synchronized (stateLock) {
            int index = findRecord(transactionId);
            if (index < 0 || records[index].status != TransactionStatus.PENDING) {
                return false;
            }

            TransactionRecord record = records[index];
            if (!dispensed) {
                rollback(record);
                return false;
            }

            for (int i = 0; i < record.quantities.length; i++) {
                reservedStock[i] -= record.quantities[i];
            }
            reservedFunds -= record.price;
            record.status = TransactionStatus.COMMITTED;
            return true;
        }
    }

    public boolean cancel(long transactionId) {
        synchronized (stateLock) {
            int index = findRecord(transactionId);
            if (index < 0 || records[index].status != TransactionStatus.PENDING) {
                return false;
            }
            rollback(records[index]);
            return true;
        }
    }

    public Snapshot snapshot() {
        synchronized (stateLock) {
            long[] ids = new long[recordCount];
            TransactionStatus[] statuses = new TransactionStatus[recordCount];
            for (int i = 0; i < recordCount; i++) {
                ids[i] = records[i].id;
                statuses[i] = records[i].status;
            }
            return new Snapshot(availableStock, availableFunds, ids, statuses);
        }
    }

    private void rollback(TransactionRecord record) {
        for (int i = 0; i < record.quantities.length; i++) {
            int quantity = record.quantities[i];
            reservedStock[i] -= quantity;
            availableStock[i] += quantity;
        }
        reservedFunds -= record.price;
        availableFunds += record.price;
        record.status = TransactionStatus.ROLLED_BACK;
    }

    private int findRecord(long transactionId) {
        for (int i = 0; i < recordCount; i++) {
            if (records[i].id == transactionId) {
                return i;
            }
        }
        return -1;
    }

    private void ensureRecordCapacity() {
        if (recordCount < records.length) {
            return;
        }
        if (records.length > Integer.MAX_VALUE / 2) {
            throw new OutOfMemoryError("too many transaction records");
        }
        TransactionRecord[] expanded = new TransactionRecord[records.length * 2];
        for (int i = 0; i < records.length; i++) {
            expanded[i] = records[i];
        }
        records = expanded;
    }

    private static long checkedAdd(long left, long right) {
        if (right > Long.MAX_VALUE - left) {
            throw new ArithmeticException("arithmetic overflow");
        }
        return left + right;
    }

    private static int[] copyInts(int[] source) {
        int[] copy = new int[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static long[] copyLongs(long[] source) {
        long[] copy = new long[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static TransactionStatus[] copyStatuses(TransactionStatus[] source) {
        TransactionStatus[] copy = new TransactionStatus[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }
}

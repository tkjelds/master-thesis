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
        private final long[] stock;
        private final long funds;
        private final long[] ids;
        private final TransactionStatus[] statuses;

        private Snapshot(long[] stock, long funds, long[] ids, TransactionStatus[] statuses) {
            this.stock = stock;
            this.funds = funds;
            this.ids = ids;
            this.statuses = statuses;
        }

        public long[] getAvailableStock() {
            return stock.clone();
        }

        public long getAvailableFunds() {
            return funds;
        }

        public long[] getTransactionIds() {
            return ids.clone();
        }

        public TransactionStatus[] getStatuses() {
            return statuses.clone();
        }

        /** Returns the status recorded for the id, or null if the id is unknown. */
        public TransactionStatus getStatus(long transactionId) {
            for (int i = 0; i < ids.length; i++) {
                if (ids[i] == transactionId) {
                    return statuses[i];
                }
            }
            return null;
        }
    }

    private static final class Transaction {
        final long id;
        final int[] quantities;
        final long cost;
        TransactionStatus status;
        Transaction next;

        Transaction(long id, int[] quantities, long cost) {
            this.id = id;
            this.quantities = quantities;
            this.cost = cost;
        }
    }

    // Immutable after construction.
    private final long[] prices;
    private final Dispenser dispenser;

    // Guarded by lock.
    private final Object lock = new Object();
    private final long[] availableStock;
    private final long[] reservedStock;
    private long availableFunds;
    private long reservedFunds;
    private Transaction[] buckets = new Transaction[16];
    private int txCount;

    // Policy: no operation blocks. purchaseBundle returns false when the bundle
    // is unavailable, and cancel returns false when there is nothing to cancel.
    // Lock is held only for short state updates; dispense runs outside the lock.

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null) {
            throw new IllegalArgumentException("prices must not be null");
        }
        if (dispenser == null) {
            throw new IllegalArgumentException("dispenser must not be null");
        }
        this.prices = new long[prices.length];
        for (int i = 0; i < prices.length; i++) {
            if (prices[i] < 0) {
                throw new IllegalArgumentException("price must be nonnegative");
            }
            this.prices[i] = prices[i];
        }
        this.availableStock = new long[prices.length];
        this.reservedStock = new long[prices.length];
        this.dispenser = dispenser;
    }

    public void restock(int product, int quantity) {
        checkProduct(product);
        if (quantity < 0) {
            throw new IllegalArgumentException("quantity must be nonnegative");
        }
        synchronized (lock) {
            long total = availableStock[product] + reservedStock[product];
            if (quantity > Long.MAX_VALUE - total) {
                throw new ArithmeticException("stock overflow");
            }
            availableStock[product] += quantity;
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("amount must be nonnegative");
        }
        synchronized (lock) {
            long total = availableFunds + reservedFunds;
            if (amount > Long.MAX_VALUE - total) {
                throw new ArithmeticException("funds overflow");
            }
            availableFunds += amount;
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("transactionId must be positive");
        }
        if (quantities == null || quantities.length != prices.length) {
            throw new IllegalArgumentException("bundle must have one quantity per product");
        }
        boolean anyPositive = false;
        for (int i = 0; i < quantities.length; i++) {
            if (quantities[i] < 0) {
                throw new IllegalArgumentException("quantity must be nonnegative");
            }
            if (quantities[i] > 0) {
                anyPositive = true;
            }
        }
        if (!anyPositive) {
            throw new IllegalArgumentException("bundle must contain a positive quantity");
        }

        long cost = 0;
        for (int i = 0; i < quantities.length; i++) {
            if (quantities[i] > 0) {
                cost = Math.addExact(cost, Math.multiplyExact(prices[i], (long) quantities[i]));
            }
        }
        int[] qty = quantities.clone();
        Transaction tx = new Transaction(transactionId, qty, cost);

        synchronized (lock) {
            if (find(transactionId) != null) {
                throw new IllegalArgumentException("duplicate transactionId");
            }
            if (canReserve(qty, cost)) {
                reserve(qty, cost);
                tx.status = TransactionStatus.PENDING;
            } else {
                tx.status = TransactionStatus.UNAVAILABLE;
            }
            insert(tx);
            if (tx.status != TransactionStatus.PENDING) {
                return false;
            }
        }

        boolean result;
        try {
            result = dispenser.dispense(transactionId, qty.clone());
        } catch (RuntimeException | Error e) {
            settle(tx, false);
            throw e;
        }
        return settle(tx, result);
    }

    public boolean cancel(long transactionId) {
        if (transactionId <= 0) {
            return false;
        }
        synchronized (lock) {
            Transaction tx = find(transactionId);
            if (tx == null || tx.status != TransactionStatus.PENDING) {
                return false;
            }
            rollbackLocked(tx);
            return true;
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            long[] ids = new long[txCount];
            TransactionStatus[] statuses = new TransactionStatus[txCount];
            int k = 0;
            for (int b = 0; b < buckets.length; b++) {
                for (Transaction t = buckets[b]; t != null; t = t.next) {
                    ids[k] = t.id;
                    statuses[k] = t.status;
                    k++;
                }
            }
            return new Snapshot(availableStock.clone(), availableFunds, ids, statuses);
        }
    }

    // ---- private helpers ----

    private void checkProduct(int product) {
        if (product < 0 || product >= prices.length) {
            throw new IllegalArgumentException("invalid product index");
        }
    }

    /** Must be called while holding lock. */
    private boolean canReserve(int[] qty, long cost) {
        if (cost > availableFunds) {
            return false;
        }
        for (int i = 0; i < qty.length; i++) {
            if (qty[i] > availableStock[i]) {
                return false;
            }
        }
        return true;
    }

    /** Must be called while holding lock, after canReserve succeeded. */
    private void reserve(int[] qty, long cost) {
        for (int i = 0; i < qty.length; i++) {
            availableStock[i] -= qty[i];
            reservedStock[i] += qty[i];
        }
        availableFunds -= cost;
        reservedFunds += cost;
    }

    /** Must be called while holding lock. Only valid for PENDING transactions. */
    private void rollbackLocked(Transaction tx) {
        for (int i = 0; i < tx.quantities.length; i++) {
            reservedStock[i] -= tx.quantities[i];
            availableStock[i] += tx.quantities[i];
        }
        reservedFunds -= tx.cost;
        availableFunds += tx.cost;
        tx.status = TransactionStatus.ROLLED_BACK;
    }

    private boolean settle(Transaction tx, boolean result) {
        synchronized (lock) {
            if (tx.status != TransactionStatus.PENDING) {
                // Cancellation already won; do not recommit or refund again.
                return false;
            }
            if (result) {
                for (int i = 0; i < tx.quantities.length; i++) {
                    reservedStock[i] -= tx.quantities[i];
                }
                reservedFunds -= tx.cost;
                tx.status = TransactionStatus.COMMITTED;
                return true;
            }
            rollbackLocked(tx);
            return false;
        }
    }

    private static int bucketIndex(long id, int length) {
        long h = id * 0x9E3779B97F4A7C15L;
        h ^= (h >>> 32);
        return (int) (h & (length - 1));
    }

    /** Must be called while holding lock. */
    private Transaction find(long id) {
        for (Transaction t = buckets[bucketIndex(id, buckets.length)]; t != null; t = t.next) {
            if (t.id == id) {
                return t;
            }
        }
        return null;
    }

    /** Must be called while holding lock. Adds a new record (id must not exist). */
    private void insert(Transaction tx) {
        if (txCount + 1 > buckets.length * 3 / 4) {
            resize();
        }
        int idx = bucketIndex(tx.id, buckets.length);
        tx.next = buckets[idx];
        buckets[idx] = tx;
        txCount++;
    }

    /** Must be called while holding lock. */
    private void resize() {
        Transaction[] old = buckets;
        Transaction[] fresh = new Transaction[old.length * 2];
        for (int b = 0; b < old.length; b++) {
            Transaction t = old[b];
            while (t != null) {
                Transaction next = t.next;
                int idx = bucketIndex(t.id, fresh.length);
                t.next = fresh[idx];
                fresh[idx] = t;
                t = next;
            }
        }
        buckets = fresh;
    }
}

@ResolvingVendingMachine.ThreadSafe
public final class ResolvingVendingMachine {
    @interface ThreadSafe {}


    public interface Dispenser {
        boolean dispense(long transactionId, int[] quantities);
    }

    public enum TransactionStatus {
        PENDING,
        COMMITTED,
        ROLLED_BACK
    }

    public static final class Snapshot {
        private final long[] availableStock;
        private final long availableFunds;
        private final long[] transactionIds;
        private final TransactionStatus[] statuses;

        private Snapshot(long[] availableStock, long availableFunds,
                         long[] transactionIds, TransactionStatus[] statuses) {
            this.availableStock = availableStock;
            this.availableFunds = availableFunds;
            this.transactionIds = transactionIds;
            this.statuses = statuses;
        }

        public long[] availableStock() {
            return availableStock.clone();
        }

        public long availableFunds() {
            return availableFunds;
        }

        public long[] transactionIds() {
            return transactionIds.clone();
        }

        public TransactionStatus[] statuses() {
            return statuses.clone();
        }
    }

    private static final class Record {
        final long id;
        final int[] bundle;
        final long price;
        TransactionStatus status = TransactionStatus.PENDING;
        Record next;

        Record(long id, int[] bundle, long price) {
            this.id = id;
            this.bundle = bundle;
            this.price = price;
        }
    }

    private final long[] prices;
    private final int productCount;
    private final Dispenser dispenser;
    private final Object lock = new Object();

    // Guarded by lock. stock[] and funds are totals including reserved amounts.
    private final long[] stock;
    private final long[] reserved;
    private long funds;
    private long reservedFunds;

    // Transaction registry: chained hash table plus insertion-ordered log.
    private Record[] buckets = new Record[16];
    private Record[] log = new Record[16];
    private int txCount;

    public ResolvingVendingMachine(long[] prices, Dispenser dispenser) {
        if (prices == null) {
            throw new IllegalArgumentException("prices must not be null");
        }
        if (dispenser == null) {
            throw new NullPointerException("dispenser must not be null");
        }
        for (long p : prices) {
            if (p < 0) {
                throw new IllegalArgumentException("prices must be nonnegative");
            }
        }
        this.prices = prices.clone();
        this.productCount = prices.length;
        this.dispenser = dispenser;
        this.stock = new long[productCount];
        this.reserved = new long[productCount];
    }

    public void restock(int product, int quantity) {
        if (product < 0 || product >= productCount) {
            throw new IllegalArgumentException("invalid product index");
        }
        if (quantity < 0) {
            throw new IllegalArgumentException("quantity must be nonnegative");
        }
        synchronized (lock) {
            // Total stock includes reserved units, so this check accounts for reservations.
            stock[product] = Math.addExact(stock[product], (long) quantity);
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("amount must be nonnegative");
        }
        synchronized (lock) {
            // Total funds includes reserved funds, so this check accounts for reservations.
            funds = Math.addExact(funds, amount);
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("transaction id must be positive");
        }
        if (quantities == null) {
            throw new IllegalArgumentException("quantities must not be null");
        }
        if (quantities.length != productCount) {
            throw new IllegalArgumentException("quantities length must equal product count");
        }

        int[] q = quantities.clone();
        boolean anyPositive = false;
        long price = 0L;
        for (int i = 0; i < productCount; i++) {
            if (q[i] < 0) {
                throw new IllegalArgumentException("quantities must be nonnegative");
            }
            if (q[i] > 0) {
                anyPositive = true;
            }
            price = Math.addExact(price, Math.multiplyExact((long) q[i], prices[i]));
        }
        if (!anyPositive) {
            throw new IllegalArgumentException("bundle must contain at least one positive quantity");
        }

        Record rec = new Record(transactionId, q, price);

        synchronized (lock) {
            if (find(transactionId) != null) {
                throw new IllegalArgumentException("duplicate transaction id");
            }
            insert(rec);

            boolean available = price <= funds - reservedFunds;
            for (int i = 0; available && i < productCount; i++) {
                if (q[i] > stock[i] - reserved[i]) {
                    available = false;
                }
            }
            if (!available) {
                rec.status = TransactionStatus.ROLLED_BACK;
                return false;
            }
            for (int i = 0; i < productCount; i++) {
                reserved[i] += q[i];
            }
            reservedFunds += price;
        }

        boolean completed = false;
        boolean approved = false;
        try {
            approved = dispenser.dispense(transactionId, q.clone());
            completed = true;
        } finally {
            if (!completed) {
                rollback(rec);
            }
        }

        if (!approved) {
            rollback(rec);
            return false;
        }
        return commit(rec);
    }

    public boolean cancel(long transactionId) {
        if (transactionId <= 0) {
            return false;
        }
        synchronized (lock) {
            Record rec = find(transactionId);
            if (rec == null) {
                return false;
            }
            return rollbackLocked(rec);
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            long[] avail = new long[productCount];
            for (int i = 0; i < productCount; i++) {
                avail[i] = stock[i] - reserved[i];
            }
            long[] ids = new long[txCount];
            TransactionStatus[] statuses = new TransactionStatus[txCount];
            for (int i = 0; i < txCount; i++) {
                ids[i] = log[i].id;
                statuses[i] = log[i].status;
            }
            return new Snapshot(avail, funds - reservedFunds, ids, statuses);
        }
    }

    private boolean rollback(Record rec) {
        synchronized (lock) {
            return rollbackLocked(rec);
        }
    }

    // Caller must hold lock.
    private boolean rollbackLocked(Record rec) {
        if (rec.status != TransactionStatus.PENDING) {
            return false;
        }
        rec.status = TransactionStatus.ROLLED_BACK;
        for (int i = 0; i < productCount; i++) {
            reserved[i] -= rec.bundle[i];
        }
        reservedFunds -= rec.price;
        return true;
    }

    private boolean commit(Record rec) {
        synchronized (lock) {
            if (rec.status != TransactionStatus.PENDING) {
                // Cancellation already won; do not recommit.
                return false;
            }
            rec.status = TransactionStatus.COMMITTED;
            for (int i = 0; i < productCount; i++) {
                stock[i] -= rec.bundle[i];
                reserved[i] -= rec.bundle[i];
            }
            funds -= rec.price;
            reservedFunds -= rec.price;
            return true;
        }
    }

    // Caller must hold lock.
    private static int hash(long id) {
        long h = id * 0x9E3779B97F4A7C15L;
        return (int) (h ^ (h >>> 32));
    }

    // Caller must hold lock.
    private Record find(long id) {
        int idx = hash(id) & (buckets.length - 1);
        for (Record r = buckets[idx]; r != null; r = r.next) {
            if (r.id == id) {
                return r;
            }
        }
        return null;
    }

    // Caller must hold lock.
    private void insert(Record rec) {
        if ((txCount + 1) * 4 > buckets.length * 3) {
            resize();
        }
        int idx = hash(rec.id) & (buckets.length - 1);
        rec.next = buckets[idx];
        buckets[idx] = rec;

        if (txCount == log.length) {
            Record[] bigger = new Record[log.length * 2];
            System.arraycopy(log, 0, bigger, 0, txCount);
            log = bigger;
        }
        log[txCount++] = rec;
    }

    // Caller must hold lock.
    private void resize() {
        Record[] old = buckets;
        Record[] fresh = new Record[old.length * 2];
        for (Record head : old) {
            Record r = head;
            while (r != null) {
                Record next = r.next;
                int idx = hash(r.id) & (fresh.length - 1);
                r.next = fresh[idx];
                fresh[idx] = r;
                r = next;
            }
        }
        buckets = fresh;
    }
}

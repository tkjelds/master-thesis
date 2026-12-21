@ResolvingVendingMachine.ThreadSafe
public class ResolvingVendingMachine {
    @interface ThreadSafe {}


    public interface Dispenser {
        boolean dispense(long transactionId, int[] quantities);
    }

    public enum Status {
        PENDING, COMMITTED, ROLLED_BACK, CANCELLED, REJECTED
    }

    public static final class Snapshot {
        private final int[] stock;
        private final long funds;
        private final long[] transactionIds;
        private final Status[] statuses;

        Snapshot(int[] stock, long funds, long[] ids, Status[] statuses) {
            this.stock = stock;
            this.funds = funds;
            this.transactionIds = ids;
            this.statuses = statuses;
        }

        public int[] getStock() {
            return stock.clone();
        }

        public long getFunds() {
            return funds;
        }

        public long[] getTransactionIds() {
            return transactionIds.clone();
        }

        public Status[] getStatuses() {
            return statuses.clone();
        }

        public Status getStatus(long id) {
            for (int i = 0; i < transactionIds.length; i++) {
                if (transactionIds[i] == id) {
                    return statuses[i];
                }
            }
            return null;
        }
    }

    private static final class Record {
        final long id;
        int[] bundle;
        long price;
        Status status;
        Record bucketNext;
        Record orderNext;

        Record(long id) {
            this.id = id;
        }
    }

    private final long[] prices;
    private final int n;
    private final Dispenser dispenser;

    private final Object lock = new Object();
    private final int[] stock;
    private final long[] reservedStock;
    private long funds;
    private long reservedFunds;

    private Record[] buckets = new Record[16];
    private int count = 0;
    private Record head;
    private Record tail;

    public ResolvingVendingMachine(long[] prices, Dispenser dispenser) {
        if (prices == null || dispenser == null) {
            throw new IllegalArgumentException("null argument");
        }
        this.prices = prices.clone();
        for (long p : this.prices) {
            if (p < 0) {
                throw new IllegalArgumentException("negative price");
            }
        }
        this.n = this.prices.length;
        this.dispenser = dispenser;
        this.stock = new int[n];
        this.reservedStock = new long[n];
    }

    // ---- hash table helpers (call under lock) ----
    private static int hash(long id) {
        long h = id * 0x9E3779B97F4A7C15L;
        return (int) (h ^ (h >>> 32));
    }

    private Record find(long id) {
        Record r = buckets[(hash(id) & 0x7fffffff) % buckets.length];
        while (r != null) {
            if (r.id == id) {
                return r;
            }
            r = r.bucketNext;
        }
        return null;
    }

    private void add(Record rec) {
        if (count >= buckets.length * 2) {
            Record[] nb = new Record[buckets.length * 2];
            for (Record start : buckets) {
                Record r = start;
                while (r != null) {
                    Record next = r.bucketNext;
                    int idx = (hash(r.id) & 0x7fffffff) % nb.length;
                    r.bucketNext = nb[idx];
                    nb[idx] = r;
                    r = next;
                }
            }
            buckets = nb;
        }
        int idx = (hash(rec.id) & 0x7fffffff) % buckets.length;
        rec.bucketNext = buckets[idx];
        buckets[idx] = rec;
        count++;
        if (tail == null) {
            head = rec;
            tail = rec;
        } else {
            tail.orderNext = rec;
            tail = rec;
        }
    }

    // ---- public API ----
    public void restock(int product, int quantity) {
        if (product < 0 || product >= n) {
            throw new IllegalArgumentException("bad product");
        }
        if (quantity < 0) {
            throw new IllegalArgumentException("negative quantity");
        }
        synchronized (lock) {
            long total = (long) stock[product] + reservedStock[product] + quantity;
            if (total > Integer.MAX_VALUE) {
                throw new ArithmeticException("stock overflow");
            }
            stock[product] += quantity;
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("negative amount");
        }
        synchronized (lock) {
            long used = funds + reservedFunds; // invariant: no overflow
            if (amount > Long.MAX_VALUE - used) {
                throw new ArithmeticException("funds overflow");
            }
            funds += amount;
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("transaction id must be positive");
        }
        if (quantities == null) {
            throw new IllegalArgumentException("null quantities");
        }
        final int[] bundle = quantities.clone();
        if (bundle.length != n) {
            throw new IllegalArgumentException("bad bundle length");
        }
        boolean positive = false;
        long total = 0;
        for (int i = 0; i < n; i++) {
            if (bundle[i] < 0) {
                throw new IllegalArgumentException("negative quantity");
            }
            if (bundle[i] > 0) {
                positive = true;
                long q = bundle[i];
                long p = prices[i];
                if (p != 0 && q > Long.MAX_VALUE / p) {
                    throw new ArithmeticException("price overflow");
                }
                long line = q * p;
                if (total > Long.MAX_VALUE - line) {
                    throw new ArithmeticException("price overflow");
                }
                total += line;
            }
        }
        if (!positive) {
            throw new IllegalArgumentException("empty bundle");
        }

        final Record rec;
        synchronized (lock) {
            if (find(transactionId) != null) {
                throw new IllegalArgumentException("duplicate transaction id");
            }
            rec = new Record(transactionId);
            rec.bundle = bundle;
            rec.price = total;
            add(rec);
            boolean ok = funds >= total;
            for (int i = 0; ok && i < n; i++) {
                if (stock[i] < bundle[i]) {
                    ok = false;
                }
            }
            if (!ok) {
                rec.status = Status.REJECTED;
                return false;
            }
            for (int i = 0; i < n; i++) {
                stock[i] -= bundle[i];
                reservedStock[i] += bundle[i];
            }
            funds -= total;
            reservedFunds += total;
            rec.status = Status.PENDING;
        }

        boolean result = false;
        boolean completed = false;
        try {
            result = dispenser.dispense(transactionId, bundle.clone());
            completed = true;
        } finally {
            if (!completed) {
                synchronized (lock) {
                    if (rec.status == Status.PENDING) {
                        rollback(rec);
                        rec.status = Status.ROLLED_BACK;
                    }
                }
            }
        }

        synchronized (lock) {
            if (rec.status != Status.PENDING) {
                return false; // cancelled while running
            }
            if (result) {
                for (int i = 0; i < n; i++) {
                    reservedStock[i] -= rec.bundle[i];
                }
                reservedFunds -= rec.price;
                rec.status = Status.COMMITTED;
                return true;
            } else {
                rollback(rec);
                rec.status = Status.ROLLED_BACK;
                return false;
            }
        }
    }

    // call under lock, only for pending records
    private void rollback(Record rec) {
        for (int i = 0; i < n; i++) {
            stock[i] += rec.bundle[i];
            reservedStock[i] -= rec.bundle[i];
        }
        funds += rec.price;
        reservedFunds -= rec.price;
    }

    public boolean cancel(long transactionId) {
        synchronized (lock) {
            Record rec = find(transactionId);
            if (rec == null || rec.status != Status.PENDING) {
                return false;
            }
            rollback(rec);
            rec.status = Status.CANCELLED;
            return true;
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            int[] s = stock.clone();
            long[] ids = new long[count];
            Status[] st = new Status[count];
            int i = 0;
            for (Record r = head; r != null; r = r.orderNext) {
                ids[i] = r.id;
                st[i] = r.status;
                i++;
            }
            return new Snapshot(s, funds, ids, st);
        }
    }
}

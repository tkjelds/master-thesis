import java.lang.*;

@ResolvingVendingMachine.ThreadSafe
public class ResolvingVendingMachine {
    @interface ThreadSafe {}


    public interface Dispenser {
        boolean dispense(long transactionId, int[] quantities);
    }

    public enum Status {
        PENDING, COMMITTED, FAILED, CANCELLED, REJECTED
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
        final int[] bundle;
        final long price;
        Status status;

        Record(long id, int[] bundle, long price, Status status) {
            this.id = id;
            this.bundle = bundle;
            this.price = price;
            this.status = status;
        }
    }

    private final Object lock = new Object();
    private final long[] prices;
    private final Dispenser dispenser;

    // guarded by lock
    private final int[] availableStock;
    private final int[] reservedStock;
    private long availableFunds;
    private long reservedFunds;
    private Record[] records = new Record[16];
    private int recordCount = 0;
    private int[] table = new int[64]; // stores index+1, 0 = empty

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null || dispenser == null) {
            throw new IllegalArgumentException("null argument");
        }
        this.prices = new long[prices.length];
        for (int i = 0; i < prices.length; i++) {
            if (prices[i] < 0) {
                throw new IllegalArgumentException("negative price");
            }
            this.prices[i] = prices[i];
        }
        this.dispenser = dispenser;
        this.availableStock = new int[prices.length];
        this.reservedStock = new int[prices.length];
    }

    private static int hash(long id, int mask) {
        long h = id * 0x9E3779B97F4A7C15L;
        h ^= (h >>> 32);
        h ^= (h >>> 16);
        return (int) h & mask;
    }

    private Record find(long id) {
        int mask = table.length - 1;
        int i = hash(id, mask);
        while (table[i] != 0) {
            Record r = records[table[i] - 1];
            if (r.id == id) {
                return r;
            }
            i = (i + 1) & mask;
        }
        return null;
    }

    private void insert(Record r) {
        if (recordCount == records.length) {
            Record[] nr = new Record[records.length * 2];
            System.arraycopy(records, 0, nr, 0, recordCount);
            records = nr;
        }
        records[recordCount++] = r;
        if (recordCount * 2 > table.length) {
            int[] nt = new int[table.length * 2];
            int mask = nt.length - 1;
            for (int k = 0; k < recordCount; k++) {
                int i = hash(records[k].id, mask);
                while (nt[i] != 0) {
                    i = (i + 1) & mask;
                }
                nt[i] = k + 1;
            }
            table = nt;
        } else {
            int mask = table.length - 1;
            int i = hash(r.id, mask);
            while (table[i] != 0) {
                i = (i + 1) & mask;
            }
            table[i] = recordCount;
        }
    }

    public void restock(int product, int quantity) {
        if (product < 0 || product >= prices.length) {
            throw new IllegalArgumentException("bad product");
        }
        if (quantity < 0) {
            throw new IllegalArgumentException("negative quantity");
        }
        synchronized (lock) {
            long total = (long) availableStock[product] + reservedStock[product] + quantity;
            if (total > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("stock overflow");
            }
            availableStock[product] += quantity;
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("negative amount");
        }
        synchronized (lock) {
            long total;
            try {
                total = Math.addExact(Math.addExact(availableFunds, reservedFunds), amount);
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException("funds overflow");
            }
            availableFunds += amount;
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("transaction id must be positive");
        }
        if (quantities == null || quantities.length != prices.length) {
            throw new IllegalArgumentException("bad bundle");
        }
        int[] bundle = quantities.clone();
        boolean positive = false;
        long cost = 0;
        try {
            for (int i = 0; i < bundle.length; i++) {
                if (bundle[i] < 0) {
                    throw new IllegalArgumentException("negative quantity");
                }
                if (bundle[i] > 0) {
                    positive = true;
                    cost = Math.addExact(cost, Math.multiplyExact(prices[i], (long) bundle[i]));
                }
            }
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("price overflow");
        }
        if (!positive) {
            throw new IllegalArgumentException("empty bundle");
        }

        Record rec;
        synchronized (lock) {
            if (find(transactionId) != null) {
                throw new IllegalArgumentException("duplicate transaction id");
            }
            boolean ok = availableFunds >= cost;
            if (ok) {
                for (int i = 0; i < bundle.length; i++) {
                    if (availableStock[i] < bundle[i]) {
                        ok = false;
                        break;
                    }
                }
            }
            if (!ok) {
                insert(new Record(transactionId, bundle, cost, Status.REJECTED));
                return false;
            }
            rec = new Record(transactionId, bundle, cost, Status.PENDING);
            insert(rec);
            for (int i = 0; i < bundle.length; i++) {
                availableStock[i] -= bundle[i];
                reservedStock[i] += bundle[i];
            }
            availableFunds -= cost;
            reservedFunds += cost;
        }

        boolean result;
        try {
            result = dispenser.dispense(transactionId, bundle.clone());
        } catch (Throwable t) {
            synchronized (lock) {
                if (rec.status == Status.PENDING) {
                    rollback(rec);
                    rec.status = Status.FAILED;
                }
            }
            throw t;
        }

        synchronized (lock) {
            if (rec.status != Status.PENDING) {
                return false;
            }
            if (result) {
                for (int i = 0; i < rec.bundle.length; i++) {
                    reservedStock[i] -= rec.bundle[i];
                }
                reservedFunds -= rec.price;
                rec.status = Status.COMMITTED;
                return true;
            }
            rollback(rec);
            rec.status = Status.FAILED;
            return false;
        }
    }

    // must hold lock
    private void rollback(Record rec) {
        for (int i = 0; i < rec.bundle.length; i++) {
            reservedStock[i] -= rec.bundle[i];
            availableStock[i] += rec.bundle[i];
        }
        reservedFunds -= rec.price;
        availableFunds += rec.price;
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
            long[] ids = new long[recordCount];
            Status[] st = new Status[recordCount];
            for (int i = 0; i < recordCount; i++) {
                ids[i] = records[i].id;
                st[i] = records[i].status;
            }
            return new Snapshot(availableStock.clone(), availableFunds, ids, st);
        }
    }
}

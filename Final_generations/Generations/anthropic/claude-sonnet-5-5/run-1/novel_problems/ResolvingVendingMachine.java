import java.lang.*;

@ResolvingVendingMachine.ThreadSafe
public class ResolvingVendingMachine {
    @interface ThreadSafe {}


    public interface Dispenser {
        boolean dispense(long transactionId, int[] quantities);
    }

    public enum Status {
        PENDING, COMMITTED, CANCELLED, FAILED
    }

    public static final class Snapshot {
        private final int[] stock;
        private final long funds;
        private final long[] ids;
        private final Status[] statuses;

        Snapshot(int[] stock, long funds, long[] ids, Status[] statuses) {
            this.stock = stock;
            this.funds = funds;
            this.ids = ids;
            this.statuses = statuses;
        }

        public int[] availableStock() {
            return stock.clone();
        }

        public long availableFunds() {
            return funds;
        }

        public long[] transactionIds() {
            return ids.clone();
        }

        public Status[] transactionStatuses() {
            return statuses.clone();
        }

        public Status statusOf(long id) {
            for (int i = 0; i < ids.length; i++) {
                if (ids[i] == id) return statuses[i];
            }
            return null;
        }
    }

    private static final class Txn {
        final long id;
        final int[] bundle;
        final long price;
        Status status;
        Txn nextInBucket;
        Txn nextInOrder;

        Txn(long id, int[] bundle, long price) {
            this.id = id;
            this.bundle = bundle;
            this.price = price;
            this.status = Status.PENDING;
        }
    }

    private final Object lock = new Object();
    private final long[] prices;
    private final Dispenser dispenser;

    // guarded by lock
    private final int[] availStock;
    private final long[] reservedStock;
    private long availFunds;
    private long reservedFunds;
    private Txn[] buckets = new Txn[16];
    private int txnCount = 0;
    private Txn orderHead, orderTail;

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null || dispenser == null) throw new IllegalArgumentException("null argument");
        long[] p = new long[prices.length];
        for (int i = 0; i < prices.length; i++) {
            if (prices[i] < 0) throw new IllegalArgumentException("negative price");
            p[i] = prices[i];
        }
        this.prices = p;
        this.dispenser = dispenser;
        this.availStock = new int[p.length];
        this.reservedStock = new long[p.length];
    }

    public ResolvingVendingMachine(long[] prices, Dispenser dispenser) {
        if (prices == null || dispenser == null) throw new IllegalArgumentException("null argument");
        long[] p = new long[prices.length];
        for (int i = 0; i < prices.length; i++) {
            if (prices[i] < 0) throw new IllegalArgumentException("negative price");
            p[i] = prices[i];
        }
        this.prices = p;
        this.dispenser = dispenser;
        this.availStock = new int[p.length];
        this.reservedStock = new long[p.length];
    }

    public void restock(int product, int quantity) {
        if (product < 0 || product >= prices.length) throw new IllegalArgumentException("bad product");
        if (quantity < 0) throw new IllegalArgumentException("negative quantity");
        synchronized (lock) {
            long total = (long) availStock[product] + reservedStock[product];
            if (total + quantity > Integer.MAX_VALUE) throw new IllegalArgumentException("overflow");
            availStock[product] += quantity;
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) throw new IllegalArgumentException("negative amount");
        synchronized (lock) {
            long total = availFunds + reservedFunds; // invariant: never overflows
            if (amount > Long.MAX_VALUE - total) throw new IllegalArgumentException("overflow");
            availFunds += amount;
        }
    }

    private Txn find(long id) {
        int h = hash(id) & (buckets.length - 1);
        for (Txn t = buckets[h]; t != null; t = t.nextInBucket) {
            if (t.id == id) return t;
        }
        return null;
    }

    private static int hash(long id) {
        long x = id * 0x9E3779B97F4A7C15L;
        return (int) (x ^ (x >>> 32));
    }

    private void register(Txn t) {
        if (txnCount >= buckets.length * 2) {
            Txn[] nb = new Txn[buckets.length * 2];
            for (int i = 0; i < buckets.length; i++) {
                Txn c = buckets[i];
                while (c != null) {
                    Txn nx = c.nextInBucket;
                    int h = hash(c.id) & (nb.length - 1);
                    c.nextInBucket = nb[h];
                    nb[h] = c;
                    c = nx;
                }
            }
            buckets = nb;
        }
        int h = hash(t.id) & (buckets.length - 1);
        t.nextInBucket = buckets[h];
        buckets[h] = t;
        txnCount++;
        if (orderTail == null) {
            orderHead = orderTail = t;
        } else {
            orderTail.nextInOrder = t;
            orderTail = t;
        }
    }

    // caller holds lock; txn must be PENDING
    private void rollback(Txn t, Status newStatus) {
        for (int i = 0; i < t.bundle.length; i++) {
            availStock[i] += t.bundle[i];
            reservedStock[i] -= t.bundle[i];
        }
        availFunds += t.price;
        reservedFunds -= t.price;
        t.status = newStatus;
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0) throw new IllegalArgumentException("transaction id must be positive");
        if (quantities == null || quantities.length != prices.length)
            throw new IllegalArgumentException("bad bundle");
        int[] bundle = quantities.clone();
        boolean positive = false;
        long price = 0;
        for (int i = 0; i < bundle.length; i++) {
            if (bundle[i] < 0) throw new IllegalArgumentException("negative quantity");
            if (bundle[i] > 0) {
                positive = true;
                if (prices[i] != 0) {
                    if (bundle[i] > (Long.MAX_VALUE - price) / prices[i])
                        throw new IllegalArgumentException("price overflow");
                    price += prices[i] * bundle[i];
                }
            }
        }
        if (!positive) throw new IllegalArgumentException("empty bundle");

        Txn t;
        synchronized (lock) {
            if (find(transactionId) != null) throw new IllegalArgumentException("duplicate transaction id");
            t = new Txn(transactionId, bundle, price);
            register(t);
            boolean ok = availFunds >= price;
            for (int i = 0; ok && i < bundle.length; i++) {
                if (availStock[i] < bundle[i]) ok = false;
            }
            if (!ok) {
                t.status = Status.FAILED;
                return false;
            }
            for (int i = 0; i < bundle.length; i++) {
                availStock[i] -= bundle[i];
                reservedStock[i] += bundle[i];
            }
            availFunds -= price;
            reservedFunds += price;
        }

        boolean result;
        try {
            result = dispenser.dispense(transactionId, bundle.clone());
        } catch (RuntimeException | Error e) {
            synchronized (lock) {
                if (t.status == Status.PENDING) rollback(t, Status.FAILED);
            }
            throw e;
        }

        synchronized (lock) {
            if (t.status != Status.PENDING) return false;
            if (result) {
                for (int i = 0; i < bundle.length; i++) {
                    reservedStock[i] -= bundle[i];
                }
                reservedFunds -= price;
                t.status = Status.COMMITTED;
                return true;
            }
            rollback(t, Status.FAILED);
            return false;
        }
    }

    public boolean cancel(long transactionId) {
        synchronized (lock) {
            Txn t = find(transactionId);
            if (t == null || t.status != Status.PENDING) return false;
            rollback(t, Status.CANCELLED);
            return true;
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            long[] ids = new long[txnCount];
            Status[] st = new Status[txnCount];
            int i = 0;
            for (Txn t = orderHead; t != null; t = t.nextInOrder) {
                ids[i] = t.id;
                st[i] = t.status;
                i++;
            }
            return new Snapshot(availStock.clone(), availFunds, ids, st);
        }
    }
}

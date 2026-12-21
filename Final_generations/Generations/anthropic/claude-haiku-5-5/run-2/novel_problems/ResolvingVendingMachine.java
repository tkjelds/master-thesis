@ResolvingVendingMachine.ThreadSafe
public final class ResolvingVendingMachine {
    @interface ThreadSafe {}


    public interface Dispenser {
        boolean dispense(long transactionId, int[] quantities);
    }

    public enum TransactionStatus {
        PENDING,
        COMMITTED,
        CANCELLED,
        FAILED,
        REJECTED
    }

    public static final class Snapshot {
        private final int[] stock;
        private final long funds;
        private final long[] transactionIds;
        private final TransactionStatus[] statuses;

        private Snapshot(int[] stock, long funds, long[] transactionIds, TransactionStatus[] statuses) {
            this.stock = stock;
            this.funds = funds;
            this.transactionIds = transactionIds;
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

        public TransactionStatus[] getStatuses() {
            return statuses.clone();
        }

        public TransactionStatus getStatus(long transactionId) {
            for (int i = 0; i < transactionIds.length; i++) {
                if (transactionIds[i] == transactionId) {
                    return statuses[i];
                }
            }
            return null;
        }
    }

    private static final class Record {
        final long id;
        final int[] quantities;
        final long cost;
        TransactionStatus status;
        Record next;

        Record(long id, int[] quantities, long cost) {
            this.id = id;
            this.quantities = quantities;
            this.cost = cost;
        }
    }

    // Lock hierarchy (always acquired in this order to avoid deadlock):
    //   productLocks[0..n-1] (ascending index) -> fundsLock -> txLock.
    // productLocks[i] guards stock[i] and reservedStock[i].
    // fundsLock guards funds and reservedFunds.
    // txLock guards the transaction hash table and every Record.status.
    // Operations never block: an unavailable purchase returns false immediately.
    private final long[] prices;
    private final Dispenser dispenser;
    private final Object[] productLocks;
    private final Object fundsLock = new Object();
    private final Object txLock = new Object();

    private final int[] stock;
    private final int[] reservedStock;
    private long funds;
    private long reservedFunds;

    private Record[] buckets = new Record[16];
    private int txCount;

    public ResolvingVendingMachine(long[] prices, Dispenser dispenser) {
        if (prices == null || dispenser == null) {
            throw new NullPointerException("prices and dispenser must be non-null");
        }
        for (long p : prices) {
            if (p < 0) {
                throw new IllegalArgumentException("prices must be nonnegative");
            }
        }
        this.prices = prices.clone();
        this.dispenser = dispenser;
        int n = prices.length;
        this.stock = new int[n];
        this.reservedStock = new int[n];
        this.productLocks = new Object[n];
        for (int i = 0; i < n; i++) {
            productLocks[i] = new Object();
        }
    }

    public void restock(int product, int quantity) {
        checkProduct(product);
        if (quantity < 0) {
            throw new IllegalArgumentException("quantity must be nonnegative");
        }
        synchronized (productLocks[product]) {
            long total = (long) stock[product] + reservedStock[product] + quantity;
            if (total > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("stock overflow");
            }
            stock[product] += quantity;
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("amount must be nonnegative");
        }
        synchronized (fundsLock) {
            if (amount > Long.MAX_VALUE - funds - reservedFunds) {
                throw new IllegalArgumentException("funds overflow");
            }
            funds += amount;
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("transaction id must be positive");
        }
        final int[] q = validateBundle(quantities);
        final long cost = bundleCost(q);
        final boolean[] mask = maskOf(q);
        final long id = transactionId;
        final Record[] holder = new Record[1];
        final boolean[] accepted = new boolean[1];

        withLocks(mask, true, true, () -> {
            if (findLocked(id) != null) {
                throw new IllegalArgumentException("duplicate transaction id");
            }
            Record r = new Record(id, q, cost);
            if (canReserveLocked(q, cost)) {
                reserveLocked(q, cost);
                r.status = TransactionStatus.PENDING;
                accepted[0] = true;
            } else {
                r.status = TransactionStatus.REJECTED;
            }
            insertLocked(r);
            holder[0] = r;
        });

        if (!accepted[0]) {
            return false;
        }

        boolean ok;
        try {
            ok = dispenser.dispense(id, q.clone());
        } catch (RuntimeException | Error e) {
            finish(holder[0], false);
            throw e;
        }
        return finish(holder[0], ok);
    }

    public boolean cancel(long transactionId) {
        if (transactionId <= 0) {
            return false;
        }
        Record r;
        synchronized (txLock) {
            r = findLocked(transactionId);
        }
        if (r == null) {
            return false;
        }
        final Record target = r;
        final boolean[] rolled = new boolean[1];
        withLocks(maskOf(target.quantities), true, true, () -> {
            if (target.status == TransactionStatus.PENDING) {
                rollbackLocked(target, TransactionStatus.CANCELLED);
                rolled[0] = true;
            }
        });
        return rolled[0];
    }

    public Snapshot snapshot() {
        final boolean[] all = new boolean[stock.length];
        for (int i = 0; i < all.length; i++) {
            all[i] = true;
        }
        final Snapshot[] out = new Snapshot[1];
        withLocks(all, true, true, () -> {
            int[] st = stock.clone();
            long[] ids = new long[txCount];
            TransactionStatus[] sts = new TransactionStatus[txCount];
            int k = 0;
            for (Record head : buckets) {
                for (Record r = head; r != null; r = r.next) {
                    ids[k] = r.id;
                    sts[k] = r.status;
                    k++;
                }
            }
            out[0] = new Snapshot(st, funds, ids, sts);
        });
        return out[0];
    }

    // ---- completion of a purchase after the dispenser returns ----

    private boolean finish(Record r, boolean success) {
        final Record target = r;
        final boolean[] committed = new boolean[1];
        withLocks(maskOf(target.quantities), true, true, () -> {
            if (target.status == TransactionStatus.PENDING) {
                if (success) {
                    commitLocked(target);
                } else {
                    rollbackLocked(target, TransactionStatus.FAILED);
                }
            }
            committed[0] = target.status == TransactionStatus.COMMITTED;
        });
        return committed[0];
    }

    // ---- locked helpers: caller must hold the relevant locks ----

    private boolean canReserveLocked(int[] q, long cost) {
        for (int i = 0; i < q.length; i++) {
            if (q[i] > stock[i]) {
                return false;
            }
        }
        return funds >= cost;
    }

    private void reserveLocked(int[] q, long cost) {
        for (int i = 0; i < q.length; i++) {
            if (q[i] > 0) {
                stock[i] -= q[i];
                reservedStock[i] += q[i];
            }
        }
        funds -= cost;
        reservedFunds += cost;
    }

    private void commitLocked(Record r) {
        for (int i = 0; i < r.quantities.length; i++) {
            if (r.quantities[i] > 0) {
                reservedStock[i] -= r.quantities[i];
            }
        }
        reservedFunds -= r.cost;
        r.status = TransactionStatus.COMMITTED;
    }

    private void rollbackLocked(Record r, TransactionStatus newStatus) {
        for (int i = 0; i < r.quantities.length; i++) {
            if (r.quantities[i] > 0) {
                stock[i] += r.quantities[i];
                reservedStock[i] -= r.quantities[i];
            }
        }
        funds += r.cost;
        reservedFunds -= r.cost;
        r.status = newStatus;
    }

    private Record findLocked(long id) {
        int idx = indexOf(id, buckets.length);
        for (Record r = buckets[idx]; r != null; r = r.next) {
            if (r.id == id) {
                return r;
            }
        }
        return null;
    }

    private void insertLocked(Record r) {
        if ((txCount + 1) * 4 > buckets.length * 3) {
            rehashLocked();
        }
        int idx = indexOf(r.id, buckets.length);
        r.next = buckets[idx];
        buckets[idx] = r;
        txCount++;
    }

    private void rehashLocked() {
        Record[] old = buckets;
        Record[] fresh = new Record[old.length * 2];
        for (Record head : old) {
            Record r = head;
            while (r != null) {
                Record next = r.next;
                int idx = indexOf(r.id, fresh.length);
                r.next = fresh[idx];
                fresh[idx] = r;
                r = next;
            }
        }
        buckets = fresh;
    }

    private static int indexOf(long id, int length) {
        long h = id * 0x9E3779B97F4A7C15L;
        return (int) (h >>> 32) & (length - 1);
    }

    // ---- lock acquisition in hierarchy order ----

    private void withLocks(boolean[] products, boolean funds, boolean tx, Runnable body) {
        lockProducts(0, products, funds, tx, body);
    }

    private void lockProducts(int i, boolean[] products, boolean funds, boolean tx, Runnable body) {
        if (i == products.length) {
            lockFunds(funds, tx, body);
            return;
        }
        if (!products[i]) {
            lockProducts(i + 1, products, funds, tx, body);
            return;
        }
        synchronized (productLocks[i]) {
            lockProducts(i + 1, products, funds, tx, body);
        }
    }

    private void lockFunds(boolean funds, boolean tx, Runnable body) {
        if (funds) {
            synchronized (fundsLock) {
                lockTx(tx, body);
            }
        } else {
            lockTx(tx, body);
        }
    }

    private void lockTx(boolean tx, Runnable body) {
        if (tx) {
            synchronized (txLock) {
                body.run();
            }
        } else {
            body.run();
        }
    }

    // ---- validation helpers ----

    private void checkProduct(int product) {
        if (product < 0 || product >= prices.length) {
            throw new IllegalArgumentException("product index out of range");
        }
    }

    private int[] validateBundle(int[] quantities) {
        if (quantities == null) {
            throw new IllegalArgumentException("quantities must be non-null");
        }
        if (quantities.length != prices.length) {
            throw new IllegalArgumentException("quantities length must match product count");
        }
        int[] copy = quantities.clone();
        boolean anyPositive = false;
        for (int q : copy) {
            if (q < 0) {
                throw new IllegalArgumentException("quantities must be nonnegative");
            }
            if (q > 0) {
                anyPositive = true;
            }
        }
        if (!anyPositive) {
            throw new IllegalArgumentException("bundle must contain at least one positive quantity");
        }
        return copy;
    }

    private long bundleCost(int[] q) {
        long total = 0;
        try {
            for (int i = 0; i < q.length; i++) {
                if (q[i] > 0) {
                    total = Math.addExact(total, Math.multiplyExact(prices[i], (long) q[i]));
                }
            }
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("bundle cost overflow", e);
        }
        return total;
    }

    private boolean[] maskOf(int[] q) {
        boolean[] mask = new boolean[q.length];
        for (int i = 0; i < q.length; i++) {
            mask[i] = q[i] > 0;
        }
        return mask;
    }
}

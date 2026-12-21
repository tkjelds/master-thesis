import java.lang.IllegalArgumentException;

@Warehouse.ThreadSafe
public class Warehouse {
    @interface ThreadSafe {}


    public enum OrderStatus {
        RESERVED, REJECTED, SHIPPED, CANCELLED
    }

    public static final class OrderRecord {
        private final long id;
        private final long[] bundle;
        private final OrderStatus status;

        OrderRecord(long id, long[] bundle, OrderStatus status) {
            this.id = id;
            this.bundle = bundle.clone();
            this.status = status;
        }

        public long id() {
            return id;
        }

        public long[] bundle() {
            return bundle.clone();
        }

        public OrderStatus status() {
            return status;
        }
    }

    public static final class Snapshot {
        private final long[] available;
        private final long[] reserved;
        private final OrderRecord[] orders;

        Snapshot(long[] available, long[] reserved, OrderRecord[] orders) {
            this.available = available;
            this.reserved = reserved;
            this.orders = orders;
        }

        public long[] available() {
            return available.clone();
        }

        public long[] reserved() {
            return reserved.clone();
        }

        public OrderRecord[] orders() {
            return orders.clone();
        }
    }

    private static final class Order {
        final long id;
        final long[] bundle;
        final int[] products;
        final long seq;
        OrderStatus status; // guarded by stripe monitor (and product locks for transitions)
        Order next;

        Order(long id, long[] bundle, int[] products, long seq, OrderStatus status) {
            this.id = id;
            this.bundle = bundle;
            this.products = products;
            this.seq = seq;
            this.status = status;
        }
    }

    private static final class Stripe {
        Order[] table = new Order[16];
        int count;

        Order find(long id) {
            int i = index(id, table.length);
            for (Order o = table[i]; o != null; o = o.next) {
                if (o.id == id) return o;
            }
            return null;
        }

        void insert(Order o) {
            if (count >= table.length * 2) {
                Order[] nt = new Order[table.length * 2];
                for (int b = 0; b < table.length; b++) {
                    Order cur = table[b];
                    while (cur != null) {
                        Order nx = cur.next;
                        int i = index(cur.id, nt.length);
                        cur.next = nt[i];
                        nt[i] = cur;
                        cur = nx;
                    }
                }
                table = nt;
            }
            int i = index(o.id, table.length);
            o.next = table[i];
            table[i] = o;
            count++;
        }

        private static int index(long id, int len) {
            long h = id * 0x9E3779B97F4A7C15L;
            int x = (int) (h >>> 32);
            return (x & 0x7fffffff) % len;
        }
    }

    private abstract static class Op {
        abstract boolean run();
    }

    private static final int STRIPES = 64;

    private final int n;
    private final long[] available;
    private final long[] reserved;
    private final Object[] locks;
    private final Stripe[] stripes;
    private final Object seqLock = new Object();
    private long nextSeq = 0;

    public Warehouse(long[] initialStock) {
        if (initialStock == null || initialStock.length == 0) {
            throw new IllegalArgumentException("stock must be nonempty");
        }
        long[] copy = initialStock.clone();
        for (long v : copy) {
            if (v < 0) throw new IllegalArgumentException("negative stock");
        }
        n = copy.length;
        available = copy;
        reserved = new long[n];
        locks = new Object[n];
        for (int i = 0; i < n; i++) locks[i] = new Object();
        stripes = new Stripe[STRIPES];
        for (int i = 0; i < STRIPES; i++) stripes[i] = new Stripe();
    }

    private Stripe stripeFor(long id) {
        long h = id * 0x9E3779B97F4A7C15L;
        int x = (int) (h >>> 40);
        return stripes[(x & 0x7fffffff) % STRIPES];
    }

    private boolean lockedRun(int[] prods, int k, Op op) {
        if (k == prods.length) return op.run();
        synchronized (locks[prods[k]]) {
            return lockedRun(prods, k + 1, op);
        }
    }

    public boolean reserveOrder(final long orderId, long[] quantities) {
        if (orderId <= 0) throw new IllegalArgumentException("order id must be positive");
        if (quantities == null || quantities.length != n) {
            throw new IllegalArgumentException("bad bundle");
        }
        final long[] q = quantities.clone();
        int positive = 0;
        for (long v : q) {
            if (v < 0) throw new IllegalArgumentException("negative quantity");
            if (v > 0) positive++;
        }
        if (positive == 0) throw new IllegalArgumentException("empty bundle");
        final int[] prods = new int[positive];
        int c = 0;
        for (int i = 0; i < n; i++) if (q[i] > 0) prods[c++] = i;
        final Stripe s = stripeFor(orderId);

        return lockedRun(prods, 0, new Op() {
            boolean run() {
                synchronized (s) {
                    if (s.find(orderId) != null) {
                        throw new IllegalArgumentException("duplicate order id");
                    }
                    boolean ok = true;
                    for (int p : prods) {
                        if (available[p] < q[p]) {
                            ok = false;
                            break;
                        }
                    }
                    long seq;
                    synchronized (seqLock) {
                        seq = nextSeq++;
                    }
                    Order o = new Order(orderId, q, prods, seq,
                            ok ? OrderStatus.RESERVED : OrderStatus.REJECTED);
                    s.insert(o);
                    if (ok) {
                        for (int p : prods) {
                            available[p] -= q[p];
                            reserved[p] += q[p];
                        }
                    }
                    return ok;
                }
            }
        });
    }

    private boolean finish(final long orderId, final boolean ship) {
        if (orderId <= 0) throw new IllegalArgumentException("order id must be positive");
        final Stripe s = stripeFor(orderId);
        final Order o;
        synchronized (s) {
            o = s.find(orderId);
            if (o == null || o.status != OrderStatus.RESERVED) return false;
        }
        return lockedRun(o.products, 0, new Op() {
            boolean run() {
                synchronized (s) {
                    if (o.status != OrderStatus.RESERVED) return false;
                    o.status = ship ? OrderStatus.SHIPPED : OrderStatus.CANCELLED;
                }
                for (int p : o.products) {
                    reserved[p] -= o.bundle[p];
                    if (!ship) available[p] += o.bundle[p];
                }
                return true;
            }
        });
    }

    public boolean shipOrder(long orderId) {
        return finish(orderId, true);
    }

    public boolean cancelOrder(long orderId) {
        return finish(orderId, false);
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= n) throw new IllegalArgumentException("bad product");
        if (quantity <= 0) throw new IllegalArgumentException("quantity must be positive");
        synchronized (locks[product]) {
            long total = available[product] + reserved[product];
            if (quantity > Long.MAX_VALUE - total) {
                throw new IllegalArgumentException("stock overflow");
            }
            available[product] += quantity;
        }
    }

    public Snapshot snapshot() {
        int[] all = new int[n];
        for (int i = 0; i < n; i++) all[i] = i;
        final Snapshot[] result = new Snapshot[1];
        lockedRun(all, 0, new Op() {
            boolean run() {
                long[] a = available.clone();
                long[] r = reserved.clone();
                int total = 0;
                for (Stripe s : stripes) {
                    synchronized (s) {
                        total += s.count;
                    }
                }
                Order[] arr = new Order[total];
                int k = 0;
                for (Stripe s : stripes) {
                    synchronized (s) {
                        for (int b = 0; b < s.table.length; b++) {
                            for (Order o = s.table[b]; o != null; o = o.next) {
                                arr[k++] = o;
                            }
                        }
                    }
                }
                sort(arr, new Order[arr.length], 0, arr.length);
                OrderRecord[] recs = new OrderRecord[arr.length];
                for (int i = 0; i < arr.length; i++) {
                    recs[i] = new OrderRecord(arr[i].id, arr[i].bundle, arr[i].status);
                }
                result[0] = new Snapshot(a, r, recs);
                return true;
            }
        });
        return result[0];
    }

    private static void sort(Order[] a, Order[] tmp, int lo, int hi) {
        if (hi - lo < 2) return;
        int mid = (lo + hi) >>> 1;
        sort(a, tmp, lo, mid);
        sort(a, tmp, mid, hi);
        int i = lo, j = mid, k = lo;
        while (i < mid && j < hi) {
            tmp[k++] = (a[i].seq <= a[j].seq) ? a[i++] : a[j++];
        }
        while (i < mid) tmp[k++] = a[i++];
        while (j < hi) tmp[k++] = a[j++];
        for (k = lo; k < hi; k++) a[k] = tmp[k];
    }
}

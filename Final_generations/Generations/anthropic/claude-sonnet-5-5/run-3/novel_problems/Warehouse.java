import java.lang.*;

@Warehouse.ThreadSafe
public class Warehouse {
    @interface ThreadSafe {}


    public enum Status {
        RESERVED, SHIPPED, CANCELLED, REJECTED
    }

    public static final class OrderRecord {
        private final long id;
        private final long[] bundle;
        private final Status status;

        OrderRecord(long id, long[] bundle, Status status) {
            this.id = id;
            this.bundle = bundle.clone();
            this.status = status;
        }

        public long getOrderId() {
            return id;
        }

        public long[] getBundle() {
            return bundle.clone();
        }

        public Status getStatus() {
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

        public long[] getAvailable() {
            return available.clone();
        }

        public long[] getReserved() {
            return reserved.clone();
        }

        public OrderRecord[] getOrders() {
            // records are immutable and hold private copies; array is copied
            return orders.clone();
        }
    }

    private interface Action {
        Object run();
    }

    private static final class Order {
        final long id;
        final long[] bundle;
        Status status; // guarded by its order stripe lock
        Order next;    // guarded by its order stripe lock

        Order(long id, long[] bundle, Status status) {
            this.id = id;
            this.bundle = bundle;
            this.status = status;
        }
    }

    private static final int ORDER_STRIPES = 64;

    private final int n;
    private final long[] available; // guarded by product stripe locks
    private final long[] reserved;  // guarded by product stripe locks
    private final int productStripes;
    private final Object[] productLocks;

    private final Object[] orderLocks = new Object[ORDER_STRIPES];
    private final Order[][] tables = new Order[ORDER_STRIPES][];
    private final int[] sizes = new int[ORDER_STRIPES];

    public Warehouse(long[] initialStock) {
        if (initialStock == null || initialStock.length == 0) {
            throw new IllegalArgumentException("stock must be nonempty");
        }
        long[] copy = initialStock.clone();
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] < 0) {
                throw new IllegalArgumentException("negative stock");
            }
        }
        n = copy.length;
        available = copy;
        reserved = new long[n];
        productStripes = Math.min(n, 64);
        productLocks = new Object[productStripes];
        for (int i = 0; i < productStripes; i++) {
            productLocks[i] = new Object();
        }
        for (int i = 0; i < ORDER_STRIPES; i++) {
            orderLocks[i] = new Object();
            tables[i] = new Order[8];
        }
    }

    // ---------- helpers ----------

    private static int orderStripe(long id) {
        int h = (int) (id ^ (id >>> 32));
        h ^= (h >>> 16);
        return h & (ORDER_STRIPES - 1);
    }

    private static int bucket(long id, int len) {
        long x = id * 0x9E3779B97F4A7C15L;
        int h = (int) (x >>> 32);
        return h & (len - 1);
    }

    // must hold orderLocks[stripe]
    private Order find(int stripe, long id) {
        Order[] t = tables[stripe];
        Order o = t[bucket(id, t.length)];
        while (o != null) {
            if (o.id == id) {
                return o;
            }
            o = o.next;
        }
        return null;
    }

    // must hold orderLocks[stripe]
    private void insert(int stripe, Order o) {
        Order[] t = tables[stripe];
        if (sizes[stripe] + 1 > t.length * 3 / 4) {
            Order[] nt = new Order[t.length * 2];
            for (int i = 0; i < t.length; i++) {
                Order c = t[i];
                while (c != null) {
                    Order nx = c.next;
                    int b = bucket(c.id, nt.length);
                    c.next = nt[b];
                    nt[b] = c;
                    c = nx;
                }
            }
            tables[stripe] = nt;
            t = nt;
        }
        int b = bucket(o.id, t.length);
        o.next = t[b];
        t[b] = o;
        sizes[stripe]++;
    }

    private Object[] locksFor(long[] bundle) {
        boolean[] mark = new boolean[productStripes];
        int count = 0;
        for (int i = 0; i < bundle.length; i++) {
            if (bundle[i] > 0) {
                int s = i % productStripes;
                if (!mark[s]) {
                    mark[s] = true;
                    count++;
                }
            }
        }
        Object[] res = new Object[count];
        int k = 0;
        for (int s = 0; s < productStripes; s++) {
            if (mark[s]) {
                res[k++] = productLocks[s];
            }
        }
        return res;
    }

    private static Object chain(Object[] locks, int idx, Action a) {
        if (idx == locks.length) {
            return a.run();
        }
        synchronized (locks[idx]) {
            return chain(locks, idx + 1, a);
        }
    }

    // ---------- API ----------

    public boolean reserveOrder(long orderId, long[] quantities) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("order id must be positive");
        }
        if (quantities == null || quantities.length != n) {
            throw new IllegalArgumentException("bad bundle");
        }
        final long[] bundle = quantities.clone();
        boolean anyPositive = false;
        for (int i = 0; i < n; i++) {
            if (bundle[i] < 0) {
                throw new IllegalArgumentException("negative quantity");
            }
            if (bundle[i] > 0) {
                anyPositive = true;
            }
        }
        if (!anyPositive) {
            throw new IllegalArgumentException("empty bundle");
        }
        final long id = orderId;
        final int os = orderStripe(id);
        Object r = chain(locksFor(bundle), 0, new Action() {
            public Object run() {
                synchronized (orderLocks[os]) {
                    if (find(os, id) != null) {
                        throw new IllegalArgumentException("duplicate order id");
                    }
                    boolean ok = true;
                    for (int i = 0; i < n; i++) {
                        if (bundle[i] > available[i]) {
                            ok = false;
                            break;
                        }
                    }
                    if (ok) {
                        for (int i = 0; i < n; i++) {
                            if (bundle[i] > 0) {
                                available[i] -= bundle[i];
                                reserved[i] += bundle[i];
                            }
                        }
                    }
                    insert(os, new Order(id, bundle, ok ? Status.RESERVED : Status.REJECTED));
                    return Boolean.valueOf(ok);
                }
            }
        });
        return ((Boolean) r).booleanValue();
    }

    public boolean shipOrder(long orderId) {
        return finish(orderId, true);
    }

    public boolean cancelOrder(long orderId) {
        return finish(orderId, false);
    }

    private boolean finish(long orderId, final boolean ship) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("order id must be positive");
        }
        final int os = orderStripe(orderId);
        final Order o;
        synchronized (orderLocks[os]) {
            o = find(os, orderId);
            if (o == null || o.status != Status.RESERVED) {
                return false;
            }
        }
        Object r = chain(locksFor(o.bundle), 0, new Action() {
            public Object run() {
                synchronized (orderLocks[os]) {
                    if (o.status != Status.RESERVED) {
                        return Boolean.FALSE;
                    }
                    o.status = ship ? Status.SHIPPED : Status.CANCELLED;
                    for (int i = 0; i < n; i++) {
                        long q = o.bundle[i];
                        if (q > 0) {
                            reserved[i] -= q;
                            if (!ship) {
                                available[i] += q;
                            }
                        }
                    }
                    return Boolean.TRUE;
                }
            }
        });
        return ((Boolean) r).booleanValue();
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= n) {
            throw new IllegalArgumentException("invalid product");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        synchronized (productLocks[product % productStripes]) {
            long a = available[product];
            long r = reserved[product];
            if (r > Long.MAX_VALUE - a) {
                throw new IllegalArgumentException("overflow");
            }
            long total = a + r;
            if (quantity > Long.MAX_VALUE - total) {
                throw new IllegalArgumentException("overflow");
            }
            available[product] = a + quantity;
        }
    }

    public Snapshot snapshot() {
        Object[] locks = new Object[productStripes + ORDER_STRIPES];
        for (int i = 0; i < productStripes; i++) {
            locks[i] = productLocks[i];
        }
        for (int i = 0; i < ORDER_STRIPES; i++) {
            locks[productStripes + i] = orderLocks[i];
        }
        Object r = chain(locks, 0, new Action() {
            public Object run() {
                int total = 0;
                for (int s = 0; s < ORDER_STRIPES; s++) {
                    total += sizes[s];
                }
                OrderRecord[] recs = new OrderRecord[total];
                int k = 0;
                for (int s = 0; s < ORDER_STRIPES; s++) {
                    Order[] t = tables[s];
                    for (int b = 0; b < t.length; b++) {
                        Order o = t[b];
                        while (o != null) {
                            recs[k++] = new OrderRecord(o.id, o.bundle, o.status);
                            o = o.next;
                        }
                    }
                }
                return new Snapshot(available.clone(), reserved.clone(), recs);
            }
        });
        Snapshot raw = (Snapshot) r;
        OrderRecord[] sorted = raw.orders;
        sort(sorted, new OrderRecord[sorted.length], 0, sorted.length);
        return raw;
    }

    private static void sort(OrderRecord[] a, OrderRecord[] tmp, int lo, int hi) {
        if (hi - lo < 2) {
            return;
        }
        int mid = (lo + hi) >>> 1;
        sort(a, tmp, lo, mid);
        sort(a, tmp, mid, hi);
        int i = lo, j = mid, k = lo;
        while (i < mid && j < hi) {
            if (a[i].id <= a[j].id) {
                tmp[k++] = a[i++];
            } else {
                tmp[k++] = a[j++];
            }
        }
        while (i < mid) {
            tmp[k++] = a[i++];
        }
        while (j < hi) {
            tmp[k++] = a[j++];
        }
        for (int x = lo; x < hi; x++) {
            a[x] = tmp[x];
        }
    }
}

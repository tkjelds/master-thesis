@Warehouse.ThreadSafe
public final class Warehouse {
    @interface ThreadSafe {}


    public enum OrderStatus {
        RESERVED, SHIPPED, CANCELLED, REJECTED
    }

    public static final class OrderRecord {
        private final long id;
        private final long[] quantities;
        private final OrderStatus status;

        OrderRecord(long id, long[] quantities, OrderStatus status) {
            this.id = id;
            this.quantities = quantities;
            this.status = status;
        }

        public long getId() {
            return id;
        }

        public long[] getQuantities() {
            return quantities.clone();
        }

        public OrderStatus getStatus() {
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
            OrderRecord[] copy = new OrderRecord[orders.length];
            for (int i = 0; i < orders.length; i++) {
                copy[i] = orders[i];
            }
            return copy;
        }
    }

    private static final class Order {
        final long id;
        final long[] bundle;
        OrderStatus status;
        Order next;

        Order(long id, long[] bundle, OrderStatus status) {
            this.id = id;
            this.bundle = bundle;
            this.status = status;
        }
    }

    private static final class Stripe {
        Order[] buckets = new Order[16];
        int size;
    }

    private static final int STRIPE_COUNT = 16;
    private static final int OP_RESERVE = 0;
    private static final int OP_SHIP = 1;
    private static final int OP_CANCEL = 2;

    private final int productCount;
    private final long[] available;
    private final long[] reserved;
    private final Object[] productLocks;
    private final Stripe[] stripes;

    public Warehouse(long[] stock) {
        if (stock == null || stock.length == 0) {
            throw new IllegalArgumentException("stock must be a nonempty array");
        }
        long[] copy = stock.clone();
        long total = 0;
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] < 0) {
                throw new IllegalArgumentException("negative stock");
            }
            if (copy[i] > Long.MAX_VALUE - total) {
                throw new IllegalArgumentException("stock total overflows");
            }
            total += copy[i];
        }
        this.productCount = copy.length;
        this.available = copy;
        this.reserved = new long[copy.length];
        this.productLocks = new Object[copy.length];
        for (int i = 0; i < copy.length; i++) {
            productLocks[i] = new Object();
        }
        this.stripes = new Stripe[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe();
        }
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("order id must be positive");
        }
        if (quantities == null) {
            throw new IllegalArgumentException("quantities must not be null");
        }
        long[] bundle = quantities.clone();
        if (bundle.length != productCount) {
            throw new IllegalArgumentException("bundle length mismatch");
        }
        boolean positive = false;
        for (int i = 0; i < bundle.length; i++) {
            if (bundle[i] < 0) {
                throw new IllegalArgumentException("negative bundle quantity");
            }
            if (bundle[i] > 0) {
                positive = true;
            }
        }
        if (!positive) {
            throw new IllegalArgumentException("bundle must contain a positive quantity");
        }

        Stripe st = stripeFor(orderId);
        synchronized (st) {
            if (find(st, orderId) != null) {
                throw new IllegalArgumentException("duplicate order id");
            }
            boolean ok = applyFrom(0, bundle, OP_RESERVE);
            insert(st, new Order(orderId, bundle, ok ? OrderStatus.RESERVED : OrderStatus.REJECTED));
            return ok;
        }
    }

    public boolean shipOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("order id must be positive");
        }
        Stripe st = stripeFor(orderId);
        synchronized (st) {
            Order o = find(st, orderId);
            if (o == null || o.status != OrderStatus.RESERVED) {
                return false;
            }
            applyFrom(0, o.bundle, OP_SHIP);
            o.status = OrderStatus.SHIPPED;
            return true;
        }
    }

    public boolean cancelOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("order id must be positive");
        }
        Stripe st = stripeFor(orderId);
        synchronized (st) {
            Order o = find(st, orderId);
            if (o == null || o.status != OrderStatus.RESERVED) {
                return false;
            }
            applyFrom(0, o.bundle, OP_CANCEL);
            o.status = OrderStatus.CANCELLED;
            return true;
        }
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= productCount) {
            throw new IllegalArgumentException("invalid product");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        synchronized (productLocks[product]) {
            long total = available[product] + reserved[product];
            if (quantity > Long.MAX_VALUE - total) {
                throw new IllegalArgumentException("restock would overflow");
            }
            available[product] += quantity;
        }
    }

    public Snapshot snapshot() {
        return snapshotLocked(0, 0);
    }

    // Lock order everywhere: order stripes ascending, then product locks ascending.
    private Snapshot snapshotLocked(int s, int p) {
        if (s < STRIPE_COUNT) {
            synchronized (stripes[s]) {
                return snapshotLocked(s + 1, p);
            }
        }
        if (p < productCount) {
            synchronized (productLocks[p]) {
                return snapshotLocked(s, p + 1);
            }
        }
        return buildSnapshot();
    }

    // Caller holds all stripe and product locks.
    private Snapshot buildSnapshot() {
        int total = 0;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            total += stripes[i].size;
        }
        Order[] all = new Order[total];
        int k = 0;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            Order[] buckets = stripes[i].buckets;
            for (int b = 0; b < buckets.length; b++) {
                for (Order o = buckets[b]; o != null; o = o.next) {
                    all[k++] = o;
                }
            }
        }
        if (total > 1) {
            mergeSort(all, new Order[total], 0, total);
        }
        OrderRecord[] records = new OrderRecord[total];
        for (int i = 0; i < total; i++) {
            Order o = all[i];
            records[i] = new OrderRecord(o.id, o.bundle.clone(), o.status);
        }
        return new Snapshot(available.clone(), reserved.clone(), records);
    }

    private static void mergeSort(Order[] a, Order[] tmp, int lo, int hi) {
        if (hi - lo < 2) {
            return;
        }
        int mid = (lo + hi) >>> 1;
        mergeSort(a, tmp, lo, mid);
        mergeSort(a, tmp, mid, hi);
        int i = lo;
        int j = mid;
        int t = lo;
        while (i < mid && j < hi) {
            if (a[i].id <= a[j].id) {
                tmp[t++] = a[i++];
            } else {
                tmp[t++] = a[j++];
            }
        }
        while (i < mid) {
            tmp[t++] = a[i++];
        }
        while (j < hi) {
            tmp[t++] = a[j++];
        }
        for (int x = lo; x < hi; x++) {
            a[x] = tmp[x];
        }
    }

    // Locks all products with positive quantity in ascending index order (recursively),
    // then performs the operation while holding those locks.
    private boolean applyFrom(int i, long[] b, int op) {
        int j = i;
        while (j < b.length && b[j] == 0) {
            j++;
        }
        if (j == b.length) {
            return finish(b, op);
        }
        synchronized (productLocks[j]) {
            return applyFrom(j + 1, b, op);
        }
    }

    // Caller holds locks for every product with b[j] > 0.
    private boolean finish(long[] b, int op) {
        if (op == OP_RESERVE) {
            for (int j = 0; j < b.length; j++) {
                if (b[j] > 0 && available[j] < b[j]) {
                    return false;
                }
            }
            for (int j = 0; j < b.length; j++) {
                if (b[j] > 0) {
                    available[j] -= b[j];
                    reserved[j] += b[j];
                }
            }
            return true;
        } else if (op == OP_SHIP) {
            for (int j = 0; j < b.length; j++) {
                if (b[j] > 0) {
                    reserved[j] -= b[j];
                }
            }
            return true;
        } else {
            for (int j = 0; j < b.length; j++) {
                if (b[j] > 0) {
                    reserved[j] -= b[j];
                    available[j] += b[j];
                }
            }
            return true;
        }
    }

    private static long mix(long x) {
        x ^= (x >>> 33);
        x *= 0xff51afd7ed558ccdL;
        x ^= (x >>> 33);
        return x;
    }

    private static Stripe stripeForStatic(Stripe[] stripes, long id) {
        return stripes[(int) (mix(id) & (STRIPE_COUNT - 1))];
    }

    private Stripe stripeFor(long id) {
        return stripes[(int) (mix(id) & (STRIPE_COUNT - 1))];
    }

    private static int bucketIndex(long h, int len) {
        return (int) ((h >>> 32) & (len - 1));
    }

    // Caller holds the stripe lock.
    private static Order find(Stripe st, long id) {
        long h = mix(id);
        for (Order o = st.buckets[bucketIndex(h, st.buckets.length)]; o != null; o = o.next) {
            if (o.id == id) {
                return o;
            }
        }
        return null;
    }

    // Caller holds the stripe lock.
    private static void insert(Stripe st, Order o) {
        if (st.size + 1 > st.buckets.length * 2) {
            Order[] old = st.buckets;
            Order[] nb = new Order[old.length * 2];
            for (int i = 0; i < old.length; i++) {
                Order cur = old[i];
                while (cur != null) {
                    Order next = cur.next;
                    int idx = bucketIndex(mix(cur.id), nb.length);
                    cur.next = nb[idx];
                    nb[idx] = cur;
                    cur = next;
                }
            }
            st.buckets = nb;
        }
        int idx = bucketIndex(mix(o.id), st.buckets.length);
        o.next = st.buckets[idx];
        st.buckets[idx] = o;
        st.size++;
    }
}

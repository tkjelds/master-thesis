@Warehouse.ThreadSafe
public final class Warehouse {
    @interface ThreadSafe {}


    public enum Status {
        RESERVED,
        SHIPPED,
        CANCELLED,
        REJECTED
    }

    public static final class OrderRecord {
        private final long id;
        private final long[] quantities;
        private final Status status;

        OrderRecord(long id, long[] quantities, Status status) {
            this.id = id;
            this.quantities = quantities.clone();
            this.status = status;
        }

        public long getId() {
            return id;
        }

        public long[] getQuantities() {
            return quantities.clone();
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
            return orders.clone();
        }
    }

    private static final int STRIPES = 16;

    private static final class Node {
        final long id;
        final long[] bundle;
        Status status;
        Node next;

        Node(long id, long[] bundle, Status status) {
            this.id = id;
            this.bundle = bundle;
            this.status = status;
        }
    }

    private static final class Stripe {
        Node[] buckets = new Node[16];
        int size;
    }

    private final int n;
    private final long[] available;
    private final long[] reserved;
    private final Object[] productLocks;
    private final Stripe[] stripes;

    public Warehouse(long[] initialStock) {
        if (initialStock == null || initialStock.length == 0) {
            throw new IllegalArgumentException("stock must be nonempty");
        }
        for (long q : initialStock) {
            if (q < 0) {
                throw new IllegalArgumentException("stock must be nonnegative");
            }
        }
        this.n = initialStock.length;
        this.available = initialStock.clone();
        this.reserved = new long[n];
        this.productLocks = new Object[n];
        for (int i = 0; i < n; i++) {
            productLocks[i] = new Object();
        }
        this.stripes = new Stripe[STRIPES];
        for (int i = 0; i < STRIPES; i++) {
            stripes[i] = new Stripe();
        }
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("order id must be positive");
        }
        if (quantities == null || quantities.length != n) {
            throw new IllegalArgumentException("bundle must have one entry per product");
        }
        boolean anyPositive = false;
        for (long q : quantities) {
            if (q < 0) {
                throw new IllegalArgumentException("bundle quantities must be nonnegative");
            }
            if (q > 0) {
                anyPositive = true;
            }
        }
        if (!anyPositive) {
            throw new IllegalArgumentException("bundle must contain a positive quantity");
        }
        long[] bundle = quantities.clone();
        Stripe s = stripes[stripeOf(orderId)];
        synchronized (s) {
            if (find(s, orderId) != null) {
                throw new IllegalArgumentException("duplicate order id");
            }
            boolean ok = reserveLocked(0, bundle);
            insert(s, new Node(orderId, bundle, ok ? Status.RESERVED : Status.REJECTED));
            return ok;
        }
    }

    public boolean shipOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("order id must be positive");
        }
        Stripe s = stripes[stripeOf(orderId)];
        synchronized (s) {
            Node node = find(s, orderId);
            if (node == null || node.status != Status.RESERVED) {
                return false;
            }
            applyLocked(0, node.bundle, false);
            node.status = Status.SHIPPED;
            return true;
        }
    }

    public boolean cancelOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("order id must be positive");
        }
        Stripe s = stripes[stripeOf(orderId)];
        synchronized (s) {
            Node node = find(s, orderId);
            if (node == null || node.status != Status.RESERVED) {
                return false;
            }
            applyLocked(0, node.bundle, true);
            node.status = Status.CANCELLED;
            return true;
        }
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= n) {
            throw new IllegalArgumentException("invalid product");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("restock quantity must be positive");
        }
        synchronized (productLocks[product]) {
            // available + reserved is always <= Long.MAX_VALUE, so this subtraction is safe.
            long headroom = Long.MAX_VALUE - available[product] - reserved[product];
            if (quantity > headroom) {
                throw new IllegalArgumentException("restock would overflow");
            }
            available[product] += quantity;
        }
    }

    public Snapshot snapshot() {
        return snapshotStripes(0);
    }

    // ---- internal helpers ----

    // Locks the products with positive demand in ascending index order (recursively),
    // checks all of them, and transfers only if every product is sufficient.
    private boolean reserveLocked(int from, long[] bundle) {
        int j = from;
        while (j < n && bundle[j] == 0) {
            j++;
        }
        if (j == n) {
            for (int k = 0; k < n; k++) {
                if (bundle[k] > 0 && available[k] < bundle[k]) {
                    return false;
                }
            }
            for (int k = 0; k < n; k++) {
                if (bundle[k] > 0) {
                    available[k] -= bundle[k];
                    reserved[k] += bundle[k];
                }
            }
            return true;
        }
        synchronized (productLocks[j]) {
            return reserveLocked(j + 1, bundle);
        }
    }

    // Consumes (cancel == false) or returns (cancel == true) a reservation.
    private void applyLocked(int from, long[] bundle, boolean cancel) {
        int j = from;
        while (j < n && bundle[j] == 0) {
            j++;
        }
        if (j == n) {
            for (int k = 0; k < n; k++) {
                if (bundle[k] > 0) {
                    reserved[k] -= bundle[k];
                    if (cancel) {
                        available[k] += bundle[k];
                    }
                }
            }
            return;
        }
        synchronized (productLocks[j]) {
            applyLocked(j + 1, bundle, cancel);
        }
    }

    private Snapshot snapshotStripes(int i) {
        if (i == STRIPES) {
            return snapshotProducts(0);
        }
        synchronized (stripes[i]) {
            return snapshotStripes(i + 1);
        }
    }

    private Snapshot snapshotProducts(int i) {
        if (i == n) {
            long[] a = available.clone();
            long[] r = reserved.clone();
            OrderRecord[] orders = collectOrders();
            return new Snapshot(a, r, orders);
        }
        synchronized (productLocks[i]) {
            return snapshotProducts(i + 1);
        }
    }

    // Must be called while holding all stripe locks.
    private OrderRecord[] collectOrders() {
        int total = 0;
        for (int i = 0; i < STRIPES; i++) {
            total += stripes[i].size;
        }
        OrderRecord[] out = new OrderRecord[total];
        int idx = 0;
        for (int i = 0; i < STRIPES; i++) {
            Node[] buckets = stripes[i].buckets;
            for (int b = 0; b < buckets.length; b++) {
                for (Node x = buckets[b]; x != null; x = x.next) {
                    out[idx++] = new OrderRecord(x.id, x.bundle, x.status);
                }
            }
        }
        sortById(out);
        return out;
    }

    private static void sortById(OrderRecord[] a) {
        if (a.length < 2) {
            return;
        }
        OrderRecord[] tmp = new OrderRecord[a.length];
        for (int width = 1; width < a.length; width *= 2) {
            for (int lo = 0; lo < a.length - width; lo += 2 * width) {
                int mid = lo + width;
                int hi = Math.min(lo + 2 * width, a.length);
                int i = lo;
                int j = mid;
                int k = lo;
                while (i < mid && j < hi) {
                    tmp[k++] = (a[i].id <= a[j].id) ? a[i++] : a[j++];
                }
                while (i < mid) {
                    tmp[k++] = a[i++];
                }
                while (j < hi) {
                    tmp[k++] = a[j++];
                }
                for (k = lo; k < hi; k++) {
                    a[k] = tmp[k];
                }
            }
        }
    }

    private static long hash(long id) {
        long h = id * 0x9E3779B97F4A7C15L;
        return h ^ (h >>> 29);
    }

    private static int stripeOf(long id) {
        return (int) (hash(id) >>> 60) & (STRIPES - 1);
    }

    private static Node find(Stripe s, long id) {
        int idx = (int) hash(id) & (s.buckets.length - 1);
        for (Node x = s.buckets[idx]; x != null; x = x.next) {
            if (x.id == id) {
                return x;
            }
        }
        return null;
    }

    // Caller must hold the stripe lock and have verified the id is absent.
    private static void insert(Stripe s, Node node) {
        if (s.size + 1 > s.buckets.length * 2) {
            resize(s);
        }
        int idx = (int) hash(node.id) & (s.buckets.length - 1);
        node.next = s.buckets[idx];
        s.buckets[idx] = node;
        s.size++;
    }

    private static void resize(Stripe s) {
        Node[] old = s.buckets;
        Node[] fresh = new Node[old.length * 2];
        for (int b = 0; b < old.length; b++) {
            Node x = old[b];
            while (x != null) {
                Node next = x.next;
                int idx = (int) hash(x.id) & (fresh.length - 1);
                x.next = fresh[idx];
                fresh[idx] = x;
                x = next;
            }
        }
        s.buckets = fresh;
    }
}

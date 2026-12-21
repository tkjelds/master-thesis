@Warehouse.ThreadSafe
public final class Warehouse {
    @interface ThreadSafe {}


    public enum OrderStatus { RESERVED, SHIPPED, CANCELLED, REJECTED }

    public static final class OrderRecord {
        private final long id;
        private final long[] quantities;
        private final OrderStatus status;

        private OrderRecord(long id, long[] quantities, OrderStatus status) {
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

        public OrderStatus getStatus() {
            return status;
        }
    }

    public static final class Snapshot {
        private final long[] available;
        private final long[] reserved;
        private final OrderRecord[] orders;

        private Snapshot(long[] available, long[] reserved, OrderRecord[] orders) {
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

    private static final class Order {
        final long id;
        final long[] quantities;
        OrderStatus status;
        Order chainNext;

        Order(long id, long[] quantities, OrderStatus status) {
            this.id = id;
            this.quantities = quantities;
            this.status = status;
        }
    }

    private interface Work<T> {
        T run();
    }

    private final int productCount;
    private final long[] available;
    private final long[] reserved;
    private final Object[] productLocks;
    private final Object registryLock = new Object();

    // Guarded by registryLock.
    private Order[] buckets;
    private Order[] orderList;
    private int orderCount;

    // Lock protocol: product locks are always acquired in ascending index order,
    // and the registry lock is only acquired while holding (or without) product locks
    // in that order (never before a product lock). Operations never wait for inventory;
    // a reservation that cannot be satisfied is recorded as REJECTED and returns false.
    public Warehouse(long[] initialStock) {
        if (initialStock == null || initialStock.length == 0) {
            throw new IllegalArgumentException("initial stock must be nonempty");
        }
        long total = 0;
        for (long v : initialStock) {
            if (v < 0) {
                throw new IllegalArgumentException("negative stock");
            }
            if (v > Long.MAX_VALUE - total) {
                throw new IllegalArgumentException("total stock overflows");
            }
            total += v;
        }
        this.productCount = initialStock.length;
        this.available = initialStock.clone();
        this.reserved = new long[productCount];
        this.productLocks = new Object[productCount];
        for (int i = 0; i < productCount; i++) {
            productLocks[i] = new Object();
        }
        this.buckets = new Order[16];
        this.orderList = new Order[16];
        this.orderCount = 0;
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        validateId(orderId);
        validateBundle(quantities);
        final long[] bundle = quantities.clone();
        final int[] touched = touchedProducts(bundle);
        final long id = orderId;
        Boolean result = withProductLocks(touched, 0, () -> {
            synchronized (registryLock) {
                if (findLocked(id) != null) {
                    throw new IllegalArgumentException("duplicate order id");
                }
                boolean ok = true;
                for (int p : touched) {
                    if (available[p] < bundle[p]) {
                        ok = false;
                        break;
                    }
                }
                if (ok) {
                    for (int p : touched) {
                        available[p] -= bundle[p];
                        reserved[p] += bundle[p];
                    }
                }
                insertLocked(new Order(id, bundle, ok ? OrderStatus.RESERVED : OrderStatus.REJECTED));
                return ok;
            }
        });
        return result;
    }

    public boolean shipOrder(long orderId) {
        validateId(orderId);
        final Order o;
        synchronized (registryLock) {
            o = findLocked(orderId);
        }
        if (o == null) {
            return false;
        }
        final int[] touched = touchedProducts(o.quantities);
        Boolean result = withProductLocks(touched, 0, () -> {
            synchronized (registryLock) {
                if (o.status != OrderStatus.RESERVED) {
                    return false;
                }
                o.status = OrderStatus.SHIPPED;
                for (int p : touched) {
                    reserved[p] -= o.quantities[p];
                }
                return true;
            }
        });
        return result;
    }

    public boolean cancelOrder(long orderId) {
        validateId(orderId);
        final Order o;
        synchronized (registryLock) {
            o = findLocked(orderId);
        }
        if (o == null) {
            return false;
        }
        final int[] touched = touchedProducts(o.quantities);
        Boolean result = withProductLocks(touched, 0, () -> {
            synchronized (registryLock) {
                if (o.status != OrderStatus.RESERVED) {
                    return false;
                }
                o.status = OrderStatus.CANCELLED;
                for (int p : touched) {
                    reserved[p] -= o.quantities[p];
                    available[p] += o.quantities[p];
                }
                return true;
            }
        });
        return result;
    }

    public void restock(int product, long quantity) {
        validateProduct(product);
        if (quantity <= 0) {
            throw new IllegalArgumentException("restock quantity must be positive");
        }
        synchronized (productLocks[product]) {
            if (quantity > Long.MAX_VALUE - available[product] - reserved[product]) {
                throw new IllegalArgumentException("stock overflow");
            }
            available[product] += quantity;
        }
    }

    public Snapshot snapshot() {
        final int[] all = new int[productCount];
        for (int i = 0; i < productCount; i++) {
            all[i] = i;
        }
        Snapshot s = withProductLocks(all, 0, () -> {
            synchronized (registryLock) {
                long[] a = available.clone();
                long[] r = reserved.clone();
                OrderRecord[] recs = new OrderRecord[orderCount];
                for (int i = 0; i < orderCount; i++) {
                    Order o = orderList[i];
                    recs[i] = new OrderRecord(o.id, o.quantities, o.status);
                }
                return new Snapshot(a, r, recs);
            }
        });
        return s;
    }

    private <T> T withProductLocks(int[] idx, int k, Work<T> work) {
        if (k == idx.length) {
            return work.run();
        }
        synchronized (productLocks[idx[k]]) {
            return withProductLocks(idx, k + 1, work);
        }
    }

    private void validateId(long id) {
        if (id <= 0) {
            throw new IllegalArgumentException("order id must be positive");
        }
    }

    private void validateProduct(int p) {
        if (p < 0 || p >= productCount) {
            throw new IllegalArgumentException("invalid product");
        }
    }

    private void validateBundle(long[] q) {
        if (q == null || q.length != productCount) {
            throw new IllegalArgumentException("bundle must have one quantity per product");
        }
        boolean positive = false;
        for (long v : q) {
            if (v < 0) {
                throw new IllegalArgumentException("negative bundle quantity");
            }
            if (v > 0) {
                positive = true;
            }
        }
        if (!positive) {
            throw new IllegalArgumentException("bundle must contain a positive quantity");
        }
    }

    private static int[] touchedProducts(long[] q) {
        int count = 0;
        for (long v : q) {
            if (v > 0) {
                count++;
            }
        }
        int[] idx = new int[count];
        int k = 0;
        for (int i = 0; i < q.length; i++) {
            if (q[i] > 0) {
                idx[k++] = i;
            }
        }
        return idx;
    }

    private static int bucketIndex(long id, int capacity) {
        long h = id * 0x9E3779B97F4A7C15L;
        h ^= (h >>> 32);
        return ((int) h) & (capacity - 1);
    }

    // Must hold registryLock.
    private Order findLocked(long id) {
        for (Order o = buckets[bucketIndex(id, buckets.length)]; o != null; o = o.chainNext) {
            if (o.id == id) {
                return o;
            }
        }
        return null;
    }

    // Must hold registryLock.
    private void insertLocked(Order o) {
        if ((orderCount + 1) * 4L > buckets.length * 3L) {
            resizeBuckets();
        }
        int idx = bucketIndex(o.id, buckets.length);
        o.chainNext = buckets[idx];
        buckets[idx] = o;
        if (orderCount == orderList.length) {
            Order[] grown = new Order[orderList.length * 2];
            System.arraycopy(orderList, 0, grown, 0, orderCount);
            orderList = grown;
        }
        orderList[orderCount++] = o;
    }

    // Must hold registryLock.
    private void resizeBuckets() {
        Order[] nb = new Order[buckets.length * 2];
        for (Order head : buckets) {
            Order o = head;
            while (o != null) {
                Order next = o.chainNext;
                int idx = bucketIndex(o.id, nb.length);
                o.chainNext = nb[idx];
                nb[idx] = o;
                o = next;
            }
        }
        buckets = nb;
    }
}

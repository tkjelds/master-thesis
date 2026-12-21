@Warehouse.ThreadSafe
public final class Warehouse {
    @interface ThreadSafe {}

    private static final int BUCKET_COUNT = 256;
    private static final int STOCK_STRIPE_COUNT = 64;

    public enum OrderStatus {
        RESERVED,
        REJECTED,
        SHIPPED,
        CANCELLED
    }

    private static final int OP_RESERVE = 0;
    private static final int OP_SHIP = 1;
    private static final int OP_CANCEL = 2;

    private static final class Order {
        final long id;
        final long[] quantities;
        OrderStatus status;
        Order bucketNext;
        Order orderedNext;

        Order(long id, long[] quantities) {
            this.id = id;
            this.quantities = quantities;
        }
    }

    private static final class Bucket {
        final Object monitor = new Object();
        Order head;
    }

    public static final class OrderRecord {
        private final long id;
        private final long[] quantities;
        private final OrderStatus status;

        private OrderRecord(Order order) {
            this.id = order.id;
            this.quantities = order.quantities.clone();
            this.status = order.status;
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
            this.available = available.clone();
            this.reserved = reserved.clone();
            this.orders = orders.clone();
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

    private final long[] available;
    private final long[] reserved;
    private final Object[] stockMonitors = new Object[STOCK_STRIPE_COUNT];
    private final Bucket[] buckets = new Bucket[BUCKET_COUNT];
    private final Object orderedListMonitor = new Object();
    private Order firstOrdered;
    private Order lastOrdered;

    public Warehouse(long[] initialStock) {
        if (initialStock == null || initialStock.length == 0) {
            throw new IllegalArgumentException("Initial stock must be nonempty");
        }

        available = initialStock.clone();
        reserved = new long[initialStock.length];

        for (int i = 0; i < available.length; i++) {
            if (available[i] < 0) {
                throw new IllegalArgumentException("Stock quantities must be nonnegative");
            }
        }

        for (int i = 0; i < stockMonitors.length; i++) {
            stockMonitors[i] = new Object();
        }
        for (int i = 0; i < buckets.length; i++) {
            buckets[i] = new Bucket();
        }
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }
        if (quantities == null || quantities.length != available.length) {
            throw new IllegalArgumentException("Bundle must contain one quantity per product");
        }

        long[] copiedQuantities = quantities.clone();
        boolean hasPositiveQuantity = false;
        for (long quantity : copiedQuantities) {
            if (quantity < 0) {
                throw new IllegalArgumentException("Bundle quantities must be nonnegative");
            }
            if (quantity > 0) {
                hasPositiveQuantity = true;
            }
        }
        if (!hasPositiveQuantity) {
            throw new IllegalArgumentException("Bundle must contain a positive quantity");
        }

        Order candidate = new Order(orderId, copiedQuantities);
        Bucket bucket = buckets[bucketIndex(orderId)];

        synchronized (bucket.monitor) {
            for (Order current = bucket.head; current != null; current = current.bucketNext) {
                if (current.id == orderId) {
                    throw new IllegalArgumentException("Order ID has already been used");
                }
            }
            return withStockLocks(copiedQuantities, 0, OP_RESERVE, candidate);
        }
    }

    public boolean shipOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }

        Bucket bucket = buckets[bucketIndex(orderId)];
        synchronized (bucket.monitor) {
            Order order = findOrder(bucket, orderId);
            if (order == null) {
                return false;
            }
            return withStockLocks(order.quantities, 0, OP_SHIP, order);
        }
    }

    public boolean cancelOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }

        Bucket bucket = buckets[bucketIndex(orderId)];
        synchronized (bucket.monitor) {
            Order order = findOrder(bucket, orderId);
            if (order == null) {
                return false;
            }
            return withStockLocks(order.quantities, 0, OP_CANCEL, order);
        }
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= available.length) {
            throw new IllegalArgumentException("Invalid product index");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("Restock quantity must be positive");
        }

        synchronized (stockMonitors[product % STOCK_STRIPE_COUNT]) {
            long remainingCapacity = Long.MAX_VALUE - available[product] - reserved[product];
            if (quantity > remainingCapacity) {
                throw new ArithmeticException("Restock would overflow total stock");
            }
            available[product] += quantity;
        }
    }

    public Snapshot snapshot() {
        return snapshotWithBuckets(0);
    }

    private boolean withStockLocks(long[] quantities, int stripe, int operation, Order order) {
        if (stripe == STOCK_STRIPE_COUNT) {
            return applyOperation(operation, order);
        }
        if (usesStripe(quantities, stripe)) {
            synchronized (stockMonitors[stripe]) {
                return withStockLocks(quantities, stripe + 1, operation, order);
            }
        }
        return withStockLocks(quantities, stripe + 1, operation, order);
    }

    private boolean usesStripe(long[] quantities, int stripe) {
        for (int product = stripe; product < quantities.length; product += STOCK_STRIPE_COUNT) {
            if (quantities[product] > 0) {
                return true;
            }
        }
        return false;
    }

    private boolean applyOperation(int operation, Order order) {
        if (operation == OP_RESERVE) {
            for (int i = 0; i < order.quantities.length; i++) {
                if (order.quantities[i] > available[i]) {
                    order.status = OrderStatus.REJECTED;
                    addOrder(order);
                    return false;
                }
            }
            for (int i = 0; i < order.quantities.length; i++) {
                available[i] -= order.quantities[i];
                reserved[i] += order.quantities[i];
            }
            order.status = OrderStatus.RESERVED;
            addOrder(order);
            return true;
        }

        if (order.status != OrderStatus.RESERVED) {
            return false;
        }

        if (operation == OP_SHIP) {
            for (int i = 0; i < order.quantities.length; i++) {
                reserved[i] -= order.quantities[i];
            }
            order.status = OrderStatus.SHIPPED;
            return true;
        }

        for (int i = 0; i < order.quantities.length; i++) {
            reserved[i] -= order.quantities[i];
            available[i] += order.quantities[i];
        }
        order.status = OrderStatus.CANCELLED;
        return true;
    }

    private void addOrder(Order order) {
        Bucket bucket = buckets[bucketIndex(order.id)];
        order.bucketNext = bucket.head;
        bucket.head = order;

        synchronized (orderedListMonitor) {
            if (lastOrdered == null) {
                firstOrdered = order;
            } else {
                lastOrdered.orderedNext = order;
            }
            lastOrdered = order;
        }
    }

    private Order findOrder(Bucket bucket, long orderId) {
        for (Order order = bucket.head; order != null; order = order.bucketNext) {
            if (order.id == orderId) {
                return order;
            }
        }
        return null;
    }

    private int bucketIndex(long orderId) {
        return (int) (orderId % BUCKET_COUNT);
    }

    private Snapshot snapshotWithBuckets(int index) {
        if (index == BUCKET_COUNT) {
            return snapshotWithStockLocks(0);
        }
        synchronized (buckets[index].monitor) {
            return snapshotWithBuckets(index + 1);
        }
    }

    private Snapshot snapshotWithStockLocks(int stripe) {
        if (stripe == STOCK_STRIPE_COUNT) {
            return createSnapshot();
        }
        synchronized (stockMonitors[stripe]) {
            return snapshotWithStockLocks(stripe + 1);
        }
    }

    private Snapshot createSnapshot() {
        OrderRecord[] records;
        synchronized (orderedListMonitor) {
            int count = 0;
            for (Order order = firstOrdered; order != null; order = order.orderedNext) {
                count++;
            }

            records = new OrderRecord[count];
            int index = 0;
            for (Order order = firstOrdered; order != null; order = order.orderedNext) {
                records[index++] = new OrderRecord(order);
            }
        }
        return new Snapshot(available, reserved, records);
    }
}

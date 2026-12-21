@Warehouse.ThreadSafe
public final class Warehouse {
    @interface ThreadSafe {}

    private static final int BUCKET_COUNT = 127;
    private static final int STRIPE_COUNT = 64;

    private static final int RESERVED = 0;
    private static final int REJECTED = 1;
    private static final int SHIPPED = 2;
    private static final int CANCELLED = 3;

    private final long[] available;
    private final long[] reserved;
    private final Object[] bucketLocks = new Object[BUCKET_COUNT];
    private final OrderData[] orderBuckets = new OrderData[BUCKET_COUNT];
    private final Object[] stripeLocks = new Object[STRIPE_COUNT];
    private final Object orderListLock = new Object();

    private OrderData firstOrder;
    private OrderData lastOrder;

    public Warehouse(long[] initialStock) {
        if (initialStock == null || initialStock.length == 0) {
            throw new IllegalArgumentException("Stock must be nonempty");
        }

        available = new long[initialStock.length];
        reserved = new long[initialStock.length];

        for (int i = 0; i < initialStock.length; i++) {
            if (initialStock[i] < 0) {
                throw new IllegalArgumentException("Stock cannot be negative");
            }
            available[i] = initialStock[i];
        }

        for (int i = 0; i < BUCKET_COUNT; i++) {
            bucketLocks[i] = new Object();
        }
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripeLocks[i] = new Object();
        }
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }
        if (quantities == null || quantities.length != available.length) {
            throw new IllegalArgumentException("Bundle must have one quantity per product");
        }

        long[] copiedQuantities = new long[quantities.length];
        boolean hasPositiveQuantity = false;
        for (int i = 0; i < quantities.length; i++) {
            long quantity = quantities[i];
            if (quantity < 0) {
                throw new IllegalArgumentException("Quantities cannot be negative");
            }
            copiedQuantities[i] = quantity;
            if (quantity > 0) {
                hasPositiveQuantity = true;
            }
        }
        if (!hasPositiveQuantity) {
            throw new IllegalArgumentException("Bundle must contain a positive quantity");
        }

        OrderData order = new OrderData(orderId, copiedQuantities);
        int bucket = bucketIndex(orderId);

        synchronized (bucketLocks[bucket]) {
            for (OrderData existing = orderBuckets[bucket];
                 existing != null;
                 existing = existing.nextInBucket) {
                if (existing.orderId == orderId) {
                    throw new IllegalArgumentException("Order ID has already been used");
                }
            }
            return reserveWithStripes(order, bucket, 0);
        }
    }

    public boolean shipOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }

        int bucket = bucketIndex(orderId);
        synchronized (bucketLocks[bucket]) {
            OrderData order = findOrder(bucket, orderId);
            if (order == null || order.status != RESERVED) {
                return false;
            }
            return finishWithStripes(order, 0, true);
        }
    }

    public boolean cancelOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }

        int bucket = bucketIndex(orderId);
        synchronized (bucketLocks[bucket]) {
            OrderData order = findOrder(bucket, orderId);
            if (order == null || order.status != RESERVED) {
                return false;
            }
            return finishWithStripes(order, 0, false);
        }
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= available.length) {
            throw new IllegalArgumentException("Invalid product");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("Restock quantity must be positive");
        }

        synchronized (stripeLocks[stripeIndex(product)]) {
            long total = available[product] + reserved[product];
            if (quantity > Long.MAX_VALUE - total) {
                throw new IllegalArgumentException("Restock would overflow total stock");
            }
            available[product] += quantity;
        }
    }

    public Snapshot snapshot() {
        return snapshotWithBuckets(0);
    }

    private boolean reserveWithStripes(OrderData order, int bucket, int stripe) {
        if (stripe == STRIPE_COUNT) {
            for (int i = 0; i < order.quantities.length; i++) {
                if (order.quantities[i] > available[i]) {
                    order.status = REJECTED;
                    addOrder(order, bucket);
                    return false;
                }
            }

            for (int i = 0; i < order.quantities.length; i++) {
                long quantity = order.quantities[i];
                available[i] -= quantity;
                reserved[i] += quantity;
            }
            order.status = RESERVED;
            addOrder(order, bucket);
            return true;
        }

        if (!orderUsesStripe(order, stripe)) {
            return reserveWithStripes(order, bucket, stripe + 1);
        }
        synchronized (stripeLocks[stripe]) {
            return reserveWithStripes(order, bucket, stripe + 1);
        }
    }

    private boolean finishWithStripes(OrderData order, int stripe, boolean ship) {
        if (stripe == STRIPE_COUNT) {
            for (int i = 0; i < order.quantities.length; i++) {
                long quantity = order.quantities[i];
                if (quantity > 0) {
                    reserved[i] -= quantity;
                    if (!ship) {
                        available[i] += quantity;
                    }
                }
            }
            order.status = ship ? SHIPPED : CANCELLED;
            return true;
        }

        if (!orderUsesStripe(order, stripe)) {
            return finishWithStripes(order, stripe + 1, ship);
        }
        synchronized (stripeLocks[stripe]) {
            return finishWithStripes(order, stripe + 1, ship);
        }
    }

    private boolean orderUsesStripe(OrderData order, int stripe) {
        for (int i = 0; i < order.quantities.length; i++) {
            if (order.quantities[i] > 0 && stripeIndex(i) == stripe) {
                return true;
            }
        }
        return false;
    }

    private Snapshot snapshotWithBuckets(int bucket) {
        if (bucket == BUCKET_COUNT) {
            return snapshotWithStripes(0);
        }
        synchronized (bucketLocks[bucket]) {
            return snapshotWithBuckets(bucket + 1);
        }
    }

    private Snapshot snapshotWithStripes(int stripe) {
        if (stripe == STRIPE_COUNT) {
            return createSnapshot();
        }
        synchronized (stripeLocks[stripe]) {
            return snapshotWithStripes(stripe + 1);
        }
    }

    private Snapshot createSnapshot() {
        long[] availableCopy = new long[available.length];
        long[] reservedCopy = new long[reserved.length];
        for (int i = 0; i < available.length; i++) {
            availableCopy[i] = available[i];
            reservedCopy[i] = reserved[i];
        }

        synchronized (orderListLock) {
            int count = 0;
            for (OrderData order = firstOrder; order != null; order = order.nextInOrder) {
                count++;
            }

            OrderRecord[] records = new OrderRecord[count];
            int index = 0;
            for (OrderData order = firstOrder; order != null; order = order.nextInOrder) {
                records[index++] = new OrderRecord(
                    order.orderId,
                    copyArray(order.quantities),
                    toOrderStatus(order.status)
                );
            }
            return new Snapshot(availableCopy, reservedCopy, records);
        }
    }

    private void addOrder(OrderData order, int bucket) {
        order.nextInBucket = orderBuckets[bucket];
        orderBuckets[bucket] = order;

        synchronized (orderListLock) {
            if (lastOrder == null) {
                firstOrder = order;
            } else {
                lastOrder.nextInOrder = order;
            }
            lastOrder = order;
        }
    }

    private OrderData findOrder(int bucket, long orderId) {
        for (OrderData order = orderBuckets[bucket];
             order != null;
             order = order.nextInBucket) {
            if (order.orderId == orderId) {
                return order;
            }
        }
        return null;
    }

    private int bucketIndex(long orderId) {
        return (int) (orderId % BUCKET_COUNT);
    }

    private int stripeIndex(int product) {
        return product % STRIPE_COUNT;
    }

    private static long[] copyArray(long[] source) {
        long[] copy = new long[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static OrderStatus toOrderStatus(int status) {
        switch (status) {
            case RESERVED:
                return OrderStatus.RESERVED;
            case REJECTED:
                return OrderStatus.REJECTED;
            case SHIPPED:
                return OrderStatus.SHIPPED;
            case CANCELLED:
                return OrderStatus.CANCELLED;
            default:
                throw new IllegalStateException("Unknown order status");
        }
    }

    private static final class OrderData {
        private final long orderId;
        private final long[] quantities;
        private int status;
        private OrderData nextInBucket;
        private OrderData nextInOrder;

        private OrderData(long orderId, long[] quantities) {
            this.orderId = orderId;
            this.quantities = quantities;
        }
    }

    public enum OrderStatus {
        RESERVED,
        REJECTED,
        SHIPPED,
        CANCELLED
    }

    public static final class OrderRecord {
        public final long orderId;
        public final OrderStatus status;
        private final long[] quantities;

        private OrderRecord(long orderId, long[] quantities, OrderStatus status) {
            this.orderId = orderId;
            this.quantities = quantities;
            this.status = status;
        }

        public long getOrderId() {
            return orderId;
        }

        public long[] getQuantities() {
            return copyArray(quantities);
        }

        public OrderStatus getStatus() {
            return status;
        }
    }

    public static final class Snapshot {
        public final long[] available;
        public final long[] reserved;
        public final OrderRecord[] orders;

        private Snapshot(long[] available, long[] reserved, OrderRecord[] orders) {
            this.available = available;
            this.reserved = reserved;
            this.orders = orders;
        }

        public long[] getAvailable() {
            return copyArray(available);
        }

        public long[] getReserved() {
            return copyArray(reserved);
        }

        public OrderRecord[] getOrders() {
            OrderRecord[] copy = new OrderRecord[orders.length];
            for (int i = 0; i < orders.length; i++) {
                OrderRecord order = orders[i];
                copy[i] = new OrderRecord(
                    order.orderId,
                    copyArray(order.quantities),
                    order.status
                );
            }
            return copy;
        }
    }
}

@Warehouse.ThreadSafe
public final class Warehouse {
    @interface ThreadSafe {}

    public enum OrderStatus {
        RESERVED,
        REJECTED,
        SHIPPED,
        CANCELLED
    }

    public static final class OrderSnapshot {
        private final long orderId;
        private final long[] quantities;
        private final OrderStatus status;

        private OrderSnapshot(long orderId, long[] quantities, OrderStatus status) {
            this.orderId = orderId;
            this.quantities = quantities.clone();
            this.status = status;
        }

        public long orderId() {
            return orderId;
        }

        public long[] quantities() {
            return quantities.clone();
        }

        public OrderStatus status() {
            return status;
        }
    }

    public static final class Snapshot {
        private final long[] available;
        private final long[] reserved;
        private final OrderSnapshot[] orders;

        private Snapshot(long[] available, long[] reserved, OrderSnapshot[] orders) {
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

        public OrderSnapshot[] orders() {
            return orders.clone();
        }
    }

    private static final class Order {
        final long orderId;
        final long[] quantities;
        OrderStatus status;
        Order hashNext;
        Order orderNext;

        Order(long orderId, long[] quantities, OrderStatus status) {
            this.orderId = orderId;
            this.quantities = quantities;
            this.status = status;
        }
    }

    private interface Action<T> {
        T run();
    }

    private final long[] available;
    private final long[] reserved;
    private final Object[] productLocks;
    private final Object orderLock = new Object();

    private Order[] orderBuckets = new Order[16];
    private int orderCount;
    private Order firstOrder;
    private Order lastOrder;

    public Warehouse(long[] initialStock) {
        if (initialStock == null || initialStock.length == 0) {
            throw new IllegalArgumentException("Stock must be a nonempty array");
        }

        this.available = initialStock.clone();
        this.reserved = new long[initialStock.length];
        this.productLocks = new Object[initialStock.length];

        for (int i = 0; i < initialStock.length; i++) {
            if (initialStock[i] < 0) {
                throw new IllegalArgumentException("Stock quantities must be nonnegative");
            }
            productLocks[i] = new Object();
        }
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }
        if (quantities == null || quantities.length != available.length) {
            throw new IllegalArgumentException("Bundle must contain one quantity per product");
        }

        final long[] bundle = quantities.clone();
        boolean hasPositiveQuantity = false;
        int lockCount = 0;

        for (int i = 0; i < bundle.length; i++) {
            if (bundle[i] < 0) {
                throw new IllegalArgumentException("Bundle quantities must be nonnegative");
            }
            if (bundle[i] > 0) {
                hasPositiveQuantity = true;
                lockCount++;
            }
        }
        if (!hasPositiveQuantity) {
            throw new IllegalArgumentException("Bundle must contain a positive quantity");
        }

        final int[] indexes = new int[lockCount];
        int nextIndex = 0;
        for (int i = 0; i < bundle.length; i++) {
            if (bundle[i] > 0) {
                indexes[nextIndex++] = i;
            }
        }

        return withProductLocks(indexes, 0, new Action<Boolean>() {
            @Override
            public Boolean run() {
                synchronized (orderLock) {
                    if (findOrder(orderId) != null) {
                        throw new IllegalArgumentException("Order ID has already been used");
                    }

                    boolean canReserve = true;
                    for (int i = 0; i < bundle.length; i++) {
                        if (bundle[i] > available[i]) {
                            canReserve = false;
                            break;
                        }
                    }

                    OrderStatus status = canReserve
                            ? OrderStatus.RESERVED
                            : OrderStatus.REJECTED;
                    Order order = new Order(orderId, bundle, status);
                    ensureOrderCapacity();

                    if (canReserve) {
                        for (int i = 0; i < bundle.length; i++) {
                            available[i] -= bundle[i];
                            reserved[i] += bundle[i];
                        }
                    }

                    insertOrder(order);
                    return canReserve;
                }
            }
        });
    }

    public boolean shipOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }

        final Order order;
        synchronized (orderLock) {
            order = findOrder(orderId);
        }
        if (order == null) {
            return false;
        }

        int lockCount = positiveQuantityCount(order.quantities);
        final int[] indexes = positiveIndexes(order.quantities, lockCount);

        return withProductLocks(indexes, 0, new Action<Boolean>() {
            @Override
            public Boolean run() {
                synchronized (orderLock) {
                    if (order.status != OrderStatus.RESERVED) {
                        return false;
                    }

                    for (int i = 0; i < order.quantities.length; i++) {
                        reserved[i] -= order.quantities[i];
                    }
                    order.status = OrderStatus.SHIPPED;
                    return true;
                }
            }
        });
    }

    public boolean cancelOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }

        final Order order;
        synchronized (orderLock) {
            order = findOrder(orderId);
        }
        if (order == null) {
            return false;
        }

        int lockCount = positiveQuantityCount(order.quantities);
        final int[] indexes = positiveIndexes(order.quantities, lockCount);

        return withProductLocks(indexes, 0, new Action<Boolean>() {
            @Override
            public Boolean run() {
                synchronized (orderLock) {
                    if (order.status != OrderStatus.RESERVED) {
                        return false;
                    }

                    for (int i = 0; i < order.quantities.length; i++) {
                        reserved[i] -= order.quantities[i];
                        available[i] += order.quantities[i];
                    }
                    order.status = OrderStatus.CANCELLED;
                    return true;
                }
            }
        });
    }

    public void restock(final int product, final long quantity) {
        if (product < 0 || product >= available.length) {
            throw new IllegalArgumentException("Invalid product index");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("Restock quantity must be positive");
        }

        synchronized (productLocks[product]) {
            long currentAvailable = available[product];
            long currentReserved = reserved[product];

            if (currentReserved > Long.MAX_VALUE - currentAvailable
                    || quantity > Long.MAX_VALUE - currentAvailable - currentReserved) {
                throw new IllegalArgumentException("Restock would overflow total stock");
            }

            available[product] = currentAvailable + quantity;
        }
    }

    public Snapshot snapshot() {
        int[] indexes = new int[available.length];
        for (int i = 0; i < indexes.length; i++) {
            indexes[i] = i;
        }

        return withProductLocks(indexes, 0, new Action<Snapshot>() {
            @Override
            public Snapshot run() {
                synchronized (orderLock) {
                    long[] availableCopy = available.clone();
                    long[] reservedCopy = reserved.clone();
                    OrderSnapshot[] orderCopies = new OrderSnapshot[orderCount];

                    int i = 0;
                    for (Order order = firstOrder; order != null; order = order.orderNext) {
                        orderCopies[i++] = new OrderSnapshot(
                                order.orderId, order.quantities, order.status);
                    }

                    return new Snapshot(availableCopy, reservedCopy, orderCopies);
                }
            }
        });
    }

    private <T> T withProductLocks(int[] indexes, int position, Action<T> action) {
        if (position == indexes.length) {
            return action.run();
        }

        synchronized (productLocks[indexes[position]]) {
            return withProductLocks(indexes, position + 1, action);
        }
    }

    private int positiveQuantityCount(long[] quantities) {
        int count = 0;
        for (int i = 0; i < quantities.length; i++) {
            if (quantities[i] > 0) {
                count++;
            }
        }
        return count;
    }

    private int[] positiveIndexes(long[] quantities, int count) {
        int[] indexes = new int[count];
        int next = 0;
        for (int i = 0; i < quantities.length; i++) {
            if (quantities[i] > 0) {
                indexes[next++] = i;
            }
        }
        return indexes;
    }

    private Order findOrder(long orderId) {
        int bucket = bucketIndex(orderId, orderBuckets.length);
        for (Order order = orderBuckets[bucket]; order != null; order = order.hashNext) {
            if (order.orderId == orderId) {
                return order;
            }
        }
        return null;
    }

    private void ensureOrderCapacity() {
        if (orderCount < orderBuckets.length * 3 / 4
                || orderBuckets.length >= (1 << 30)) {
            return;
        }

        Order[] replacement = new Order[orderBuckets.length * 2];
        for (Order order = firstOrder; order != null; order = order.orderNext) {
            int bucket = bucketIndex(order.orderId, replacement.length);
            order.hashNext = replacement[bucket];
            replacement[bucket] = order;
        }
        orderBuckets = replacement;
    }

    private void insertOrder(Order order) {
        int bucket = bucketIndex(order.orderId, orderBuckets.length);
        order.hashNext = orderBuckets[bucket];
        orderBuckets[bucket] = order;

        if (lastOrder == null) {
            firstOrder = order;
        } else {
            lastOrder.orderNext = order;
        }
        lastOrder = order;
        orderCount++;
    }

    private int bucketIndex(long orderId, int bucketCount) {
        long mixed = orderId ^ (orderId >>> 32);
        return ((int) mixed) & (bucketCount - 1);
    }
}

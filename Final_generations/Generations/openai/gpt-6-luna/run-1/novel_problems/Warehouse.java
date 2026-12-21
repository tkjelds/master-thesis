@Warehouse.ThreadSafe
public final class Warehouse {
    @interface ThreadSafe {}

    private static final int BUCKET_COUNT = 257;
    private static final int STRIPE_COUNT = 64;

    private final long[] available;
    private final long[] reserved;
    private final Object[] productStripes;
    private final OrderBucket[] orderBuckets;

    public enum OrderStatus {
        RESERVED,
        REJECTED,
        SHIPPED,
        CANCELLED
    }

    public static final class OrderRecord {
        private final long orderId;
        private final long[] quantities;
        private final OrderStatus status;

        private OrderRecord(long orderId, long[] quantities, OrderStatus status) {
            this.orderId = orderId;
            this.quantities = quantities.clone();
            this.status = status;
        }

        public long getOrderId() {
            return orderId;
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

    private static final class Order {
        private final long orderId;
        private final long[] quantities;
        private OrderStatus status;
        private Order next;

        private Order(long orderId, long[] quantities) {
            this.orderId = orderId;
            this.quantities = quantities;
        }
    }

    private static final class OrderBucket {
        private Order head;
    }

    private interface Action {
        void run();
    }

    public Warehouse(long[] initialStock) {
        if (initialStock == null || initialStock.length == 0) {
            throw new IllegalArgumentException("Initial stock must be nonempty");
        }

        this.available = new long[initialStock.length];
        this.reserved = new long[initialStock.length];
        for (int i = 0; i < initialStock.length; i++) {
            if (initialStock[i] < 0) {
                throw new IllegalArgumentException("Stock quantities must be nonnegative");
            }
            this.available[i] = initialStock[i];
        }

        this.productStripes = new Object[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            productStripes[i] = new Object();
        }

        this.orderBuckets = new OrderBucket[BUCKET_COUNT];
        for (int i = 0; i < BUCKET_COUNT; i++) {
            orderBuckets[i] = new OrderBucket();
        }
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        validateOrderId(orderId);
        long[] copied = copyAndValidateBundle(quantities);
        OrderBucket bucket = orderBuckets[bucketIndex(orderId)];

        synchronized (bucket) {
            if (findOrder(bucket, orderId) != null) {
                throw new IllegalArgumentException("Order ID has already been used");
            }

            final Order order = new Order(orderId, copied);
            int[] stripes = stripesFor(copied);
            withStripes(stripes, 0, new Action() {
                public void run() {
                    boolean canReserve = true;
                    for (int i = 0; i < copied.length; i++) {
                        if (copied[i] > available[i]) {
                            canReserve = false;
                            break;
                        }
                    }

                    if (canReserve) {
                        for (int i = 0; i < copied.length; i++) {
                            if (copied[i] != 0) {
                                available[i] -= copied[i];
                                reserved[i] += copied[i];
                            }
                        }
                        order.status = OrderStatus.RESERVED;
                    } else {
                        order.status = OrderStatus.REJECTED;
                    }

                    order.next = bucket.head;
                    bucket.head = order;
                }
            });
            return order.status == OrderStatus.RESERVED;
        }
    }

    public boolean shipOrder(long orderId) {
        validateOrderId(orderId);
        OrderBucket bucket = orderBuckets[bucketIndex(orderId)];

        synchronized (bucket) {
            Order order = findOrder(bucket, orderId);
            if (order == null || order.status != OrderStatus.RESERVED) {
                return false;
            }

            final Order target = order;
            int[] stripes = stripesFor(order.quantities);
            withStripes(stripes, 0, new Action() {
                public void run() {
                    for (int i = 0; i < target.quantities.length; i++) {
                        if (target.quantities[i] != 0) {
                            reserved[i] -= target.quantities[i];
                        }
                    }
                    target.status = OrderStatus.SHIPPED;
                }
            });
            return true;
        }
    }

    public boolean cancelOrder(long orderId) {
        validateOrderId(orderId);
        OrderBucket bucket = orderBuckets[bucketIndex(orderId)];

        synchronized (bucket) {
            Order order = findOrder(bucket, orderId);
            if (order == null || order.status != OrderStatus.RESERVED) {
                return false;
            }

            final Order target = order;
            int[] stripes = stripesFor(order.quantities);
            withStripes(stripes, 0, new Action() {
                public void run() {
                    for (int i = 0; i < target.quantities.length; i++) {
                        if (target.quantities[i] != 0) {
                            reserved[i] -= target.quantities[i];
                            available[i] += target.quantities[i];
                        }
                    }
                    target.status = OrderStatus.CANCELLED;
                }
            });
            return true;
        }
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= available.length || quantity <= 0) {
            throw new IllegalArgumentException("Invalid product or restock quantity");
        }

        final int targetProduct = product;
        final long addition = quantity;
        int stripe = product % STRIPE_COUNT;
        synchronized (productStripes[stripe]) {
            long currentAvailable = available[targetProduct];
            long currentReserved = reserved[targetProduct];

            if (currentAvailable > Long.MAX_VALUE - currentReserved) {
                throw new ArithmeticException("Total stock overflow");
            }
            long total = currentAvailable + currentReserved;
            if (total > Long.MAX_VALUE - addition) {
                throw new ArithmeticException("Total stock overflow");
            }

            available[targetProduct] = currentAvailable + addition;
        }
    }

    public Snapshot snapshot() {
        final Snapshot[] result = new Snapshot[1];
        withAllBuckets(0, new Action() {
            public void run() {
                withAllStripes(0, new Action() {
                    public void run() {
                        int count = 0;
                        for (int i = 0; i < orderBuckets.length; i++) {
                            for (Order order = orderBuckets[i].head; order != null; order = order.next) {
                                count++;
                            }
                        }

                        OrderRecord[] records = new OrderRecord[count];
                        int position = 0;
                        for (int i = 0; i < orderBuckets.length; i++) {
                            for (Order order = orderBuckets[i].head; order != null; order = order.next) {
                                records[position++] =
                                        new OrderRecord(order.orderId, order.quantities, order.status);
                            }
                        }

                        sortByOrderId(records);
                        result[0] = new Snapshot(available, reserved, records);
                    }
                });
            }
        });
        return result[0];
    }

    private long[] copyAndValidateBundle(long[] quantities) {
        if (quantities == null || quantities.length != available.length) {
            throw new IllegalArgumentException("Bundle must have one quantity per product");
        }

        long[] copy = new long[quantities.length];
        boolean hasPositiveQuantity = false;
        for (int i = 0; i < quantities.length; i++) {
            long quantity = quantities[i];
            if (quantity < 0) {
                throw new IllegalArgumentException("Bundle quantities must be nonnegative");
            }
            copy[i] = quantity;
            if (quantity > 0) {
                hasPositiveQuantity = true;
            }
        }
        if (!hasPositiveQuantity) {
            throw new IllegalArgumentException("Bundle must contain a positive quantity");
        }
        return copy;
    }

    private static void validateOrderId(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }
    }

    private static int bucketIndex(long orderId) {
        long value = orderId;
        value ^= value >>> 33;
        value *= 0xff51afd7ed558ccdL;
        value ^= value >>> 33;
        value *= 0xc4ceb9fe1a85ec53L;
        value ^= value >>> 33;
        return (int) (value % BUCKET_COUNT);
    }

    private static Order findOrder(OrderBucket bucket, long orderId) {
        for (Order order = bucket.head; order != null; order = order.next) {
            if (order.orderId == orderId) {
                return order;
            }
        }
        return null;
    }

    private int[] stripesFor(long[] quantities) {
        boolean[] selected = new boolean[STRIPE_COUNT];
        int count = 0;
        for (int i = 0; i < quantities.length; i++) {
            if (quantities[i] != 0) {
                int stripe = i % STRIPE_COUNT;
                if (!selected[stripe]) {
                    selected[stripe] = true;
                    count++;
                }
            }
        }

        int[] stripes = new int[count];
        int position = 0;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            if (selected[i]) {
                stripes[position++] = i;
            }
        }
        return stripes;
    }

    private void withStripes(int[] stripes, int position, Action action) {
        if (position == stripes.length) {
            action.run();
            return;
        }
        synchronized (productStripes[stripes[position]]) {
            withStripes(stripes, position + 1, action);
        }
    }

    private void withAllStripes(int position, Action action) {
        if (position == STRIPE_COUNT) {
            action.run();
            return;
        }
        synchronized (productStripes[position]) {
            withAllStripes(position + 1, action);
        }
    }

    private void withAllBuckets(int position, Action action) {
        if (position == BUCKET_COUNT) {
            action.run();
            return;
        }
        synchronized (orderBuckets[position]) {
            withAllBuckets(position + 1, action);
        }
    }

    private static void sortByOrderId(OrderRecord[] records) {
        int length = records.length;
        for (int start = length / 2 - 1; start >= 0; start--) {
            siftDown(records, start, length);
        }
        for (int end = length - 1; end > 0; end--) {
            OrderRecord temporary = records[0];
            records[0] = records[end];
            records[end] = temporary;
            siftDown(records, 0, end);
        }
    }

    private static void siftDown(OrderRecord[] records, int root, int end) {
        while (root < end / 2) {
            int child = root * 2 + 1;
            if (child + 1 < end
                    && records[child].orderId < records[child + 1].orderId) {
                child++;
            }
            if (records[root].orderId >= records[child].orderId) {
                return;
            }
            OrderRecord temporary = records[root];
            records[root] = records[child];
            records[child] = temporary;
            root = child;
        }
    }
}

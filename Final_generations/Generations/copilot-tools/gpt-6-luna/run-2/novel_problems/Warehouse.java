@Warehouse.ThreadSafe
public final class Warehouse {
    @interface ThreadSafe {}

    private static final int ORDER_SHARD_COUNT = 64;

    public enum OrderStatus {
        RESERVED,
        REJECTED,
        SHIPPED,
        CANCELLED
    }

    public static final class OrderRecord {
        public final long orderId;
        public final long[] quantities;
        public final OrderStatus status;
        private final long sequence;

        private OrderRecord(long orderId, long[] quantities, OrderStatus status, long sequence) {
            this.orderId = orderId;
            this.quantities = copyOf(quantities);
            this.status = status;
            this.sequence = sequence;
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
    }

    private interface LockedOperation {
        void run();
    }

    private static final class OrderState {
        private final long orderId;
        private final long[] quantities;
        private long sequence;
        private OrderStatus status;
        private OrderState next;

        private OrderState(long orderId, long[] quantities) {
            this.orderId = orderId;
            this.quantities = quantities;
        }
    }

    private final long[] available;
    private final long[] reserved;
    private final Object[] productLocks;
    private final Object[] orderLocks;
    private final OrderState[] orderHeads;
    private final OrderState[] orderTails;
    private final Object sequenceLock = new Object();
    private long nextSequence;

    public Warehouse(long[] initialStock) {
        if (initialStock == null || initialStock.length == 0) {
            throw new IllegalArgumentException("Stock must be a nonempty array");
        }

        available = copyOf(initialStock);
        for (int i = 0; i < available.length; i++) {
            if (available[i] < 0) {
                throw new IllegalArgumentException("Stock quantities must be nonnegative");
            }
        }

        reserved = new long[available.length];
        productLocks = new Object[available.length];
        for (int i = 0; i < productLocks.length; i++) {
            productLocks[i] = new Object();
        }

        orderLocks = new Object[ORDER_SHARD_COUNT];
        orderHeads = new OrderState[ORDER_SHARD_COUNT];
        orderTails = new OrderState[ORDER_SHARD_COUNT];
        for (int i = 0; i < ORDER_SHARD_COUNT; i++) {
            orderLocks[i] = new Object();
        }
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        if (orderId <= 0 || quantities == null || quantities.length != available.length) {
            throw new IllegalArgumentException("Invalid order ID or bundle");
        }

        long[] bundle = copyOf(quantities);
        boolean hasPositiveQuantity = false;
        for (int i = 0; i < bundle.length; i++) {
            if (bundle[i] < 0) {
                throw new IllegalArgumentException("Bundle quantities must be nonnegative");
            }
            if (bundle[i] > 0) {
                hasPositiveQuantity = true;
            }
        }
        if (!hasPositiveQuantity) {
            throw new IllegalArgumentException("Bundle must contain a positive quantity");
        }

        final int shard = shardFor(orderId);
        final int[] products = productsIn(bundle);
        final OrderState newOrder = new OrderState(orderId, bundle);
        final boolean[] result = new boolean[1];

        withProductLocks(products, 0, shard, new LockedOperation() {
            @Override
            public void run() {
                if (findOrder(shard, orderId) != null) {
                    throw new IllegalArgumentException("Order ID has already been used");
                }

                boolean canReserve = true;
                for (int i = 0; i < bundle.length; i++) {
                    if (available[i] < bundle[i]) {
                        canReserve = false;
                        break;
                    }
                }

                synchronized (sequenceLock) {
                    newOrder.sequence = nextSequence++;
                }

                if (canReserve) {
                    newOrder.status = OrderStatus.RESERVED;
                    for (int i = 0; i < bundle.length; i++) {
                        available[i] -= bundle[i];
                        reserved[i] += bundle[i];
                    }
                    result[0] = true;
                } else {
                    newOrder.status = OrderStatus.REJECTED;
                }
                appendOrder(shard, newOrder);
            }
        });

        return result[0];
    }

    public boolean shipOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }

        final int shard = shardFor(orderId);
        OrderState found;
        synchronized (orderLocks[shard]) {
            found = findOrder(shard, orderId);
        }
        if (found == null) {
            return false;
        }

        final long[] bundle = found.quantities;
        final int[] products = productsIn(bundle);
        final boolean[] result = new boolean[1];

        withProductLocks(products, 0, shard, new LockedOperation() {
            @Override
            public void run() {
                OrderState order = findOrder(shard, orderId);
                if (order == null || order.status != OrderStatus.RESERVED) {
                    return;
                }

                for (int i = 0; i < bundle.length; i++) {
                    reserved[i] -= bundle[i];
                }
                order.status = OrderStatus.SHIPPED;
                result[0] = true;
            }
        });

        return result[0];
    }

    public boolean cancelOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }

        final int shard = shardFor(orderId);
        OrderState found;
        synchronized (orderLocks[shard]) {
            found = findOrder(shard, orderId);
        }
        if (found == null) {
            return false;
        }

        final long[] bundle = found.quantities;
        final int[] products = productsIn(bundle);
        final boolean[] result = new boolean[1];

        withProductLocks(products, 0, shard, new LockedOperation() {
            @Override
            public void run() {
                OrderState order = findOrder(shard, orderId);
                if (order == null || order.status != OrderStatus.RESERVED) {
                    return;
                }

                for (int i = 0; i < bundle.length; i++) {
                    reserved[i] -= bundle[i];
                    available[i] += bundle[i];
                }
                order.status = OrderStatus.CANCELLED;
                result[0] = true;
            }
        });

        return result[0];
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= available.length || quantity <= 0) {
            throw new IllegalArgumentException("Invalid product or restock quantity");
        }

        synchronized (productLocks[product]) {
            long total = available[product] + reserved[product];
            if (total < available[product] || quantity > Long.MAX_VALUE - total) {
                throw new IllegalArgumentException("Restock would overflow total stock");
            }
            available[product] += quantity;
        }
    }

    public Snapshot snapshot() {
        final Snapshot[] result = new Snapshot[1];
        int[] allProducts = new int[available.length];
        for (int i = 0; i < allProducts.length; i++) {
            allProducts[i] = i;
        }

        withProductLocks(allProducts, 0, -1, new LockedOperation() {
            @Override
            public void run() {
                withOrderLocks(0, new LockedOperation() {
                    @Override
                    public void run() {
                        long[] availableCopy = copyOf(available);
                        long[] reservedCopy = copyOf(reserved);

                        int count = 0;
                        for (int shard = 0; shard < ORDER_SHARD_COUNT; shard++) {
                            for (OrderState order = orderHeads[shard]; order != null; order = order.next) {
                                count++;
                            }
                        }

                        OrderRecord[] records = new OrderRecord[count];
                        int index = 0;
                        for (int shard = 0; shard < ORDER_SHARD_COUNT; shard++) {
                            for (OrderState order = orderHeads[shard]; order != null; order = order.next) {
                                records[index++] = new OrderRecord(
                                    order.orderId, order.quantities, order.status, order.sequence
                                );
                            }
                        }

                        for (int i = 1; i < records.length; i++) {
                            OrderRecord record = records[i];
                            int j = i - 1;
                            while (j >= 0 && records[j].sequence > record.sequence) {
                                records[j + 1] = records[j];
                                j--;
                            }
                            records[j + 1] = record;
                        }

                        result[0] = new Snapshot(availableCopy, reservedCopy, records);
                    }
                });
            }
        });

        return result[0];
    }

    private void withProductLocks(
        int[] products,
        int position,
        int orderShard,
        LockedOperation operation
    ) {
        if (position < products.length) {
            synchronized (productLocks[products[position]]) {
                withProductLocks(products, position + 1, orderShard, operation);
            }
        } else if (orderShard >= 0) {
            synchronized (orderLocks[orderShard]) {
                operation.run();
            }
        } else {
            operation.run();
        }
    }

    private void withOrderLocks(int shard, LockedOperation operation) {
        if (shard == ORDER_SHARD_COUNT) {
            operation.run();
            return;
        }
        synchronized (orderLocks[shard]) {
            withOrderLocks(shard + 1, operation);
        }
    }

    private OrderState findOrder(int shard, long orderId) {
        for (OrderState order = orderHeads[shard]; order != null; order = order.next) {
            if (order.orderId == orderId) {
                return order;
            }
        }
        return null;
    }

    private void appendOrder(int shard, OrderState order) {
        if (orderTails[shard] == null) {
            orderHeads[shard] = order;
        } else {
            orderTails[shard].next = order;
        }
        orderTails[shard] = order;
    }

    private static int shardFor(long orderId) {
        return (int) (orderId % ORDER_SHARD_COUNT);
    }

    private static int[] productsIn(long[] quantities) {
        int count = 0;
        for (int i = 0; i < quantities.length; i++) {
            if (quantities[i] > 0) {
                count++;
            }
        }

        int[] products = new int[count];
        int index = 0;
        for (int i = 0; i < quantities.length; i++) {
            if (quantities[i] > 0) {
                products[index++] = i;
            }
        }
        return products;
    }

    private static long[] copyOf(long[] source) {
        long[] copy = new long[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }
}

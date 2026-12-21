@Warehouse.ThreadSafe
public class Warehouse {
    @interface ThreadSafe {}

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
        private final OrderRecord[] orders;

        private Snapshot(long[] available, long[] reserved, OrderRecord[] orders) {
            this.available = available.clone();
            this.reserved = reserved.clone();
            this.orders = orders.clone();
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

    private static final class OrderState {
        private final long orderId;
        private final long[] quantities;
        private OrderStatus status;
        private OrderState next;

        private OrderState(long orderId, long[] quantities, OrderStatus status) {
            this.orderId = orderId;
            this.quantities = quantities;
            this.status = status;
        }
    }

    private final long[] available;
    private final long[] reserved;
    private final Object[] productLocks;
    private final Object registryLock = new Object();
    private OrderState firstOrder;
    private OrderState lastOrder;

    public Warehouse(long[] initialStock) {
        if (initialStock == null || initialStock.length == 0) {
            throw new IllegalArgumentException("Stock must be a nonempty array");
        }

        long[] copiedStock = initialStock.clone();
        for (long quantity : copiedStock) {
            if (quantity < 0) {
                throw new IllegalArgumentException("Stock quantities must be nonnegative");
            }
        }

        this.available = copiedStock;
        this.reserved = new long[copiedStock.length];
        this.productLocks = new Object[copiedStock.length];
        for (int i = 0; i < productLocks.length; i++) {
            productLocks[i] = new Object();
        }
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }
        if (quantities == null || quantities.length != available.length) {
            throw new IllegalArgumentException("Bundle must have one quantity per product");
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

        synchronized (registryLock) {
            if (findOrderLocked(orderId) != null) {
                throw new IllegalArgumentException("Order ID has already been used");
            }
        }

        return reserveWithLocks(orderId, copiedQuantities, 0);
    }

    public boolean shipOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }

        OrderState order;
        synchronized (registryLock) {
            order = findOrderLocked(orderId);
        }
        if (order == null) {
            return false;
        }

        return shipWithLocks(order, 0);
    }

    public boolean cancelOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }

        OrderState order;
        synchronized (registryLock) {
            order = findOrderLocked(orderId);
        }
        if (order == null) {
            return false;
        }

        return cancelWithLocks(order, 0);
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= available.length) {
            throw new IllegalArgumentException("Invalid product index");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("Restock quantity must be positive");
        }

        synchronized (productLocks[product]) {
            long total = available[product] + reserved[product];
            if (quantity > Long.MAX_VALUE - total) {
                throw new ArithmeticException("Restock would overflow total stock");
            }
            available[product] += quantity;
        }
    }

    public Snapshot snapshot() {
        return snapshotWithLocks(0);
    }

    private boolean reserveWithLocks(long orderId, long[] quantities, int product) {
        if (product == available.length) {
            return reserveLocked(orderId, quantities);
        }
        if (quantities[product] == 0) {
            return reserveWithLocks(orderId, quantities, product + 1);
        }

        synchronized (productLocks[product]) {
            return reserveWithLocks(orderId, quantities, product + 1);
        }
    }

    private boolean reserveLocked(long orderId, long[] quantities) {
        synchronized (registryLock) {
            if (findOrderLocked(orderId) != null) {
                throw new IllegalArgumentException("Order ID has already been used");
            }

            boolean canReserve = true;
            for (int i = 0; i < quantities.length; i++) {
                if (available[i] < quantities[i]) {
                    canReserve = false;
                    break;
                }
            }

            OrderState order;
            if (canReserve) {
                for (int i = 0; i < quantities.length; i++) {
                    available[i] -= quantities[i];
                    reserved[i] += quantities[i];
                }
                order = new OrderState(orderId, quantities, OrderStatus.RESERVED);
            } else {
                order = new OrderState(orderId, quantities, OrderStatus.REJECTED);
            }

            appendOrderLocked(order);
            return canReserve;
        }
    }

    private boolean shipWithLocks(OrderState order, int product) {
        if (product == available.length) {
            if (order.status != OrderStatus.RESERVED) {
                return false;
            }
            for (int i = 0; i < order.quantities.length; i++) {
                reserved[i] -= order.quantities[i];
            }
            order.status = OrderStatus.SHIPPED;
            return true;
        }
        if (order.quantities[product] == 0) {
            return shipWithLocks(order, product + 1);
        }

        synchronized (productLocks[product]) {
            return shipWithLocks(order, product + 1);
        }
    }

    private boolean cancelWithLocks(OrderState order, int product) {
        if (product == available.length) {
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
        if (order.quantities[product] == 0) {
            return cancelWithLocks(order, product + 1);
        }

        synchronized (productLocks[product]) {
            return cancelWithLocks(order, product + 1);
        }
    }

    private Snapshot snapshotWithLocks(int product) {
        if (product == available.length) {
            synchronized (registryLock) {
                int count = 0;
                for (OrderState order = firstOrder; order != null; order = order.next) {
                    count++;
                }

                OrderRecord[] records = new OrderRecord[count];
                int index = 0;
                for (OrderState order = firstOrder; order != null; order = order.next) {
                    records[index++] =
                            new OrderRecord(order.orderId, order.quantities, order.status);
                }
                return new Snapshot(available, reserved, records);
            }
        }

        synchronized (productLocks[product]) {
            return snapshotWithLocks(product + 1);
        }
    }

    private OrderState findOrderLocked(long orderId) {
        for (OrderState order = firstOrder; order != null; order = order.next) {
            if (order.orderId == orderId) {
                return order;
            }
        }
        return null;
    }

    private void appendOrderLocked(OrderState order) {
        if (lastOrder == null) {
            firstOrder = order;
        } else {
            lastOrder.next = order;
        }
        lastOrder = order;
    }
}

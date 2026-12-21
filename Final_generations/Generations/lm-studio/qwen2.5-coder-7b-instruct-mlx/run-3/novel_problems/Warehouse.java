@Warehouse.ThreadSafe
public class Warehouse {
    @interface ThreadSafe {}

    private final long[] available;
    private final long[] reserved;
    private final OrderRecord[] orders;

    public Warehouse(long[] stock) {
        if (stock == null || stock.length == 0) {
            throw new IllegalArgumentException("Initial stock cannot be null or empty");
        }
        available = stock.clone();
        reserved = new long[stock.length];
        orders = new OrderRecord[1024]; // Assuming a maximum of 1024 orders
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        if (orderId <= 0 || quantities == null || quantities.length != available.length) {
            throw new IllegalArgumentException("Invalid order ID or quantity bundle");
        }
        synchronized (this) {
            if (orders[orderId] != null) {
                throw new IllegalArgumentException("Duplicate order ID");
            }
            for (int i = 0; i < available.length; i++) {
                if (quantities[i] > available[i]) {
                    return false;
                }
            }
            for (int i = 0; i < available.length; i++) {
                reserved[i] += quantities[i];
            }
            orders[orderId] = new OrderRecord(orderId, quantities.clone(), OrderStatus.RESERVED);
            return true;
        }
    }

    public boolean shipOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Invalid order ID");
        }
        synchronized (this) {
            if (orders[orderId] == null || orders[orderId].status != OrderStatus.RESERVED) {
                return false;
            }
            for (int i = 0; i < available.length; i++) {
                available[i] += orders[orderId].quantities[i];
            }
            orders[orderId].status = OrderStatus.SHIPPED;
            return true;
        }
    }

    public boolean cancelOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Invalid order ID");
        }
        synchronized (this) {
            if (orders[orderId] == null || orders[orderId].status != OrderStatus.RESERVED) {
                return false;
            }
            for (int i = 0; i < available.length; i++) {
                available[i] += orders[orderId].quantities[i];
            }
            orders[orderId].status = OrderStatus.CANCELLED;
            return true;
        }
    }

    public void restock(int product, long quantity) {
        if (product < 0 || quantity <= 0) {
            throw new IllegalArgumentException("Invalid product or quantity");
        }
        synchronized (this) {
            if (((available[product] + reserved[product]) >>> 32 != (available[product] + reserved[product] + quantity) >>> 32)) {
                throw new IllegalStateException("Restock would cause long overflow");
            }
            available[product] += quantity;
        }
    }

    public OrderRecord[] snapshot() {
        synchronized (this) {
            OrderRecord[] snapshot = new OrderRecord[orders.length];
            for (int i = 0; i < orders.length; i++) {
                snapshot[i] = orders[i] != null ? orders[i].copy() : null;
            }
            return snapshot;
        }
    }

    private static class OrderRecord {
        long orderId;
        long[] quantities;
        OrderStatus status;

        OrderRecord(long orderId, long[] quantities, OrderStatus status) {
            this.orderId = orderId;
            this.quantities = quantities;
            this.status = status;
        }

        OrderRecord copy() {
            return new OrderRecord(orderId, quantities.clone(), status);
        }
    }

    private enum OrderStatus {
        RESERVED, SHIPPED, CANCELLED
    }
}

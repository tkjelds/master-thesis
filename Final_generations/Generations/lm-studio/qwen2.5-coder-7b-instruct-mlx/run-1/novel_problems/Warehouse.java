@Warehouse.ThreadSafe
public class Warehouse {
    @interface ThreadSafe {}

    private final long[] availableStock;
    private final long[] reservedStock;
    private final OrderRecord[] orders;

    public Warehouse(long[] initialStock) {
        if (initialStock == null || initialStock.length == 0) {
            throw new IllegalArgumentException("Initial stock must be non-empty");
        }
        this.availableStock = initialStock.clone();
        this.reservedStock = new long[initialStock.length];
        this.orders = new OrderRecord[1024]; // Assuming 1024 orders at most
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        if (orderId <= 0 || containsOrderId(orderId)) {
            throw new IllegalArgumentException("Invalid or duplicate order ID");
        }
        synchronized (this) {
            long[] reservation = new long[quantities.length];
            for (int i = 0; i < quantities.length; i++) {
                if (quantities[i] > availableStock[i]) {
                    return false;
                }
                reservation[i] = quantities[i];
                availableStock[i] -= quantities[i];
            }
            orders[(int) orderId - 1] = new OrderRecord(orderId, reservation, OrderStatus.RESERVED);
            return true;
        }
    }

    public boolean shipOrder(long orderId) {
        if (!containsOrderId(orderId)) {
            return false;
        }
        synchronized (this) {
            OrderRecord order = orders[(int) orderId - 1];
            if (order.status != OrderStatus.RESERVED) {
                return false;
            }
            for (int i = 0; i < order.quantities.length; i++) {
                availableStock[i] += order.quantities[i];
            }
            orders[(int) orderId - 1].status = OrderStatus.SHIPPED;
            return true;
        }
    }

    public boolean cancelOrder(long orderId) {
        if (!containsOrderId(orderId)) {
            return false;
        }
        synchronized (this) {
            OrderRecord order = orders[(int) orderId - 1];
            if (order.status != OrderStatus.RESERVED) {
                return false;
            }
            for (int i = 0; i < order.quantities.length; i++) {
                availableStock[i] += order.quantities[i];
            }
            orders[(int) orderId - 1].status = OrderStatus.CANCELLED;
            return true;
        }
    }

    public void restock(int product, long quantity) {
        if (product < 0 || quantity <= 0) {
            throw new IllegalArgumentException("Invalid product or nonpositive quantity");
        }
        synchronized (this) {
            if (Long.MAX_VALUE - availableStock[product] < quantity) {
                throw new IllegalArgumentException("Restock would cause long overflow");
            }
            availableStock[product] += quantity;
        }
    }

    public OrderRecord[] snapshot() {
        synchronized (this) {
            return orders.clone();
        }
    }

    private boolean containsOrderId(long orderId) {
        return orderId > 0 && (orderId - 1) < orders.length && orders[(int) orderId - 1] != null;
    }

    private static class OrderRecord {
        final long orderId;
        final long[] quantities;
        OrderStatus status;

        OrderRecord(long orderId, long[] quantities, OrderStatus status) {
            this.orderId = orderId;
            this.quantities = quantities.clone();
            this.status = status;
        }
    }

    private enum OrderStatus {
        RESERVED, SHIPPED, CANCELLED
    }
}

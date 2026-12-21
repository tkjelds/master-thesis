@Warehouse.ThreadSafe
public class Warehouse {
    @interface ThreadSafe {}

    private final long[] available;
    private final long[] reserved;
    private final OrderRecord[] orders;
    private long nextOrderId;

    public Warehouse(long[] stock) {
        if (stock == null || stock.length == 0) {
            throw new IllegalArgumentException("Stock cannot be empty");
        }
        available = stock.clone();
        reserved = new long[stock.length];
        orders = new OrderRecord[Long.MAX_VALUE];
        nextOrderId = 1;
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        if (orderId <= 0 || orderId >= nextOrderId) {
            throw new IllegalArgumentException("Invalid order ID");
        }
        if (orders[orderId - 1] != null) {
            throw new IllegalArgumentException("Duplicate order ID");
        }

        synchronized (this) {
            for (int i = 0; i < quantities.length; i++) {
                if (quantities[i] < 0) {
                    return false;
                }
                if (available[i] < quantities[i]) {
                    return false;
                }
            }

            for (int i = 0; i < quantities.length; i++) {
                available[i] -= quantities[i];
            }

            orders[orderId - 1] = new OrderRecord(orderId, quantities.clone(), Status.RESERVED);
            return true;
        }
    }

    public boolean shipOrder(long orderId) {
        if (orderId <= 0 || orderId >= nextOrderId) {
            return false;
        }
        OrderRecord order = orders[orderId - 1];
        if (order == null || !order.status.equals(Status.RESERVED)) {
            return false;
        }

        synchronized (this) {
            if (!order.status.equals(Status.RESERVED)) {
                return false;
            }

            for (int i = 0; i < order.quantities.length; i++) {
                reserved[i] += order.quantities[i];
            }

            orders[orderId - 1].status = Status.SHIPPED;
        }

        return true;
    }

    public boolean cancelOrder(long orderId) {
        if (orderId <= 0 || orderId >= nextOrderId) {
            return false;
        }
        OrderRecord order = orders[orderId - 1];
        if (order == null || !order.status.equals(Status.RESERVED)) {
            return false;
        }

        synchronized (this) {
            if (!order.status.equals(Status.RESERVED)) {
                return false;
            }

            for (int i = 0; i < order.quantities.length; i++) {
                available[i] += order.quantities[i];
            }

            orders[orderId - 1].status = Status.CANCELLED;
        }

        return true;
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= available.length || quantity <= 0) {
            throw new IllegalArgumentException("Invalid restock parameters");
        }

        synchronized (this) {
            if (available[product] + reserved[product] + quantity < available[product]) {
                throw new IllegalArgumentException("Restock would cause overflow");
            }

            available[product] += quantity;
        }
    }

    public OrderRecord[] snapshot() {
        synchronized (this) {
            OrderRecord[] copy = new OrderRecord[nextOrderId - 1];
            for (int i = 0; i < nextOrderId - 1; i++) {
                if (orders[i] != null) {
                    copy[i] = new OrderRecord(orders[i].orderId, orders[i].quantities.clone(), orders[i].status);
                }
            }
            return copy;
        }
    }

    private static class OrderRecord {
        final long orderId;
        final long[] quantities;
        Status status;

        OrderRecord(long orderId, long[] quantities, Status status) {
            this.orderId = orderId;
            this.quantities = quantities;
            this.status = status;
        }
    }

    private enum Status {
        RESERVED, SHIPPED, CANCELLED
    }
}

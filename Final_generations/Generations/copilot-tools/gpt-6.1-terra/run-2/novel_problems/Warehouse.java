@Warehouse.ThreadSafe
public class Warehouse {
    @interface ThreadSafe {}

    private static final int ORDER_STRIPES = 64;
    private static final int MAX_INVENTORY_STRIPES = 64;

    public enum Status {
        RESERVED, REJECTED, SHIPPED, CANCELLED
    }

    public static final class OrderRecord {
        private final long orderId;
        private final long[] quantities;
        private final Status status;

        private OrderRecord(long orderId, long[] quantities, Status status) {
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

        public Status getStatus() {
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

        // Records are ordered by increasing order ID.
        public OrderRecord[] getOrders() {
            return orders.clone();
        }
    }

    private static final class Order {
        final long id;
        final long[] quantities;
        Status status;
        Order next;

        Order(long id, long[] quantities) {
            this.id = id;
            this.quantities = quantities;
        }
    }

    private static final class OrderStripe {
        Order[] buckets = new Order[16];
        int size;
    }

    private final long[] available;
    private final long[] reserved;
    private final Object[] inventoryLocks;
    private final OrderStripe[] orderStripes;

    public Warehouse(long[] stock) {
        if (stock == null || stock.length == 0) {
            throw new IllegalArgumentException("Stock must be nonempty");
        }

        long[] copy = stock.clone();
        for (long quantity : copy) {
            if (quantity < 0) {
                throw new IllegalArgumentException("Negative stock");
            }
        }

        available = copy;
        reserved = new long[copy.length];
        int lockCount = copy.length < MAX_INVENTORY_STRIPES
                ? copy.length : MAX_INVENTORY_STRIPES;
        inventoryLocks = new Object[lockCount];
        for (int i = 0; i < lockCount; i++) {
            inventoryLocks[i] = new Object();
        }

        orderStripes = new OrderStripe[ORDER_STRIPES];
        for (int i = 0; i < ORDER_STRIPES; i++) {
            orderStripes[i] = new OrderStripe();
        }
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        checkOrderId(orderId);
        if (quantities == null || quantities.length != available.length) {
            throw new IllegalArgumentException("Invalid bundle length");
        }

        long[] copy = quantities.clone();
        boolean positive = false;
        for (long quantity : copy) {
            if (quantity < 0) {
                throw new IllegalArgumentException("Negative quantity");
            }
            if (quantity > 0) {
                positive = true;
            }
        }
        if (!positive) {
            throw new IllegalArgumentException("Empty bundle");
        }

        boolean[] needed = inventoryStripes(copy);
        Order order = new Order(orderId, copy);
        int hash = hash(orderId);
        OrderStripe stripe = orderStripes[hash & (ORDER_STRIPES - 1)];

        synchronized (stripe) {
            if (find(stripe, orderId, hash) != null) {
                throw new IllegalArgumentException("Duplicate order ID");
            }
            ensureCapacity(stripe);
            return withInventoryLocks(0, needed, stripe, order, 0);
        }
    }

    public boolean shipOrder(long orderId) {
        return finishOrder(orderId, true);
    }

    public boolean cancelOrder(long orderId) {
        return finishOrder(orderId, false);
    }

    private boolean finishOrder(long orderId, boolean ship) {
        checkOrderId(orderId);
        int hash = hash(orderId);
        OrderStripe stripe = orderStripes[hash & (ORDER_STRIPES - 1)];

        synchronized (stripe) {
            Order order = find(stripe, orderId, hash);
            if (order == null || order.status != Status.RESERVED) {
                return false;
            }
            boolean[] needed = inventoryStripes(order.quantities);
            return withInventoryLocks(0, needed, stripe, order, ship ? 1 : 2);
        }
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= available.length || quantity <= 0) {
            throw new IllegalArgumentException("Invalid restock");
        }

        synchronized (inventoryLocks[product % inventoryLocks.length]) {
            if (quantity > 0x7fffffffffffffffL - available[product] - reserved[product]) {
                throw new IllegalArgumentException("Stock overflow");
            }
            available[product] += quantity;
        }
    }

    public Snapshot snapshot() {
        Snapshot result = lockOrderStripesForSnapshot(0);
        sortOrders(result.orders);
        return result;
    }

    private boolean[] inventoryStripes(long[] quantities) {
        boolean[] needed = new boolean[inventoryLocks.length];
        for (int i = 0; i < quantities.length; i++) {
            if (quantities[i] > 0) {
                needed[i % inventoryLocks.length] = true;
            }
        }
        return needed;
    }

    // The caller holds the order stripe; inventory locks are acquired in index order.
    private boolean withInventoryLocks(
            int index, boolean[] needed, OrderStripe stripe, Order order, int action) {
        while (index < needed.length && !needed[index]) {
            index++;
        }
        if (index < needed.length) {
            synchronized (inventoryLocks[index]) {
                return withInventoryLocks(index + 1, needed, stripe, order, action);
            }
        }

        if (action == 0) {
            boolean possible = true;
            for (int i = 0; i < available.length; i++) {
                if (order.quantities[i] > available[i]) {
                    possible = false;
                    break;
                }
            }
            if (possible) {
                for (int i = 0; i < available.length; i++) {
                    long quantity = order.quantities[i];
                    if (quantity != 0) {
                        available[i] -= quantity;
                        reserved[i] += quantity;
                    }
                }
                order.status = Status.RESERVED;
            } else {
                order.status = Status.REJECTED;
            }
            insert(stripe, order);
            return possible;
        }

        for (int i = 0; i < available.length; i++) {
            long quantity = order.quantities[i];
            if (quantity != 0) {
                reserved[i] -= quantity;
                if (action == 2) {
                    available[i] += quantity;
                }
            }
        }
        order.status = action == 1 ? Status.SHIPPED : Status.CANCELLED;
        return true;
    }

    private Snapshot lockOrderStripesForSnapshot(int index) {
        if (index == orderStripes.length) {
            return lockInventoryForSnapshot(0);
        }
        synchronized (orderStripes[index]) {
            return lockOrderStripesForSnapshot(index + 1);
        }
    }

    private Snapshot lockInventoryForSnapshot(int index) {
        if (index < inventoryLocks.length) {
            synchronized (inventoryLocks[index]) {
                return lockInventoryForSnapshot(index + 1);
            }
        }

        long count = 0;
        for (OrderStripe stripe : orderStripes) {
            count += stripe.size;
        }
        if (count > 0x7fffffffL) {
            throw new IllegalStateException("Too many orders for a snapshot");
        }

        OrderRecord[] records = new OrderRecord[(int) count];
        int position = 0;
        for (OrderStripe stripe : orderStripes) {
            for (Order bucket : stripe.buckets) {
                for (Order order = bucket; order != null; order = order.next) {
                    records[position++] =
                            new OrderRecord(order.id, order.quantities, order.status);
                }
            }
        }
        return new Snapshot(available.clone(), reserved.clone(), records);
    }

    private static void checkOrderId(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }
    }

    private static int hash(long id) {
        int value = (int) (id ^ (id >>> 32));
        value ^= value >>> 16;
        value *= 0x85ebca6b;
        value ^= value >>> 13;
        value *= 0xc2b2ae35;
        return value ^ (value >>> 16);
    }

    private static int bucketIndex(int hash, int length) {
        return (hash >>> 6) & (length - 1);
    }

    private static Order find(OrderStripe stripe, long id, int hash) {
        int index = bucketIndex(hash, stripe.buckets.length);
        for (Order order = stripe.buckets[index]; order != null; order = order.next) {
            if (order.id == id) {
                return order;
            }
        }
        return null;
    }

    private static void ensureCapacity(OrderStripe stripe) {
        int length = stripe.buckets.length;
        if (length >= (1 << 30) || stripe.size < length - length / 4) {
            return;
        }

        Order[] expanded = new Order[length * 2];
        for (Order bucket : stripe.buckets) {
            Order order = bucket;
            while (order != null) {
                Order next = order.next;
                int index = bucketIndex(hash(order.id), expanded.length);
                order.next = expanded[index];
                expanded[index] = order;
                order = next;
            }
        }
        stripe.buckets = expanded;
    }

    private static void insert(OrderStripe stripe, Order order) {
        int index = bucketIndex(hash(order.id), stripe.buckets.length);
        order.next = stripe.buckets[index];
        stripe.buckets[index] = order;
        stripe.size++;
    }

    private static void sortOrders(OrderRecord[] records) {
        for (int i = records.length / 2 - 1; i >= 0; i--) {
            siftDown(records, i, records.length - 1);
        }
        for (int end = records.length - 1; end > 0; end--) {
            OrderRecord temporary = records[0];
            records[0] = records[end];
            records[end] = temporary;
            siftDown(records, 0, end - 1);
        }
    }

    private static void siftDown(OrderRecord[] records, int root, int end) {
        while (end > 0 && root <= (end - 1) / 2) {
            int child = root * 2 + 1;
            if (child < end && records[child].orderId < records[child + 1].orderId) {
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

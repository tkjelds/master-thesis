@Warehouse.ThreadSafe
public final class Warehouse {
    @interface ThreadSafe {}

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

        public OrderRecord[] getOrders() {
            return orders.clone();
        }
    }

    /*
     * A gate permits locks to be acquired iteratively rather than through
     * recursively nested synchronized blocks. Waiting is uninterruptible,
     * but the interrupt status is restored after acquisition.
     */
    private static final class Gate {
        private boolean held;

        void acquire() {
            boolean interrupted = false;
            synchronized (this) {
                while (held) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                held = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void release() {
            synchronized (this) {
                held = false;
                notifyAll();
            }
        }
    }

    private static final class Order {
        final long id;
        final long[] quantities;
        Status status;
        Order shardNext;
        Order registrationNext;

        Order(long id, long[] quantities) {
            this.id = id;
            this.quantities = quantities;
        }
    }

    private static final class Shard {
        final Gate gate = new Gate();
        Order head;
    }

    private static final int SHARD_COUNT = 64;
    private static final long MAX_LONG = 0x7fffffffffffffffL;

    private final long[] available;
    private final long[] reserved;
    private final Gate[] productGates;
    private final Shard[] shards;

    /* Protects only the constant-time append to the registration-order list. */
    private final Object registrationLock = new Object();
    private Order firstOrder;
    private Order lastOrder;

    public Warehouse(long[] stock) {
        if (stock == null || stock.length == 0) {
            throw new IllegalArgumentException("Stock must be nonempty");
        }

        long[] copy = stock.clone();
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] < 0) {
                throw new IllegalArgumentException("Negative stock");
            }
        }

        available = copy;
        reserved = new long[copy.length];
        productGates = new Gate[copy.length];
        for (int i = 0; i < productGates.length; i++) {
            productGates[i] = new Gate();
        }

        shards = new Shard[SHARD_COUNT];
        for (int i = 0; i < shards.length; i++) {
            shards[i] = new Shard();
        }
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        checkOrderId(orderId);
        if (quantities == null || quantities.length != available.length) {
            throw new IllegalArgumentException("Invalid bundle length");
        }

        long[] bundle = quantities.clone();
        boolean positive = false;
        for (int i = 0; i < bundle.length; i++) {
            if (bundle[i] < 0) {
                throw new IllegalArgumentException("Negative quantity");
            }
            if (bundle[i] > 0) {
                positive = true;
            }
        }
        if (!positive) {
            throw new IllegalArgumentException("Empty bundle");
        }

        Order order = new Order(orderId, bundle);
        Shard shard = shardFor(orderId);
        shard.gate.acquire();
        try {
            if (findOrder(shard, orderId) != null) {
                throw new IllegalArgumentException("Duplicate order ID");
            }

            int acquiredThrough = 0;
            try {
                for (int i = 0; i < bundle.length; i++) {
                    if (bundle[i] != 0) {
                        productGates[i].acquire();
                    }
                    acquiredThrough = i + 1;
                }

                boolean possible = true;
                for (int i = 0; i < bundle.length; i++) {
                    if (bundle[i] > available[i]) {
                        possible = false;
                        break;
                    }
                }

                if (possible) {
                    for (int i = 0; i < bundle.length; i++) {
                        available[i] -= bundle[i];
                        reserved[i] += bundle[i];
                    }
                    order.status = Status.RESERVED;
                } else {
                    order.status = Status.REJECTED;
                }

                /*
                 * The shard and all relevant products remain locked until
                 * registration is complete. Appends define record order.
                 */
                synchronized (registrationLock) {
                    order.shardNext = shard.head;
                    shard.head = order;
                    if (lastOrder == null) {
                        firstOrder = order;
                    } else {
                        lastOrder.registrationNext = order;
                    }
                    lastOrder = order;
                }
                return possible;
            } finally {
                for (int i = acquiredThrough - 1; i >= 0; i--) {
                    if (bundle[i] != 0) {
                        productGates[i].release();
                    }
                }
            }
        } finally {
            shard.gate.release();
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
        Shard shard = shardFor(orderId);
        shard.gate.acquire();
        try {
            Order order = findOrder(shard, orderId);
            if (order == null || order.status != Status.RESERVED) {
                return false;
            }

            long[] bundle = order.quantities;
            int acquiredThrough = 0;
            try {
                for (int i = 0; i < bundle.length; i++) {
                    if (bundle[i] != 0) {
                        productGates[i].acquire();
                    }
                    acquiredThrough = i + 1;
                }

                for (int i = 0; i < bundle.length; i++) {
                    reserved[i] -= bundle[i];
                    if (!ship) {
                        available[i] += bundle[i];
                    }
                }
                order.status = ship ? Status.SHIPPED : Status.CANCELLED;
                return true;
            } finally {
                for (int i = acquiredThrough - 1; i >= 0; i--) {
                    if (bundle[i] != 0) {
                        productGates[i].release();
                    }
                }
            }
        } finally {
            shard.gate.release();
        }
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= available.length || quantity <= 0) {
            throw new IllegalArgumentException("Invalid restock");
        }

        Gate gate = productGates[product];
        gate.acquire();
        try {
            if (quantity > MAX_LONG - available[product] - reserved[product]) {
                throw new IllegalArgumentException("Stock overflow");
            }
            available[product] += quantity;
        } finally {
            gate.release();
        }
    }

    public Snapshot snapshot() {
        int acquiredShards = 0;
        int acquiredProducts = 0;
        try {
            for (int i = 0; i < shards.length; i++) {
                shards[i].gate.acquire();
                acquiredShards++;
            }
            for (int i = 0; i < productGates.length; i++) {
                productGates[i].acquire();
                acquiredProducts++;
            }

            long[] availableCopy = available.clone();
            long[] reservedCopy = reserved.clone();

            int count = 0;
            for (Order order = firstOrder; order != null;
                 order = order.registrationNext) {
                if (count == 2147483647) {
                    throw new IllegalStateException("Too many orders for a snapshot");
                }
                count++;
            }

            OrderRecord[] records = new OrderRecord[count];
            int index = 0;
            for (Order order = firstOrder; order != null;
                 order = order.registrationNext) {
                records[index++] =
                    new OrderRecord(order.id, order.quantities, order.status);
            }
            return new Snapshot(availableCopy, reservedCopy, records);
        } finally {
            for (int i = acquiredProducts - 1; i >= 0; i--) {
                productGates[i].release();
            }
            for (int i = acquiredShards - 1; i >= 0; i--) {
                shards[i].gate.release();
            }
        }
    }

    private static void checkOrderId(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }
    }

    private Shard shardFor(long orderId) {
        long mixed = orderId ^ (orderId >>> 32);
        mixed ^= mixed >>> 16;
        return shards[(int) mixed & (SHARD_COUNT - 1)];
    }

    private static Order findOrder(Shard shard, long orderId) {
        for (Order order = shard.head; order != null; order = order.shardNext) {
            if (order.id == orderId) {
                return order;
            }
        }
        return null;
    }
}

@Warehouse.ThreadSafe
public class Warehouse {
    @interface ThreadSafe {}

    public enum Status {
        RESERVED, REJECTED, SHIPPED, CANCELLED
    }

    public static final class OrderRecord {
        public final long orderId;
        public final long[] quantities;
        public final Status status;

        private OrderRecord(long orderId, long[] quantities, Status status) {
            this.orderId = orderId;
            this.quantities = quantities;
            this.status = status;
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

    private static final class Lock {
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
        Order next;

        Order(long id, long[] quantities) {
            this.id = id;
            this.quantities = quantities;
        }
    }

    private static final int BUCKET_COUNT = 64;
    private static final long MAX_LONG = 0x7fffffffffffffffL;

    private final long[] available;
    private final long[] reserved;
    private final Lock[] productLocks;
    private final Lock[] bucketLocks;
    private final Order[] buckets;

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
        productLocks = new Lock[copy.length];
        for (int i = 0; i < productLocks.length; i++) {
            productLocks[i] = new Lock();
        }

        bucketLocks = new Lock[BUCKET_COUNT];
        buckets = new Order[BUCKET_COUNT];
        for (int i = 0; i < BUCKET_COUNT; i++) {
            bucketLocks[i] = new Lock();
        }
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        checkOrderId(orderId);
        if (quantities == null || quantities.length != available.length) {
            throw new IllegalArgumentException("Invalid bundle length");
        }

        long[] copy = quantities.clone();
        boolean positive = false;
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] < 0) {
                throw new IllegalArgumentException("Negative quantity");
            }
            if (copy[i] > 0) {
                positive = true;
            }
        }
        if (!positive) {
            throw new IllegalArgumentException("Empty bundle");
        }

        Order order = new Order(orderId, copy);
        int bucket = bucketFor(orderId);
        bucketLocks[bucket].acquire();
        try {
            Order previous = null;
            Order current = buckets[bucket];
            while (current != null && current.id < orderId) {
                previous = current;
                current = current.next;
            }
            if (current != null && current.id == orderId) {
                throw new IllegalArgumentException("Duplicate order ID");
            }

            int acquired = 0;
            try {
                for (int i = 0; i < copy.length; i++) {
                    if (copy[i] != 0) {
                        productLocks[i].acquire();
                    }
                    acquired = i + 1;
                }

                boolean sufficient = true;
                for (int i = 0; i < copy.length; i++) {
                    if (copy[i] > available[i]) {
                        sufficient = false;
                        break;
                    }
                }

                if (sufficient) {
                    for (int i = 0; i < copy.length; i++) {
                        if (copy[i] != 0) {
                            available[i] -= copy[i];
                            reserved[i] += copy[i];
                        }
                    }
                    order.status = Status.RESERVED;
                } else {
                    order.status = Status.REJECTED;
                }

                order.next = current;
                if (previous == null) {
                    buckets[bucket] = order;
                } else {
                    previous.next = order;
                }
                return sufficient;
            } finally {
                for (int i = acquired - 1; i >= 0; i--) {
                    if (copy[i] != 0) {
                        productLocks[i].release();
                    }
                }
            }
        } finally {
            bucketLocks[bucket].release();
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
        int bucket = bucketFor(orderId);
        bucketLocks[bucket].acquire();
        try {
            Order order = buckets[bucket];
            while (order != null && order.id < orderId) {
                order = order.next;
            }
            if (order == null || order.id != orderId
                    || order.status != Status.RESERVED) {
                return false;
            }

            int acquired = 0;
            try {
                for (int i = 0; i < order.quantities.length; i++) {
                    if (order.quantities[i] != 0) {
                        productLocks[i].acquire();
                    }
                    acquired = i + 1;
                }

                for (int i = 0; i < order.quantities.length; i++) {
                    long quantity = order.quantities[i];
                    if (quantity != 0) {
                        reserved[i] -= quantity;
                        if (!ship) {
                            available[i] += quantity;
                        }
                    }
                }
                order.status = ship ? Status.SHIPPED : Status.CANCELLED;
                return true;
            } finally {
                for (int i = acquired - 1; i >= 0; i--) {
                    if (order.quantities[i] != 0) {
                        productLocks[i].release();
                    }
                }
            }
        } finally {
            bucketLocks[bucket].release();
        }
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= available.length || quantity <= 0) {
            throw new IllegalArgumentException("Invalid restock");
        }

        productLocks[product].acquire();
        try {
            if (quantity > MAX_LONG - available[product] - reserved[product]) {
                throw new IllegalArgumentException("Stock overflow");
            }
            available[product] += quantity;
        } finally {
            productLocks[product].release();
        }
    }

    public Snapshot snapshot() {
        int acquiredBuckets = 0;
        int acquiredProducts = 0;
        try {
            for (int i = 0; i < bucketLocks.length; i++) {
                bucketLocks[i].acquire();
                acquiredBuckets++;
            }
            for (int i = 0; i < productLocks.length; i++) {
                productLocks[i].acquire();
                acquiredProducts++;
            }

            int count = 0;
            Order[] cursors = new Order[BUCKET_COUNT];
            for (int i = 0; i < buckets.length; i++) {
                cursors[i] = buckets[i];
                for (Order order = buckets[i]; order != null; order = order.next) {
                    count++;
                }
            }

            OrderRecord[] records = new OrderRecord[count];
            for (int i = 0; i < count; i++) {
                int smallest = -1;
                for (int b = 0; b < cursors.length; b++) {
                    if (cursors[b] != null
                            && (smallest == -1 || cursors[b].id < cursors[smallest].id)) {
                        smallest = b;
                    }
                }
                Order order = cursors[smallest];
                records[i] = new OrderRecord(
                        order.id, order.quantities.clone(), order.status);
                cursors[smallest] = order.next;
            }
            return new Snapshot(available.clone(), reserved.clone(), records);
        } finally {
            for (int i = acquiredProducts - 1; i >= 0; i--) {
                productLocks[i].release();
            }
            for (int i = acquiredBuckets - 1; i >= 0; i--) {
                bucketLocks[i].release();
            }
        }
    }

    private static void checkOrderId(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }
    }

    private static int bucketFor(long orderId) {
        long mixed = orderId ^ (orderId >>> 32);
        return (int) (mixed & (BUCKET_COUNT - 1));
    }
}

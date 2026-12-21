@Warehouse.ThreadSafe
public final class Warehouse {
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
        // Records are ordered by increasing order ID.
        public final OrderRecord[] orders;

        private Snapshot(long[] available, long[] reserved, OrderRecord[] orders) {
            this.available = available;
            this.reserved = reserved;
            this.orders = orders;
        }
    }

    private static final int STRIPE_COUNT = 256;
    private static final long MAX_LONG = 9223372036854775807L;

    private final long[] available;
    private final long[] reserved;
    private final ProductLock[] productLocks;

    private final Object[] stripeLocks;
    private final OrderNode[] stripes;

    /*
     * Ordinary operations share the gate and can run concurrently.
     * A snapshot takes exclusive ownership to copy a coherent state.
     */
    private final Object gate = new Object();
    private long activeOperations;
    private long waitingSnapshots;
    private boolean snapshotActive;

    private static final class OrderNode {
        final long id;
        final long[] quantities;
        Status status;
        OrderNode next;

        OrderNode(long id, long[] quantities) {
            this.id = id;
            this.quantities = quantities;
        }
    }

    private static final class ProductLock {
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

    public Warehouse(long[] stock) {
        if (stock == null || stock.length == 0) {
            throw new IllegalArgumentException("Stock must be nonempty");
        }

        long[] copy = new long[stock.length];
        for (int i = 0; i < stock.length; i++) {
            long quantity = stock[i];
            if (quantity < 0) {
                throw new IllegalArgumentException("Negative stock");
            }
            copy[i] = quantity;
        }

        available = copy;
        reserved = new long[copy.length];
        productLocks = new ProductLock[copy.length];
        for (int i = 0; i < productLocks.length; i++) {
            productLocks[i] = new ProductLock();
        }

        stripeLocks = new Object[STRIPE_COUNT];
        stripes = new OrderNode[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripeLocks[i] = new Object();
        }
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        checkOrderId(orderId);
        if (quantities == null || quantities.length != available.length) {
            throw new IllegalArgumentException("Invalid bundle length");
        }

        long[] bundle = new long[quantities.length];
        boolean positive = false;
        for (int i = 0; i < quantities.length; i++) {
            long quantity = quantities[i];
            if (quantity < 0) {
                throw new IllegalArgumentException("Negative quantity");
            }
            bundle[i] = quantity;
            if (quantity > 0) {
                positive = true;
            }
        }
        if (!positive) {
            throw new IllegalArgumentException("Empty bundle");
        }

        int stripe = stripeFor(orderId);
        enterOperation();
        try {
            synchronized (stripeLocks[stripe]) {
                if (findOrder(stripe, orderId) != null) {
                    throw new IllegalArgumentException("Duplicate order ID");
                }

                OrderNode order = new OrderNode(orderId, bundle);
                int acquiredThrough = -1;
                try {
                    for (int i = 0; i < bundle.length; i++) {
                        if (bundle[i] != 0) {
                            productLocks[i].acquire();
                        }
                        acquiredThrough = i;
                    }

                    boolean enough = true;
                    for (int i = 0; i < bundle.length; i++) {
                        if (bundle[i] > available[i]) {
                            enough = false;
                            break;
                        }
                    }

                    if (enough) {
                        for (int i = 0; i < bundle.length; i++) {
                            available[i] -= bundle[i];
                            reserved[i] += bundle[i];
                        }
                        order.status = Status.RESERVED;
                    } else {
                        order.status = Status.REJECTED;
                    }

                    order.next = stripes[stripe];
                    stripes[stripe] = order;
                    return enough;
                } finally {
                    releaseProducts(bundle, acquiredThrough);
                }
            }
        } finally {
            leaveOperation();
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
        int stripe = stripeFor(orderId);

        enterOperation();
        try {
            synchronized (stripeLocks[stripe]) {
                OrderNode order = findOrder(stripe, orderId);
                if (order == null || order.status != Status.RESERVED) {
                    return false;
                }

                long[] bundle = order.quantities;
                int acquiredThrough = -1;
                try {
                    for (int i = 0; i < bundle.length; i++) {
                        if (bundle[i] != 0) {
                            productLocks[i].acquire();
                        }
                        acquiredThrough = i;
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
                    releaseProducts(bundle, acquiredThrough);
                }
            }
        } finally {
            leaveOperation();
        }
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= available.length || quantity <= 0) {
            throw new IllegalArgumentException("Invalid restock");
        }

        enterOperation();
        try {
            productLocks[product].acquire();
            try {
                if (quantity > MAX_LONG - reserved[product] - available[product]) {
                    throw new IllegalArgumentException("Stock overflow");
                }
                available[product] += quantity;
            } finally {
                productLocks[product].release();
            }
        } finally {
            leaveOperation();
        }
    }

    public Snapshot snapshot() {
        long[] availableCopy;
        long[] reservedCopy;
        OrderRecord[] records;

        enterSnapshot();
        try {
            availableCopy = new long[available.length];
            reservedCopy = new long[reserved.length];
            for (int i = 0; i < available.length; i++) {
                availableCopy[i] = available[i];
                reservedCopy[i] = reserved[i];
            }

            int count = 0;
            for (int i = 0; i < STRIPE_COUNT; i++) {
                for (OrderNode node = stripes[i]; node != null; node = node.next) {
                    count++;
                }
            }

            records = new OrderRecord[count];
            int index = 0;
            for (int i = 0; i < STRIPE_COUNT; i++) {
                for (OrderNode node = stripes[i]; node != null; node = node.next) {
                    long[] bundleCopy = new long[node.quantities.length];
                    for (int j = 0; j < bundleCopy.length; j++) {
                        bundleCopy[j] = node.quantities[j];
                    }
                    records[index++] = new OrderRecord(
                            node.id, bundleCopy, node.status);
                }
            }
        } finally {
            leaveSnapshot();
        }

        if (records.length > 1) {
            OrderRecord[] scratch = new OrderRecord[records.length];
            sortRecords(records, scratch, 0, records.length);
        }
        return new Snapshot(availableCopy, reservedCopy, records);
    }

    private static void sortRecords(
            OrderRecord[] records, OrderRecord[] scratch, int from, int to) {
        if (to - from <= 1) {
            return;
        }
        int middle = from + (to - from) / 2;
        sortRecords(records, scratch, from, middle);
        sortRecords(records, scratch, middle, to);

        int left = from;
        int right = middle;
        int out = from;
        while (left < middle && right < to) {
            if (records[left].orderId <= records[right].orderId) {
                scratch[out++] = records[left++];
            } else {
                scratch[out++] = records[right++];
            }
        }
        while (left < middle) {
            scratch[out++] = records[left++];
        }
        while (right < to) {
            scratch[out++] = records[right++];
        }
        for (int i = from; i < to; i++) {
            records[i] = scratch[i];
        }
    }

    private void releaseProducts(long[] bundle, int acquiredThrough) {
        for (int i = acquiredThrough; i >= 0; i--) {
            if (bundle[i] != 0) {
                productLocks[i].release();
            }
        }
    }

    private OrderNode findOrder(int stripe, long orderId) {
        for (OrderNode node = stripes[stripe]; node != null; node = node.next) {
            if (node.id == orderId) {
                return node;
            }
        }
        return null;
    }

    private static int stripeFor(long orderId) {
        long hash = orderId ^ (orderId >>> 33);
        hash *= 0xff51afd7ed558ccdL;
        hash ^= hash >>> 33;
        return ((int) hash) & (STRIPE_COUNT - 1);
    }

    private static void checkOrderId(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }
    }

    private void enterOperation() {
        boolean interrupted = false;
        synchronized (gate) {
            while (snapshotActive || waitingSnapshots != 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            activeOperations++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveOperation() {
        synchronized (gate) {
            activeOperations--;
            if (activeOperations == 0) {
                gate.notifyAll();
            }
        }
    }

    private void enterSnapshot() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingSnapshots++;
            try {
                while (snapshotActive || activeOperations != 0) {
                    try {
                        gate.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                snapshotActive = true;
            } finally {
                waitingSnapshots--;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveSnapshot() {
        synchronized (gate) {
            snapshotActive = false;
            gate.notifyAll();
        }
    }
}

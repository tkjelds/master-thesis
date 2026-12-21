@Warehouse.ThreadSafe
public final class Warehouse {
    @interface ThreadSafe {}

    private static final int BUCKET_COUNT = 64;
    private static final int STRIPE_COUNT = 64;
    private static final long MAX_LONG = 0x7fffffffffffffffL;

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

        // Records are ordered by ascending order ID.
        public final OrderRecord[] orders;

        private Snapshot(long[] available, long[] reserved, OrderRecord[] orders) {
            this.available = available;
            this.reserved = reserved;
            this.orders = orders;
        }
    }

    private static final class OrderNode {
        final long orderId;
        final long[] quantities;
        Status status;
        OrderNode next;

        OrderNode(long orderId, long[] quantities) {
            this.orderId = orderId;
            this.quantities = quantities;
        }
    }

    private static final class Bucket {
        OrderNode head;
    }

    private final long[] available;
    private final long[] reserved;
    private final Bucket[] buckets;
    private final Object[] stripes;

    public Warehouse(long[] stock) {
        if (stock == null || stock.length == 0) {
            throw new IllegalArgumentException("Stock must be nonempty");
        }

        long[] initial = new long[stock.length];
        for (int i = 0; i < stock.length; i++) {
            long quantity = stock[i];
            if (quantity < 0) {
                throw new IllegalArgumentException("Negative stock");
            }
            initial[i] = quantity;
        }

        available = initial;
        reserved = new long[initial.length];
        buckets = new Bucket[BUCKET_COUNT];
        stripes = new Object[STRIPE_COUNT];

        for (int i = 0; i < buckets.length; i++) {
            buckets[i] = new Bucket();
        }
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Object();
        }
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        checkOrderId(orderId);
        if (quantities == null || quantities.length != available.length) {
            throw new IllegalArgumentException("Invalid bundle length");
        }

        long[] copy = new long[quantities.length];
        long mask = 0;
        boolean positive = false;
        for (int i = 0; i < quantities.length; i++) {
            long quantity = quantities[i];
            if (quantity < 0) {
                throw new IllegalArgumentException("Negative quantity");
            }
            copy[i] = quantity;
            if (quantity > 0) {
                positive = true;
                mask |= 1L << (i & (STRIPE_COUNT - 1));
            }
        }
        if (!positive) {
            throw new IllegalArgumentException("Empty bundle");
        }

        OrderNode order = new OrderNode(orderId, copy);
        Bucket bucket = bucketFor(orderId);
        synchronized (bucket) {
            if (findOrder(bucket, orderId) != null) {
                throw new IllegalArgumentException("Duplicate order ID");
            }
            return reserveWithStripes(bucket, order, mask, 0);
        }
    }

    public boolean shipOrder(long orderId) {
        return finishOrder(orderId, true);
    }

    public boolean cancelOrder(long orderId) {
        return finishOrder(orderId, false);
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= available.length || quantity <= 0) {
            throw new IllegalArgumentException("Invalid restock");
        }

        Object stripe = stripes[product & (STRIPE_COUNT - 1)];
        synchronized (stripe) {
            if (quantity > MAX_LONG - available[product] - reserved[product]) {
                throw new IllegalArgumentException("Stock overflow");
            }
            available[product] += quantity;
        }
    }

    public Snapshot snapshot() {
        Snapshot result = snapshotBuckets(0);
        if (result.orders.length > 1) {
            OrderRecord[] temporary = new OrderRecord[result.orders.length];
            sortOrders(result.orders, temporary, 0, result.orders.length);
        }
        return result;
    }

    private boolean reserveWithStripes(
            Bucket bucket, OrderNode order, long mask, int stripeIndex) {
        while (stripeIndex < STRIPE_COUNT
                && (mask & (1L << stripeIndex)) == 0) {
            stripeIndex++;
        }

        if (stripeIndex < STRIPE_COUNT) {
            synchronized (stripes[stripeIndex]) {
                return reserveWithStripes(bucket, order, mask, stripeIndex + 1);
            }
        }

        boolean possible = true;
        for (int i = 0; i < order.quantities.length; i++) {
            long quantity = order.quantities[i];
            if (quantity > 0 && quantity > available[i]) {
                possible = false;
                break;
            }
        }

        if (possible) {
            for (int i = 0; i < order.quantities.length; i++) {
                long quantity = order.quantities[i];
                if (quantity > 0) {
                    available[i] -= quantity;
                    reserved[i] += quantity;
                }
            }
            order.status = Status.RESERVED;
        } else {
            order.status = Status.REJECTED;
        }

        order.next = bucket.head;
        bucket.head = order;
        return possible;
    }

    private boolean finishOrder(long orderId, boolean ship) {
        checkOrderId(orderId);
        Bucket bucket = bucketFor(orderId);
        synchronized (bucket) {
            OrderNode order = findOrder(bucket, orderId);
            if (order == null || order.status != Status.RESERVED) {
                return false;
            }

            long mask = 0;
            for (int i = 0; i < order.quantities.length; i++) {
                if (order.quantities[i] > 0) {
                    mask |= 1L << (i & (STRIPE_COUNT - 1));
                }
            }
            finishWithStripes(order, ship, mask, 0);
            return true;
        }
    }

    private void finishWithStripes(
            OrderNode order, boolean ship, long mask, int stripeIndex) {
        while (stripeIndex < STRIPE_COUNT
                && (mask & (1L << stripeIndex)) == 0) {
            stripeIndex++;
        }

        if (stripeIndex < STRIPE_COUNT) {
            synchronized (stripes[stripeIndex]) {
                finishWithStripes(order, ship, mask, stripeIndex + 1);
            }
            return;
        }

        for (int i = 0; i < order.quantities.length; i++) {
            long quantity = order.quantities[i];
            if (quantity > 0) {
                reserved[i] -= quantity;
                if (!ship) {
                    available[i] += quantity;
                }
            }
        }
        order.status = ship ? Status.SHIPPED : Status.CANCELLED;
    }

    /*
     * Lock order is buckets in ascending index, followed by inventory stripes
     * in ascending index. Ordinary order operations acquire only one bucket
     * and the stripes touched by their bundle.
     */
    private Snapshot snapshotBuckets(int index) {
        if (index == BUCKET_COUNT) {
            return snapshotStripes(0);
        }
        synchronized (buckets[index]) {
            return snapshotBuckets(index + 1);
        }
    }

    private Snapshot snapshotStripes(int index) {
        if (index == STRIPE_COUNT) {
            return copySnapshot();
        }
        synchronized (stripes[index]) {
            return snapshotStripes(index + 1);
        }
    }

    private Snapshot copySnapshot() {
        long[] availableCopy = new long[available.length];
        long[] reservedCopy = new long[reserved.length];
        for (int i = 0; i < available.length; i++) {
            availableCopy[i] = available[i];
            reservedCopy[i] = reserved[i];
        }

        int count = 0;
        for (int i = 0; i < buckets.length; i++) {
            for (OrderNode node = buckets[i].head; node != null; node = node.next) {
                count++;
            }
        }

        OrderRecord[] records = new OrderRecord[count];
        int position = 0;
        for (int i = 0; i < buckets.length; i++) {
            for (OrderNode node = buckets[i].head; node != null; node = node.next) {
                long[] bundle = new long[node.quantities.length];
                for (int j = 0; j < bundle.length; j++) {
                    bundle[j] = node.quantities[j];
                }
                records[position++] = new OrderRecord(
                        node.orderId, bundle, node.status);
            }
        }
        return new Snapshot(availableCopy, reservedCopy, records);
    }

    private static void sortOrders(
            OrderRecord[] records, OrderRecord[] temporary, int start, int end) {
        if (end - start <= 1) {
            return;
        }

        int middle = start + (end - start) / 2;
        sortOrders(records, temporary, start, middle);
        sortOrders(records, temporary, middle, end);

        int left = start;
        int right = middle;
        int output = start;
        while (left < middle && right < end) {
            if (records[left].orderId <= records[right].orderId) {
                temporary[output++] = records[left++];
            } else {
                temporary[output++] = records[right++];
            }
        }
        while (left < middle) {
            temporary[output++] = records[left++];
        }
        while (right < end) {
            temporary[output++] = records[right++];
        }
        for (int i = start; i < end; i++) {
            records[i] = temporary[i];
        }
    }

    private Bucket bucketFor(long orderId) {
        int hash = (int) (orderId ^ (orderId >>> 32));
        return buckets[hash & (BUCKET_COUNT - 1)];
    }

    private static OrderNode findOrder(Bucket bucket, long orderId) {
        for (OrderNode node = bucket.head; node != null; node = node.next) {
            if (node.orderId == orderId) {
                return node;
            }
        }
        return null;
    }

    private static void checkOrderId(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }
    }
}

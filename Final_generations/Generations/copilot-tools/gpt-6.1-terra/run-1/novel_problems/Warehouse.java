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

        // Records are ordered by ascending order ID.
        public OrderRecord[] getOrders() {
            return orders.clone();
        }
    }

    private static final int ORDER_STRIPES = 64;
    private static final int MAX_PRODUCT_LOCKS = 64;
    private static final long MAX_LONG = 0x7fffffffffffffffL;

    private static final class Entry {
        final long id;
        final long[] quantities;
        Status status;
        Entry next;

        Entry(long id, long[] quantities) {
            this.id = id;
            this.quantities = quantities;
            this.status = Status.RESERVED;
        }
    }

    private static final class Stripe {
        Entry[] buckets = new Entry[16];
        int size;

        Entry find(long id, long hash) {
            int index = (int) (hash >>> 6) & (buckets.length - 1);
            for (Entry entry = buckets[index]; entry != null; entry = entry.next) {
                if (entry.id == id) {
                    return entry;
                }
            }
            return null;
        }

        void insert(Entry entry, long hash) {
            if (size >= buckets.length - buckets.length / 4
                    && buckets.length < (1 << 30)) {
                Entry[] expanded = new Entry[buckets.length * 2];
                for (int i = 0; i < buckets.length; i++) {
                    Entry current = buckets[i];
                    while (current != null) {
                        Entry next = current.next;
                        int index = (int) (hash(current.id) >>> 6)
                                & (expanded.length - 1);
                        current.next = expanded[index];
                        expanded[index] = current;
                        current = next;
                    }
                }
                buckets = expanded;
            }
            int index = (int) (hash >>> 6) & (buckets.length - 1);
            entry.next = buckets[index];
            buckets[index] = entry;
            size++;
        }
    }

    private static final class Work {
        final Entry entry;
        final Stripe stripe;
        final long hash;
        final int operation;
        boolean result;

        Work(Entry entry, Stripe stripe, long hash, int operation) {
            this.entry = entry;
            this.stripe = stripe;
            this.hash = hash;
            this.operation = operation;
        }
    }

    private final long[] available;
    private final long[] reserved;
    private final Object[] productLocks;
    private final Stripe[] orderStripes;

    public Warehouse(long[] stock) {
        if (stock == null || stock.length == 0) {
            throw new IllegalArgumentException("Stock must be nonempty");
        }
        long[] copy = stock.clone();
        for (long quantity : copy) {
            if (quantity < 0) {
                throw new IllegalArgumentException("Stock must be nonnegative");
            }
        }

        available = copy;
        reserved = new long[copy.length];
        int lockCount = copy.length < MAX_PRODUCT_LOCKS
                ? copy.length : MAX_PRODUCT_LOCKS;
        productLocks = new Object[lockCount];
        for (int i = 0; i < lockCount; i++) {
            productLocks[i] = new Object();
        }
        orderStripes = new Stripe[ORDER_STRIPES];
        for (int i = 0; i < orderStripes.length; i++) {
            orderStripes[i] = new Stripe();
        }
    }

    public boolean reserveOrder(long orderId, long[] quantities) {
        requirePositiveId(orderId);
        if (quantities == null || quantities.length != available.length) {
            throw new IllegalArgumentException("Invalid bundle length");
        }

        long[] copy = quantities.clone();
        boolean positive = false;
        long mask = 0;
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] < 0) {
                throw new IllegalArgumentException("Quantities must be nonnegative");
            }
            if (copy[i] > 0) {
                positive = true;
                mask |= 1L << (i % productLocks.length);
            }
        }
        if (!positive) {
            throw new IllegalArgumentException("Bundle must not be empty");
        }

        long hash = hash(orderId);
        Stripe stripe = orderStripes[(int) hash & (ORDER_STRIPES - 1)];
        synchronized (stripe) {
            if (stripe.find(orderId, hash) != null) {
                throw new IllegalArgumentException("Order ID already used");
            }
            Work work = new Work(new Entry(orderId, copy), stripe, hash, 0);
            withProductLocks(0, mask, work);
            return work.result;
        }
    }

    public boolean shipOrder(long orderId) {
        return finishOrder(orderId, 1);
    }

    public boolean cancelOrder(long orderId) {
        return finishOrder(orderId, 2);
    }

    private boolean finishOrder(long orderId, int operation) {
        requirePositiveId(orderId);
        long hash = hash(orderId);
        Stripe stripe = orderStripes[(int) hash & (ORDER_STRIPES - 1)];
        synchronized (stripe) {
            Entry entry = stripe.find(orderId, hash);
            if (entry == null || entry.status != Status.RESERVED) {
                return false;
            }
            long mask = 0;
            for (int i = 0; i < entry.quantities.length; i++) {
                if (entry.quantities[i] > 0) {
                    mask |= 1L << (i % productLocks.length);
                }
            }
            Work work = new Work(entry, stripe, hash, operation);
            withProductLocks(0, mask, work);
            return work.result;
        }
    }

    public void restock(int product, long quantity) {
        if (product < 0 || product >= available.length || quantity <= 0) {
            throw new IllegalArgumentException("Invalid restock");
        }
        synchronized (productLocks[product % productLocks.length]) {
            if (quantity > MAX_LONG - available[product] - reserved[product]) {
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

    private void withProductLocks(int index, long mask, Work work) {
        while (index < productLocks.length && (mask & (1L << index)) == 0) {
            index++;
        }
        if (index == productLocks.length) {
            applyWork(work);
            return;
        }
        synchronized (productLocks[index]) {
            withProductLocks(index + 1, mask, work);
        }
    }

    private void applyWork(Work work) {
        Entry entry = work.entry;
        if (work.operation == 0) {
            boolean enough = true;
            for (int i = 0; i < available.length; i++) {
                if (entry.quantities[i] > available[i]) {
                    enough = false;
                    break;
                }
            }
            if (!enough) {
                entry.status = Status.REJECTED;
            }
            work.stripe.insert(entry, work.hash);
            if (enough) {
                for (int i = 0; i < available.length; i++) {
                    if (entry.quantities[i] != 0) {
                        available[i] -= entry.quantities[i];
                        reserved[i] += entry.quantities[i];
                    }
                }
            }
            work.result = enough;
        } else {
            for (int i = 0; i < available.length; i++) {
                long quantity = entry.quantities[i];
                if (quantity != 0) {
                    reserved[i] -= quantity;
                    if (work.operation == 2) {
                        available[i] += quantity;
                    }
                }
            }
            entry.status = work.operation == 1 ? Status.SHIPPED : Status.CANCELLED;
            work.result = true;
        }
    }

    private Snapshot lockOrderStripesForSnapshot(int index) {
        if (index == orderStripes.length) {
            return lockProductsForSnapshot(0);
        }
        synchronized (orderStripes[index]) {
            return lockOrderStripesForSnapshot(index + 1);
        }
    }

    private Snapshot lockProductsForSnapshot(int index) {
        if (index == productLocks.length) {
            return copySnapshot();
        }
        synchronized (productLocks[index]) {
            return lockProductsForSnapshot(index + 1);
        }
    }

    private Snapshot copySnapshot() {
        int count = 0;
        for (Stripe stripe : orderStripes) {
            for (Entry bucket : stripe.buckets) {
                for (Entry entry = bucket; entry != null; entry = entry.next) {
                    if (count == 0x7fffffff) {
                        throw new IllegalStateException("Too many orders for a snapshot");
                    }
                    count++;
                }
            }
        }
        OrderRecord[] orders = new OrderRecord[count];
        int index = 0;
        for (Stripe stripe : orderStripes) {
            for (Entry bucket : stripe.buckets) {
                for (Entry entry = bucket; entry != null; entry = entry.next) {
                    orders[index++] = new OrderRecord(
                            entry.id, entry.quantities, entry.status);
                }
            }
        }
        return new Snapshot(available.clone(), reserved.clone(), orders);
    }

    private static void sortOrders(OrderRecord[] orders) {
        for (int i = orders.length / 2; i > 0; i--) {
            siftDown(orders, i - 1, orders.length);
        }
        for (int end = orders.length - 1; end > 0; end--) {
            OrderRecord temp = orders[0];
            orders[0] = orders[end];
            orders[end] = temp;
            siftDown(orders, 0, end);
        }
    }

    private static void siftDown(OrderRecord[] orders, int root, int size) {
        while (root < size / 2) {
            int child = root * 2 + 1;
            if (child + 1 < size
                    && orders[child].orderId < orders[child + 1].orderId) {
                child++;
            }
            if (orders[root].orderId >= orders[child].orderId) {
                return;
            }
            OrderRecord temp = orders[root];
            orders[root] = orders[child];
            orders[child] = temp;
            root = child;
        }
    }

    private static void requirePositiveId(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive");
        }
    }

    private static long hash(long value) {
        value ^= value >>> 30;
        value *= 0xbf58476d1ce4e5b9L;
        value ^= value >>> 27;
        value *= 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }
}

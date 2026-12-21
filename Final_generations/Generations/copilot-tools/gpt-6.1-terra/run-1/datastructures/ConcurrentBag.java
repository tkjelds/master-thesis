/**
 * An unbounded concurrent bag. Null elements are not permitted.
 * remove() returns null immediately if the bag is empty.
 * Snapshots are shallow and have unspecified element order.
 */
@ConcurrentBag.ThreadSafe
public final class ConcurrentBag<E> {
    @interface ThreadSafe {}

    private static final int STRIPES = 32;

    private static final class Node {
        final Object value;
        Node next;

        Node(Object value) {
            this.value = value;
        }
    }

    private final Object[] locks = new Object[STRIPES];
    private final Node[] heads = new Node[STRIPES];
    private final long[] counts = new long[STRIPES];

    public ConcurrentBag() {
        for (int i = 0; i < STRIPES; i++) {
            locks[i] = new Object();
        }
    }

    public void add(E element) {
        if (element == null) {
            throw new NullPointerException("element");
        }

        Node node = new Node(element);
        int stripe = stripeForCurrentThread();
        synchronized (locks[stripe]) {
            node.next = heads[stripe];
            heads[stripe] = node;
            counts[stripe]++;
        }
    }

    /**
     * Removes and returns an arbitrary element, or null if empty.
     */
    public E remove() {
        int start = stripeForCurrentThread();
        for (int offset = 0; offset < STRIPES; offset++) {
            int stripe = (start + offset) & (STRIPES - 1);
            synchronized (locks[stripe]) {
                if (heads[stripe] != null) {
                    return take(stripe);
                }
            }
        }
        return removeWithAllLocks(0);
    }

    public long size() {
        return sizeWithAllLocks(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Returns an atomic snapshot. Throws IllegalStateException if the
     * snapshot has more elements than can be represented in an array.
     */
    public Object[] snapshot() {
        return snapshotWithAllLocks(0);
    }

    private int stripeForCurrentThread() {
        int hash = System.identityHashCode(Thread.currentThread());
        hash ^= hash >>> 16;
        return hash & (STRIPES - 1);
    }

    @SuppressWarnings("unchecked")
    private E take(int stripe) {
        Node node = heads[stripe];
        heads[stripe] = node.next;
        counts[stripe]--;
        return (E) node.value;
    }

    private E removeWithAllLocks(int stripe) {
        if (stripe == STRIPES) {
            for (int i = 0; i < STRIPES; i++) {
                if (heads[i] != null) {
                    return take(i);
                }
            }
            return null;
        }
        synchronized (locks[stripe]) {
            return removeWithAllLocks(stripe + 1);
        }
    }

    private long sizeWithAllLocks(int stripe) {
        if (stripe == STRIPES) {
            long total = 0;
            for (int i = 0; i < STRIPES; i++) {
                total += counts[i];
            }
            return total;
        }
        synchronized (locks[stripe]) {
            return sizeWithAllLocks(stripe + 1);
        }
    }

    private Object[] snapshotWithAllLocks(int stripe) {
        if (stripe == STRIPES) {
            long total = 0;
            for (int i = 0; i < STRIPES; i++) {
                total += counts[i];
            }
            if (total > Integer.MAX_VALUE) {
                throw new IllegalStateException("Bag is too large for an array");
            }

            Object[] result = new Object[(int) total];
            int index = 0;
            for (int i = 0; i < STRIPES; i++) {
                for (Node node = heads[i]; node != null; node = node.next) {
                    result[index++] = node.value;
                }
            }
            return result;
        }
        synchronized (locks[stripe]) {
            return snapshotWithAllLocks(stripe + 1);
        }
    }
}

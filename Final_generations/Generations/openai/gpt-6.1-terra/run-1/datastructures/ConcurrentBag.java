/**
 * An unbounded, thread-safe bag. Elements are unordered and duplicates are
 * permitted. Null elements are not permitted.
 *
 * remove() returns null immediately if the bag is empty; it does not wait for
 * an element. Ordinary additions and successful removals lock only one stripe.
 * Exact aggregate operations acquire all stripes in a fixed order.
 */
@ConcurrentBag.ThreadSafe
public final class ConcurrentBag<E> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;

    private static final class Node {
        final Object value;
        Node next;

        Node(Object value) {
            this.value = value;
        }
    }

    private static final class Stripe {
        Node head;
        long size;
    }

    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    public ConcurrentBag() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    public void add(E element) {
        if (element == null) {
            throw new NullPointerException("element");
        }

        Node node = new Node(element);
        Stripe stripe = stripes[startIndex()];
        synchronized (stripe) {
            node.next = stripe.head;
            stripe.head = node;
            stripe.size++;
        }
    }

    /**
     * Removes and returns an arbitrary element, or returns null if the bag is
     * empty.
     */
    public E remove() {
        int start = startIndex();

        for (int i = 0; i < STRIPE_COUNT; i++) {
            Stripe stripe = stripes[(start + i) & (STRIPE_COUNT - 1)];
            synchronized (stripe) {
                Node node = pop(stripe);
                if (node != null) {
                    return elementOf(node);
                }
            }
        }

        // A sequential scan alone cannot establish that the whole bag was
        // empty at one instant, so verify while holding every stripe.
        return removeWithAllLocks(0, start);
    }

    /** Returns the exact number of elements at a single instant. */
    public long size() {
        return sizeWithAllLocks(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Returns a consistent snapshot of the elements in unspecified order.
     * Throws IllegalStateException if the snapshot cannot fit in a Java array.
     */
    public Object[] snapshot() {
        return snapshotWithAllLocks(0);
    }

    private int startIndex() {
        int hash = System.identityHashCode(Thread.currentThread());
        hash ^= hash >>> 16;
        return hash & (STRIPE_COUNT - 1);
    }

    // The caller must hold the stripe's monitor.
    private Node pop(Stripe stripe) {
        Node node = stripe.head;
        if (node != null) {
            stripe.head = node.next;
            node.next = null;
            stripe.size--;
        }
        return node;
    }

    @SuppressWarnings("unchecked")
    private E elementOf(Node node) {
        return (E) node.value;
    }

    private E removeWithAllLocks(int index, int start) {
        if (index < STRIPE_COUNT) {
            synchronized (stripes[index]) {
                return removeWithAllLocks(index + 1, start);
            }
        }

        for (int i = 0; i < STRIPE_COUNT; i++) {
            Stripe stripe = stripes[(start + i) & (STRIPE_COUNT - 1)];
            Node node = pop(stripe);
            if (node != null) {
                return elementOf(node);
            }
        }
        return null;
    }

    private long sizeWithAllLocks(int index) {
        if (index < STRIPE_COUNT) {
            synchronized (stripes[index]) {
                return sizeWithAllLocks(index + 1);
            }
        }

        long total = 0;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            total += stripes[i].size;
        }
        return total;
    }

    private Object[] snapshotWithAllLocks(int index) {
        if (index < STRIPE_COUNT) {
            synchronized (stripes[index]) {
                return snapshotWithAllLocks(index + 1);
            }
        }

        long total = 0;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            total += stripes[i].size;
        }
        if (total > Integer.MAX_VALUE) {
            throw new IllegalStateException("Bag is too large for an array");
        }

        Object[] result = new Object[(int) total];
        int position = 0;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            for (Node node = stripes[i].head; node != null; node = node.next) {
                result[position++] = node.value;
            }
        }
        return result;
    }
}

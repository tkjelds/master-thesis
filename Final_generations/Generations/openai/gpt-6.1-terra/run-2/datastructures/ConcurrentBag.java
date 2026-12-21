/**
 * An unbounded, thread-safe bag. Duplicate elements are allowed.
 *
 * Null elements are rejected. Removal from an empty bag returns null rather
 * than waiting. Operations may wait for intrinsic locks under contention.
 * No ordering or fairness guarantees are provided.
 *
 * Aggregate operations lock all stripes to obtain a consistent view.
 */
@ConcurrentBag.ThreadSafe
public final class ConcurrentBag<E> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;

    private static final class Node<T> {
        final T value;
        Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private static final class Stripe<T> {
        Node<T> head;
        long count;
    }

    private final Stripe<E>[] stripes;

    @SuppressWarnings("unchecked")
    public ConcurrentBag() {
        stripes = (Stripe<E>[]) new Stripe<?>[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe<E>();
        }
    }

    private int startingStripe() {
        int hash = System.identityHashCode(Thread.currentThread());
        hash ^= hash >>> 16;
        return hash & (STRIPE_COUNT - 1);
    }

    /**
     * Adds an element and returns true.
     *
     * @throws NullPointerException if value is null
     */
    public boolean add(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        Node<E> node = new Node<E>(value);
        Stripe<E> stripe = stripes[startingStripe()];
        synchronized (stripe) {
            node.next = stripe.head;
            stripe.head = node;
            stripe.count++;
        }
        return true;
    }

    /**
     * Removes and returns an arbitrary element, or null if the bag is empty.
     */
    public E remove() {
        int start = startingStripe();

        for (int offset = 0; offset < STRIPE_COUNT; offset++) {
            Stripe<E> stripe = stripes[(start + offset) & (STRIPE_COUNT - 1)];
            synchronized (stripe) {
                if (stripe.head != null) {
                    return removeHead(stripe);
                }
            }
        }

        // The separate stripe observations do not prove simultaneous emptiness.
        return removeWithAllLocks(0, start);
    }

    /** Equivalent to remove(). */
    public E poll() {
        return remove();
    }

    private E removeHead(Stripe<E> stripe) {
        Node<E> node = stripe.head;
        stripe.head = node.next;
        stripe.count--;
        return node.value;
    }

    private E removeWithAllLocks(int index, int start) {
        if (index < STRIPE_COUNT) {
            synchronized (stripes[index]) {
                return removeWithAllLocks(index + 1, start);
            }
        }

        for (int offset = 0; offset < STRIPE_COUNT; offset++) {
            Stripe<E> stripe = stripes[(start + offset) & (STRIPE_COUNT - 1)];
            if (stripe.head != null) {
                return removeHead(stripe);
            }
        }
        return null;
    }

    /** Returns the number of elements at a single instant. */
    public long size() {
        return sizeWithAllLocks(0);
    }

    private long sizeWithAllLocks(int index) {
        if (index < STRIPE_COUNT) {
            synchronized (stripes[index]) {
                return sizeWithAllLocks(index + 1);
            }
        }

        long total = 0;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            total += stripes[i].count;
        }
        return total;
    }

    /** Returns whether the bag is empty at a single instant. */
    public boolean isEmpty() {
        return emptyWithAllLocks(0);
    }

    private boolean emptyWithAllLocks(int index) {
        if (index < STRIPE_COUNT) {
            synchronized (stripes[index]) {
                return emptyWithAllLocks(index + 1);
            }
        }

        for (int i = 0; i < STRIPE_COUNT; i++) {
            if (stripes[i].head != null) {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns a point-in-time snapshot in unspecified order.
     *
     * @throws IllegalStateException if the snapshot cannot fit in a Java array
     */
    public Object[] snapshot() {
        return snapshotWithAllLocks(0);
    }

    private Object[] snapshotWithAllLocks(int index) {
        if (index < STRIPE_COUNT) {
            synchronized (stripes[index]) {
                return snapshotWithAllLocks(index + 1);
            }
        }

        long total = 0;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            total += stripes[i].count;
        }
        if (total > Integer.MAX_VALUE) {
            throw new IllegalStateException("Snapshot is too large for an array");
        }

        Object[] result = new Object[(int) total];
        int position = 0;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            for (Node<E> node = stripes[i].head; node != null; node = node.next) {
                result[position++] = node.value;
            }
        }
        return result;
    }
}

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

    private int startingStripe() {
        int hash = System.identityHashCode(Thread.currentThread());
        hash ^= hash >>> 16;
        return hash & (STRIPE_COUNT - 1);
    }

    /*
     * Adds one non-null element. Null is reserved as the empty result
     * for poll and remove.
     */
    public boolean add(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        Node node = new Node(value);
        Stripe stripe = stripes[startingStripe()];
        synchronized (stripe) {
            node.next = stripe.head;
            stripe.head = node;
            stripe.size++;
        }
        return true;
    }

    /*
     * Removes and returns an arbitrary element, or null if the bag is empty.
     * This operation does not wait for an element to be added.
     */
    @SuppressWarnings("unchecked")
    public E poll() {
        int start = startingStripe();

        for (int offset = 0; offset < STRIPE_COUNT; offset++) {
            Stripe stripe = stripes[(start + offset) & (STRIPE_COUNT - 1)];
            synchronized (stripe) {
                Node node = stripe.head;
                if (node != null) {
                    stripe.head = node.next;
                    stripe.size--;
                    return (E) node.value;
                }
            }
        }

        /*
         * A scan alone cannot establish that all stripes were empty at
         * the same instant. Recheck while holding every stripe.
         */
        return (E) pollWithAllLocks(0);
    }

    public E remove() {
        return poll();
    }

    private Object pollWithAllLocks(int index) {
        if (index == STRIPE_COUNT) {
            for (int i = 0; i < STRIPE_COUNT; i++) {
                Stripe stripe = stripes[i];
                Node node = stripe.head;
                if (node != null) {
                    stripe.head = node.next;
                    stripe.size--;
                    return node.value;
                }
            }
            return null;
        }

        synchronized (stripes[index]) {
            return pollWithAllLocks(index + 1);
        }
    }

    /*
     * Returns the exact number of elements at a single instant.
     */
    public long size() {
        return sizeWithAllLocks(0);
    }

    private long sizeWithAllLocks(int index) {
        if (index == STRIPE_COUNT) {
            long total = 0;
            for (int i = 0; i < STRIPE_COUNT; i++) {
                total += stripes[i].size;
            }
            return total;
        }

        synchronized (stripes[index]) {
            return sizeWithAllLocks(index + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /*
     * Returns an unordered, independent array containing exactly the
     * elements present at one instant. The element objects are not copied.
     */
    public Object[] snapshot() {
        return snapshotWithAllLocks(0);
    }

    public Object[] toArray() {
        return snapshot();
    }

    private Object[] snapshotWithAllLocks(int index) {
        if (index == STRIPE_COUNT) {
            long total = 0;
            for (int i = 0; i < STRIPE_COUNT; i++) {
                long count = stripes[i].size;
                if (count > Integer.MAX_VALUE - total) {
                    throw new OutOfMemoryError("Bag is too large for an array");
                }
                total += count;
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

        synchronized (stripes[index]) {
            return snapshotWithAllLocks(index + 1);
        }
    }
}

/**
 * An unbounded, thread-safe bag. Null elements are not permitted.
 * Polling an empty bag returns null; no operation waits for an element.
 * Snapshots are shallow and represent a single instant.
 */
@ConcurrentBag.ThreadSafe
public final class ConcurrentBag<E> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;

    private static final class Node {
        final Object value;
        Node next;

        Node(Object value, Node next) {
            this.value = value;
            this.next = next;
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

        Stripe stripe = stripes[startIndex()];
        synchronized (stripe) {
            stripe.head = new Node(element, stripe.head);
            stripe.size++;
        }
    }

    /**
     * Removes and returns an arbitrary element, or null if the bag is empty.
     */
    @SuppressWarnings("unchecked")
    public E poll() {
        int start = startIndex();
        for (int i = 0; i < stripes.length; i++) {
            Stripe stripe = stripes[(start + i) % stripes.length];
            synchronized (stripe) {
                if (stripe.head != null) {
                    return (E) removeHead(stripe);
                }
            }
        }

        // Recheck with all stripes locked so an empty result is linearizable.
        return (E) pollWithAllLocked(0);
    }

    public long size() {
        return sizeWithAllLocked(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public Object[] snapshot() {
        return snapshotWithAllLocked(0);
    }

    private int startIndex() {
        int hash = Thread.currentThread().hashCode();
        hash ^= hash >>> 16;
        return (hash & 0x7fffffff) % stripes.length;
    }

    private static Object removeHead(Stripe stripe) {
        Node node = stripe.head;
        stripe.head = node.next;
        stripe.size--;
        return node.value;
    }

    private Object pollWithAllLocked(int index) {
        if (index == stripes.length) {
            for (int i = 0; i < stripes.length; i++) {
                if (stripes[i].head != null) {
                    return removeHead(stripes[i]);
                }
            }
            return null;
        }

        synchronized (stripes[index]) {
            return pollWithAllLocked(index + 1);
        }
    }

    private long sizeWithAllLocked(int index) {
        if (index == stripes.length) {
            return totalSize();
        }

        synchronized (stripes[index]) {
            return sizeWithAllLocked(index + 1);
        }
    }

    private Object[] snapshotWithAllLocked(int index) {
        if (index == stripes.length) {
            long count = totalSize();
            if (count > Integer.MAX_VALUE) {
                throw new OutOfMemoryError("Bag is too large for an array");
            }

            Object[] result = new Object[(int) count];
            int position = 0;
            for (int i = 0; i < stripes.length; i++) {
                for (Node node = stripes[i].head; node != null; node = node.next) {
                    result[position++] = node.value;
                }
            }
            return result;
        }

        synchronized (stripes[index]) {
            return snapshotWithAllLocked(index + 1);
        }
    }

    private long totalSize() {
        long count = 0;
        for (int i = 0; i < stripes.length; i++) {
            count += stripes[i].size;
        }
        return count;
    }
}

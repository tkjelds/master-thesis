/**
 * An unbounded, unordered collection. Duplicates and null are permitted.
 * Operations do not wait for capacity or elements. Elements must retain
 * consistent equals and hashCode behavior while stored.
 */
@ConcurrentCollection.ThreadSafe
public final class ConcurrentCollection<E> {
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

    public ConcurrentCollection() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    private Stripe stripeFor(Object value) {
        int hash = value == null ? 0 : value.hashCode();
        hash ^= hash >>> 16;
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static boolean matches(Object query, Object stored) {
        return query == null ? stored == null : query.equals(stored);
    }

    public boolean add(E value) {
        Stripe stripe = stripeFor(value);
        synchronized (stripe) {
            stripe.head = new Node(value, stripe.head);
            stripe.size++;
            return true;
        }
    }

    public boolean contains(Object value) {
        Stripe stripe = stripeFor(value);
        synchronized (stripe) {
            for (Node node = stripe.head; node != null; node = node.next) {
                if (matches(value, node.value)) {
                    return true;
                }
            }
            return false;
        }
    }

    public boolean remove(Object value) {
        Stripe stripe = stripeFor(value);
        synchronized (stripe) {
            Node previous = null;
            Node node = stripe.head;
            while (node != null) {
                if (matches(value, node.value)) {
                    if (previous == null) {
                        stripe.head = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    stripe.size--;
                    return true;
                }
                previous = node;
                node = node.next;
            }
            return false;
        }
    }

    /** Returns the number of elements, capped at Integer.MAX_VALUE. */
    public int size() {
        return sizeLocked(0);
    }

    private int sizeLocked(int index) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return sizeLocked(index + 1);
            }
        }
        long total = 0;
        for (Stripe stripe : stripes) {
            total += stripe.size;
        }
        return total > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total;
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /** Returns an atomic snapshot in unspecified order. */
    public Object[] snapshot() {
        return snapshotLocked(0);
    }

    private Object[] snapshotLocked(int index) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return snapshotLocked(index + 1);
            }
        }
        long total = 0;
        for (Stripe stripe : stripes) {
            total += stripe.size;
        }
        if (total > Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Collection is too large to snapshot");
        }
        Object[] result = new Object[(int) total];
        int position = 0;
        for (Stripe stripe : stripes) {
            for (Node node = stripe.head; node != null; node = node.next) {
                result[position++] = node.value;
            }
        }
        return result;
    }

    public void clear() {
        clearLocked(0);
    }

    private void clearLocked(int index) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                clearLocked(index + 1);
            }
            return;
        }
        for (Stripe stripe : stripes) {
            stripe.head = null;
            stripe.size = 0;
        }
    }
}

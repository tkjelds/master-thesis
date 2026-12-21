@ConcurrentCollection.ThreadSafe
public final class ConcurrentCollection<E> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;

    private static final class Node<E> {
        final E value;
        Node<E> next;

        Node(E value, Node<E> next) {
            this.value = value;
            this.next = next;
        }
    }

    private static final class Stripe<E> {
        final Object lock = new Object();
        Node<E> head;
    }

    private final Stripe<E>[] stripes;

    @SuppressWarnings("unchecked")
    public ConcurrentCollection() {
        stripes = (Stripe<E>[]) new Stripe<?>[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe<E>();
        }
    }

    /** Adds one occurrence of value. Null values are allowed. */
    public boolean add(E value) {
        Stripe<E> stripe = stripes[stripeIndex(value)];
        synchronized (stripe.lock) {
            stripe.head = new Node<E>(value, stripe.head);
            return true;
        }
    }

    /** Removes one occurrence of value, returning false if none is present. */
    public boolean remove(E value) {
        Stripe<E> stripe = stripes[stripeIndex(value)];
        synchronized (stripe.lock) {
            Node<E> previous = null;
            Node<E> current = stripe.head;

            while (current != null) {
                if (valuesEqual(current.value, value)) {
                    if (previous == null) {
                        stripe.head = current.next;
                    } else {
                        previous.next = current.next;
                    }
                    return true;
                }
                previous = current;
                current = current.next;
            }
            return false;
        }
    }

    public boolean contains(E value) {
        Stripe<E> stripe = stripes[stripeIndex(value)];
        synchronized (stripe.lock) {
            for (Node<E> current = stripe.head; current != null; current = current.next) {
                if (valuesEqual(current.value, value)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Returns the exact number of occurrences. */
    public int size() {
        return sizeWithAllLocks(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Returns a consistent snapshot. The returned array contains one entry for
     * each occurrence; its order is unspecified.
     */
    public Object[] snapshot() {
        return snapshotWithAllLocks(0);
    }

    /** Removes all occurrences. */
    public void clear() {
        clearWithAllLocks(0);
    }

    private int stripeIndex(Object value) {
        int hash = value == null ? 0 : value.hashCode();
        hash ^= hash >>> 16;
        return hash & (STRIPE_COUNT - 1);
    }

    private boolean valuesEqual(Object first, Object second) {
        return first == second || (first != null && first.equals(second));
    }

    private int sizeWithAllLocks(int index) {
        synchronized (stripes[index].lock) {
            if (index + 1 < STRIPE_COUNT) {
                return sizeWithAllLocks(index + 1);
            }

            int count = 0;
            for (int i = 0; i < STRIPE_COUNT; i++) {
                for (Node<E> node = stripes[i].head; node != null; node = node.next) {
                    count++;
                }
            }
            return count;
        }
    }

    private Object[] snapshotWithAllLocks(int index) {
        synchronized (stripes[index].lock) {
            if (index + 1 < STRIPE_COUNT) {
                return snapshotWithAllLocks(index + 1);
            }

            int count = 0;
            for (int i = 0; i < STRIPE_COUNT; i++) {
                for (Node<E> node = stripes[i].head; node != null; node = node.next) {
                    count++;
                }
            }

            Object[] result = new Object[count];
            int position = 0;
            for (int i = 0; i < STRIPE_COUNT; i++) {
                for (Node<E> node = stripes[i].head; node != null; node = node.next) {
                    result[position++] = node.value;
                }
            }
            return result;
        }
    }

    private void clearWithAllLocks(int index) {
        synchronized (stripes[index].lock) {
            if (index + 1 < STRIPE_COUNT) {
                clearWithAllLocks(index + 1);
            }
            stripes[index].head = null;
        }
    }
}

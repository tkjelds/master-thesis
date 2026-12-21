@ConcurrentCollection.ThreadSafe
public final class ConcurrentCollection<T> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 64;

    private final Stripe<T>[] stripes;

    private static final class Node<E> {
        final E value;
        final int hash;
        Node<E> next;

        Node(E value, int hash, Node<E> next) {
            this.value = value;
            this.hash = hash;
            this.next = next;
        }
    }

    private static final class Stripe<E> {
        Node<E> head;
        int size;
    }

    @SuppressWarnings("unchecked")
    public ConcurrentCollection() {
        stripes = (Stripe<T>[]) new Stripe<?>[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe<T>();
        }
    }

    /**
     * Adds a value if it is not already present.
     *
     * @return true if the collection changed
     * @throws NullPointerException if value is null
     */
    public boolean add(T value) {
        int hash = hashOf(value);
        Stripe<T> stripe = stripes[stripeIndex(hash)];

        synchronized (stripe) {
            for (Node<T> node = stripe.head; node != null; node = node.next) {
                if (node.hash == hash && node.value.equals(value)) {
                    return false;
                }
            }

            stripe.head = new Node<T>(value, hash, stripe.head);
            stripe.size++;
            return true;
        }
    }

    /**
     * Removes a value if it is present.
     *
     * @return true if the collection changed
     * @throws NullPointerException if value is null
     */
    public boolean remove(T value) {
        int hash = hashOf(value);
        Stripe<T> stripe = stripes[stripeIndex(hash)];

        synchronized (stripe) {
            Node<T> previous = null;
            Node<T> current = stripe.head;

            while (current != null) {
                if (current.hash == hash && current.value.equals(value)) {
                    if (previous == null) {
                        stripe.head = current.next;
                    } else {
                        previous.next = current.next;
                    }
                    stripe.size--;
                    return true;
                }

                previous = current;
                current = current.next;
            }

            return false;
        }
    }

    /**
     * Tests whether a value is present.
     *
     * @throws NullPointerException if value is null
     */
    public boolean contains(T value) {
        int hash = hashOf(value);
        Stripe<T> stripe = stripes[stripeIndex(hash)];

        synchronized (stripe) {
            for (Node<T> node = stripe.head; node != null; node = node.next) {
                if (node.hash == hash && node.value.equals(value)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Returns the exact size at a single instant.
     */
    public int size() {
        return sizeWithAllLocks(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Removes all values. This operation takes the stripe locks in a fixed
     * order; ordinary add, remove, and contains operations lock only one stripe.
     */
    public void clear() {
        clearWithAllLocks(0);
    }

    /**
     * Returns a consistent snapshot. The order of elements is unspecified.
     */
    public Object[] toArray() {
        return snapshotWithAllLocks(0);
    }

    private int sizeWithAllLocks(int index) {
        if (index == STRIPE_COUNT) {
            int total = 0;
            for (Stripe<T> stripe : stripes) {
                total += stripe.size;
            }
            return total;
        }

        synchronized (stripes[index]) {
            return sizeWithAllLocks(index + 1);
        }
    }

    private void clearWithAllLocks(int index) {
        if (index == STRIPE_COUNT) {
            for (Stripe<T> stripe : stripes) {
                stripe.head = null;
                stripe.size = 0;
            }
            return;
        }

        synchronized (stripes[index]) {
            clearWithAllLocks(index + 1);
        }
    }

    private Object[] snapshotWithAllLocks(int index) {
        if (index < STRIPE_COUNT) {
            synchronized (stripes[index]) {
                return snapshotWithAllLocks(index + 1);
            }
        }

        int total = 0;
        for (Stripe<T> stripe : stripes) {
            total += stripe.size;
        }

        Object[] result = new Object[total];
        int position = 0;
        for (Stripe<T> stripe : stripes) {
            for (Node<T> node = stripe.head; node != null; node = node.next) {
                result[position++] = node.value;
            }
        }
        return result;
    }

    private static int hashOf(Object value) {
        if (value == null) {
            throw new NullPointerException("null values are not supported");
        }
        int hash = value.hashCode();
        return hash ^ (hash >>> 16);
    }

    private static int stripeIndex(int hash) {
        return hash & (STRIPE_COUNT - 1);
    }
}

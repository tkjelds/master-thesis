@ConcurrentSet.ThreadSafe
public class ConcurrentSet<E> {
    @interface ThreadSafe {}

    private static final int BUCKET_COUNT = 256;
    private static final int STRIPE_COUNT = 64;

    private static final class Node<T> {
        final T value;
        Node<T> next;

        Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }

    private final Object[] locks = new Object[STRIPE_COUNT];
    private final Node<E>[] buckets;
    private final int[] stripeSizes = new int[STRIPE_COUNT];

    @SuppressWarnings("unchecked")
    public ConcurrentSet() {
        buckets = (Node<E>[]) new Node[BUCKET_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            locks[i] = new Object();
        }
    }

    public boolean add(E value) {
        int bucket = bucketIndex(value);
        int stripe = bucket % STRIPE_COUNT;

        synchronized (locks[stripe]) {
            for (Node<E> node = buckets[bucket]; node != null; node = node.next) {
                if (valuesEqual(node.value, value)) {
                    return false;
                }
            }

            buckets[bucket] = new Node<E>(value, buckets[bucket]);
            stripeSizes[stripe]++;
            return true;
        }
    }

    public boolean remove(Object value) {
        int bucket = bucketIndex(value);
        int stripe = bucket % STRIPE_COUNT;

        synchronized (locks[stripe]) {
            Node<E> previous = null;
            Node<E> current = buckets[bucket];

            while (current != null) {
                if (valuesEqual(current.value, value)) {
                    if (previous == null) {
                        buckets[bucket] = current.next;
                    } else {
                        previous.next = current.next;
                    }
                    stripeSizes[stripe]--;
                    return true;
                }

                previous = current;
                current = current.next;
            }

            return false;
        }
    }

    public boolean contains(Object value) {
        int bucket = bucketIndex(value);
        int stripe = bucket % STRIPE_COUNT;

        synchronized (locks[stripe]) {
            for (Node<E> node = buckets[bucket]; node != null; node = node.next) {
                if (valuesEqual(node.value, value)) {
                    return true;
                }
            }
            return false;
        }
    }

    public int size() {
        return sizeWithLocks(0, 0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        clearWithLocks(0);
    }

    public Object[] toArray() {
        return snapshotWithLocks(0);
    }

    private int sizeWithLocks(int stripe, int total) {
        if (stripe == STRIPE_COUNT) {
            return total;
        }

        synchronized (locks[stripe]) {
            return sizeWithLocks(stripe + 1, total + stripeSizes[stripe]);
        }
    }

    private void clearWithLocks(int stripe) {
        if (stripe == STRIPE_COUNT) {
            for (int i = 0; i < BUCKET_COUNT; i++) {
                buckets[i] = null;
            }
            for (int i = 0; i < STRIPE_COUNT; i++) {
                stripeSizes[i] = 0;
            }
            return;
        }

        synchronized (locks[stripe]) {
            clearWithLocks(stripe + 1);
        }
    }

    private Object[] snapshotWithLocks(int stripe) {
        if (stripe == STRIPE_COUNT) {
            int count = 0;
            for (int i = 0; i < STRIPE_COUNT; i++) {
                count += stripeSizes[i];
            }

            Object[] result = new Object[count];
            int position = 0;
            for (int i = 0; i < BUCKET_COUNT; i++) {
                for (Node<E> node = buckets[i]; node != null; node = node.next) {
                    result[position++] = node.value;
                }
            }
            return result;
        }

        synchronized (locks[stripe]) {
            return snapshotWithLocks(stripe + 1);
        }
    }

    private static int bucketIndex(Object value) {
        int hash = value == null ? 0 : value.hashCode();
        hash ^= hash >>> 16;
        return hash & (BUCKET_COUNT - 1);
    }

    private static boolean valuesEqual(Object first, Object second) {
        return first == second || (first != null && first.equals(second));
    }
}

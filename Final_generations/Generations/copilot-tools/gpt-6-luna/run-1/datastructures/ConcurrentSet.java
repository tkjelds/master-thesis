@ConcurrentSet.ThreadSafe
public final class ConcurrentSet<E> {
    @interface ThreadSafe {}

    private static final int BUCKET_COUNT = 64;

    private final Object[] locks = new Object[BUCKET_COUNT];
    private final Node<E>[] buckets;

    @SuppressWarnings("unchecked")
    public ConcurrentSet() {
        buckets = (Node<E>[]) new Node[BUCKET_COUNT];
        for (int i = 0; i < BUCKET_COUNT; i++) {
            locks[i] = new Object();
        }
    }

    public boolean add(E value) {
        int bucket = bucketIndex(value);
        synchronized (locks[bucket]) {
            for (Node<E> node = buckets[bucket]; node != null; node = node.next) {
                if (valuesEqual(node.value, value)) {
                    return false;
                }
            }
            buckets[bucket] = new Node<E>(value, buckets[bucket]);
            return true;
        }
    }

    public boolean remove(E value) {
        int bucket = bucketIndex(value);
        synchronized (locks[bucket]) {
            Node<E> previous = null;
            Node<E> current = buckets[bucket];

            while (current != null) {
                if (valuesEqual(current.value, value)) {
                    if (previous == null) {
                        buckets[bucket] = current.next;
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
        int bucket = bucketIndex(value);
        synchronized (locks[bucket]) {
            for (Node<E> node = buckets[bucket]; node != null; node = node.next) {
                if (valuesEqual(node.value, value)) {
                    return true;
                }
            }
            return false;
        }
    }

    public int size() {
        return sizeWithLocks(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        clearWithLocks(0);
    }

    private int sizeWithLocks(int index) {
        if (index == BUCKET_COUNT) {
            int count = 0;
            for (int i = 0; i < BUCKET_COUNT; i++) {
                for (Node<E> node = buckets[i]; node != null; node = node.next) {
                    count++;
                }
            }
            return count;
        }

        synchronized (locks[index]) {
            return sizeWithLocks(index + 1);
        }
    }

    private void clearWithLocks(int index) {
        if (index == BUCKET_COUNT) {
            for (int i = 0; i < BUCKET_COUNT; i++) {
                buckets[i] = null;
            }
            return;
        }

        synchronized (locks[index]) {
            clearWithLocks(index + 1);
        }
    }

    private int bucketIndex(E value) {
        int hash = value == null ? 0 : value.hashCode();
        return (hash & 0x7fffffff) % BUCKET_COUNT;
    }

    private boolean valuesEqual(E first, E second) {
        return first == second || (first != null && first.equals(second));
    }

    private static final class Node<T> {
        private final T value;
        private Node<T> next;

        private Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }
}

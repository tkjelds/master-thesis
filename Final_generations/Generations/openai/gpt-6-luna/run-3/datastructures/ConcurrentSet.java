@ConcurrentSet.ThreadSafe
public final class ConcurrentSet<E> {
    @interface ThreadSafe {}

    private static final int DEFAULT_BUCKET_COUNT = 64;

    private static final class Node<T> {
        final T value;
        final int hash;
        Node<T> next;

        Node(T value, int hash, Node<T> next) {
            this.value = value;
            this.hash = hash;
            this.next = next;
        }
    }

    private final Object[] locks;
    private final Node<E>[] buckets;

    public ConcurrentSet() {
        this(DEFAULT_BUCKET_COUNT);
    }

    @SuppressWarnings("unchecked")
    public ConcurrentSet(int bucketCount) {
        if (bucketCount <= 0) {
            throw new IllegalArgumentException("bucketCount must be positive");
        }

        locks = new Object[bucketCount];
        buckets = (Node<E>[]) new Node<?>[bucketCount];

        for (int i = 0; i < bucketCount; i++) {
            locks[i] = new Object();
        }
    }

    public boolean add(E value) {
        requireNonNull(value);
        int hash = value.hashCode();
        int index = bucketIndex(hash);

        synchronized (locks[index]) {
            for (Node<E> node = buckets[index]; node != null; node = node.next) {
                if (node.hash == hash && value.equals(node.value)) {
                    return false;
                }
            }

            buckets[index] = new Node<E>(value, hash, buckets[index]);
            return true;
        }
    }

    public boolean remove(E value) {
        requireNonNull(value);
        int hash = value.hashCode();
        int index = bucketIndex(hash);

        synchronized (locks[index]) {
            Node<E> previous = null;
            Node<E> current = buckets[index];

            while (current != null) {
                if (current.hash == hash && value.equals(current.value)) {
                    if (previous == null) {
                        buckets[index] = current.next;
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
        requireNonNull(value);
        int hash = value.hashCode();
        int index = bucketIndex(hash);

        synchronized (locks[index]) {
            for (Node<E> node = buckets[index]; node != null; node = node.next) {
                if (node.hash == hash && value.equals(node.value)) {
                    return true;
                }
            }
            return false;
        }
    }

    public int size() {
        return sizeUnderLocks(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        clearUnderLocks(0);
    }

    private int sizeUnderLocks(int index) {
        if (index == locks.length) {
            int count = 0;
            for (Node<E> bucket : buckets) {
                for (Node<E> node = bucket; node != null; node = node.next) {
                    count++;
                }
            }
            return count;
        }

        synchronized (locks[index]) {
            return sizeUnderLocks(index + 1);
        }
    }

    private void clearUnderLocks(int index) {
        if (index == locks.length) {
            for (int i = 0; i < buckets.length; i++) {
                buckets[i] = null;
            }
            return;
        }

        synchronized (locks[index]) {
            clearUnderLocks(index + 1);
        }
    }

    private int bucketIndex(int hash) {
        int index = hash % buckets.length;
        return index < 0 ? index + buckets.length : index;
    }

    private void requireNonNull(E value) {
        if (value == null) {
            throw new IllegalArgumentException("null elements are not supported");
        }
    }
}

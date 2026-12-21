@ConcurrentCollection.ThreadSafe
public final class ConcurrentCollection<E> {
    @interface ThreadSafe {}

    private static final int BUCKET_COUNT = 64;

    private static final class Node<T> {
        final T value;
        Node<T> next;

        Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }

    private final class Bucket {
        Node<E> head;
    }

    private final Object[] buckets = new Object[BUCKET_COUNT];

    public ConcurrentCollection() {
        for (int i = 0; i < BUCKET_COUNT; i++) {
            buckets[i] = new Bucket();
        }
    }

    public boolean add(E value) {
        requireNonNull(value);
        Bucket bucket = bucketFor(value);
        synchronized (bucket) {
            for (Node<E> node = bucket.head; node != null; node = node.next) {
                if (node.value.equals(value)) {
                    return false;
                }
            }
            bucket.head = new Node<E>(value, bucket.head);
            return true;
        }
    }

    public boolean remove(E value) {
        requireNonNull(value);
        Bucket bucket = bucketFor(value);
        synchronized (bucket) {
            Node<E> previous = null;
            Node<E> current = bucket.head;
            while (current != null) {
                if (current.value.equals(value)) {
                    if (previous == null) {
                        bucket.head = current.next;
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
        Bucket bucket = bucketFor(value);
        synchronized (bucket) {
            for (Node<E> node = bucket.head; node != null; node = node.next) {
                if (node.value.equals(value)) {
                    return true;
                }
            }
            return false;
        }
    }

    public int size() {
        return snapshot().length;
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public Object[] snapshot() {
        return snapshotWithLocks(0);
    }

    public void clear() {
        clearWithLocks(0);
    }

    private Object[] snapshotWithLocks(int index) {
        if (index == BUCKET_COUNT) {
            int count = 0;
            for (int i = 0; i < BUCKET_COUNT; i++) {
                for (Node<E> node = bucketAt(i).head; node != null; node = node.next) {
                    count++;
                }
            }

            Object[] result = new Object[count];
            int position = 0;
            for (int i = 0; i < BUCKET_COUNT; i++) {
                for (Node<E> node = bucketAt(i).head; node != null; node = node.next) {
                    result[position++] = node.value;
                }
            }
            return result;
        }

        synchronized (buckets[index]) {
            return snapshotWithLocks(index + 1);
        }
    }

    private void clearWithLocks(int index) {
        if (index == BUCKET_COUNT) {
            for (int i = 0; i < BUCKET_COUNT; i++) {
                bucketAt(i).head = null;
            }
            return;
        }

        synchronized (buckets[index]) {
            clearWithLocks(index + 1);
        }
    }

    private Bucket bucketFor(Object value) {
        int hash = value.hashCode();
        hash ^= hash >>> 16;
        return bucketAt(hash & (BUCKET_COUNT - 1));
    }

    private Bucket bucketAt(int index) {
        return (Bucket) buckets[index];
    }

    private void requireNonNull(Object value) {
        if (value == null) {
            throw new IllegalArgumentException("null values are not supported");
        }
    }
}

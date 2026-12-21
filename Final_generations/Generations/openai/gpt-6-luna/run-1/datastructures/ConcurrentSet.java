@ConcurrentSet.ThreadSafe
public final class ConcurrentSet<E> {
    @interface ThreadSafe {}

    private static final int BUCKET_COUNT = 256;

    private static final class Node<T> {
        final T value;
        Node<T> next;

        Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }

    private static final class Bucket<T> {
        final Object lock = new Object();
        Node<T> head;
    }

    private final Bucket<E>[] buckets;

    @SuppressWarnings("unchecked")
    public ConcurrentSet() {
        buckets = (Bucket<E>[]) new Bucket[BUCKET_COUNT];
        for (int i = 0; i < BUCKET_COUNT; i++) {
            buckets[i] = new Bucket<E>();
        }
    }

    public boolean add(E value) {
        requireNonNull(value);
        Bucket<E> bucket = bucketFor(value);
        synchronized (bucket.lock) {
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
        Bucket<E> bucket = bucketFor(value);
        synchronized (bucket.lock) {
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
        Bucket<E> bucket = bucketFor(value);
        synchronized (bucket.lock) {
            for (Node<E> node = bucket.head; node != null; node = node.next) {
                if (node.value.equals(value)) {
                    return true;
                }
            }
            return false;
        }
    }

    public int size() {
        return sizeWithAllBucketsLocked(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        clearWithAllBucketsLocked(0);
    }

    private int sizeWithAllBucketsLocked(int index) {
        if (index == buckets.length) {
            int count = 0;
            for (int i = 0; i < buckets.length; i++) {
                for (Node<E> node = buckets[i].head; node != null; node = node.next) {
                    count++;
                }
            }
            return count;
        }

        synchronized (buckets[index].lock) {
            return sizeWithAllBucketsLocked(index + 1);
        }
    }

    private void clearWithAllBucketsLocked(int index) {
        if (index == buckets.length) {
            for (int i = 0; i < buckets.length; i++) {
                buckets[i].head = null;
            }
            return;
        }

        synchronized (buckets[index].lock) {
            clearWithAllBucketsLocked(index + 1);
        }
    }

    private Bucket<E> bucketFor(E value) {
        int hash = value.hashCode();
        hash ^= hash >>> 16;
        return buckets[hash & (BUCKET_COUNT - 1)];
    }

    private void requireNonNull(E value) {
        if (value == null) {
            throw new NullPointerException("null elements are not supported");
        }
    }
}

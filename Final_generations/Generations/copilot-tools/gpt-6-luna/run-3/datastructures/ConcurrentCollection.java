@ConcurrentCollection.ThreadSafe
public final class ConcurrentCollection<E> {
    @interface ThreadSafe {}

    private static final int DEFAULT_BUCKET_COUNT = 64;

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

    public ConcurrentCollection() {
        this(DEFAULT_BUCKET_COUNT);
    }

    @SuppressWarnings("unchecked")
    public ConcurrentCollection(int bucketCount) {
        if (bucketCount <= 0) {
            throw new IllegalArgumentException("bucketCount must be positive");
        }

        buckets = (Bucket<E>[]) new Bucket<?>[bucketCount];
        for (int i = 0; i < bucketCount; i++) {
            buckets[i] = new Bucket<E>();
        }
    }

    public boolean add(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        int index = bucketIndex(value);
        Bucket<E> bucket = buckets[index];
        synchronized (bucket.lock) {
            bucket.head = new Node<E>(value, bucket.head);
        }
        return true;
    }

    public boolean remove(Object value) {
        if (value == null) {
            return false;
        }

        int index = bucketIndex(value);
        Bucket<E> bucket = buckets[index];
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
        }
        return false;
    }

    public boolean contains(Object value) {
        if (value == null) {
            return false;
        }

        int index = bucketIndex(value);
        Bucket<E> bucket = buckets[index];
        synchronized (bucket.lock) {
            for (Node<E> current = bucket.head; current != null; current = current.next) {
                if (current.value.equals(value)) {
                    return true;
                }
            }
        }
        return false;
    }

    public int size() {
        return countBuckets(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public Object[] toArray() {
        return snapshotBuckets(0);
    }

    private int bucketIndex(Object value) {
        return (value.hashCode() & 0x7fffffff) % buckets.length;
    }

    private int countBuckets(int index) {
        if (index == buckets.length) {
            int count = 0;
            for (Bucket<E> bucket : buckets) {
                for (Node<E> current = bucket.head; current != null; current = current.next) {
                    count++;
                }
            }
            return count;
        }

        synchronized (buckets[index].lock) {
            return countBuckets(index + 1);
        }
    }

    private Object[] snapshotBuckets(int index) {
        if (index == buckets.length) {
            int count = 0;
            for (Bucket<E> bucket : buckets) {
                for (Node<E> current = bucket.head; current != null; current = current.next) {
                    count++;
                }
            }

            Object[] result = new Object[count];
            int position = 0;
            for (Bucket<E> bucket : buckets) {
                for (Node<E> current = bucket.head; current != null; current = current.next) {
                    result[position++] = current.value;
                }
            }
            return result;
        }

        synchronized (buckets[index].lock) {
            return snapshotBuckets(index + 1);
        }
    }
}

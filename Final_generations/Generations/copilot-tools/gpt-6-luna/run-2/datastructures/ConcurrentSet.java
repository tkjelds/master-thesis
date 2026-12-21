@ConcurrentSet.ThreadSafe
public final class ConcurrentSet<E> {
    @interface ThreadSafe {}

    private static final int BUCKET_COUNT = 64;

    private final Bucket<E>[] buckets;

    @SuppressWarnings("unchecked")
    public ConcurrentSet() {
        buckets = (Bucket<E>[]) new Bucket<?>[BUCKET_COUNT];
        for (int i = 0; i < BUCKET_COUNT; i++) {
            buckets[i] = new Bucket<E>();
        }
    }

    public boolean add(E value) {
        Bucket<E> bucket = buckets[bucketIndex(value)];
        synchronized (bucket) {
            for (Node<E> node = bucket.head; node != null; node = node.next) {
                if (equal(value, node.value)) {
                    return false;
                }
            }
            bucket.head = new Node<E>(value, bucket.head);
            return true;
        }
    }

    public boolean remove(E value) {
        Bucket<E> bucket = buckets[bucketIndex(value)];
        synchronized (bucket) {
            Node<E> previous = null;
            Node<E> current = bucket.head;
            while (current != null) {
                if (equal(value, current.value)) {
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
        Bucket<E> bucket = buckets[bucketIndex(value)];
        synchronized (bucket) {
            for (Node<E> node = bucket.head; node != null; node = node.next) {
                if (equal(value, node.value)) {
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
            int total = 0;
            for (int i = 0; i < BUCKET_COUNT; i++) {
                for (Node<E> node = buckets[i].head; node != null; node = node.next) {
                    total++;
                }
            }
            return total;
        }
        synchronized (buckets[index]) {
            return sizeWithLocks(index + 1);
        }
    }

    private void clearWithLocks(int index) {
        if (index == BUCKET_COUNT) {
            for (int i = 0; i < BUCKET_COUNT; i++) {
                buckets[i].head = null;
            }
            return;
        }
        synchronized (buckets[index]) {
            clearWithLocks(index + 1);
        }
    }

    private int bucketIndex(E value) {
        int hash = value == null ? 0 : value.hashCode();
        hash ^= hash >>> 16;
        return (hash & 0x7fffffff) % BUCKET_COUNT;
    }

    private boolean equal(E first, E second) {
        return first == second || (first != null && first.equals(second));
    }

    private static final class Bucket<T> {
        private Node<T> head;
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

@ConcurrentSet.ThreadSafe
public final class ConcurrentSet<E> {
    @interface ThreadSafe {}

    private static final int BUCKET_COUNT = 256;

    private static final class Node<E> {
        final E value;
        Node<E> next;

        Node(E value, Node<E> next) {
            this.value = value;
            this.next = next;
        }
    }

    private static final class Bucket<E> {
        Node<E> head;
    }

    private final Bucket<E>[] buckets;

    @SuppressWarnings("unchecked")
    public ConcurrentSet() {
        buckets = (Bucket<E>[]) new Bucket<?>[BUCKET_COUNT];
        for (int i = 0; i < BUCKET_COUNT; i++) {
            buckets[i] = new Bucket<E>();
        }
    }

    public boolean add(E value) {
        Bucket<E> bucket = buckets[indexFor(value)];
        synchronized (bucket) {
            for (Node<E> node = bucket.head; node != null; node = node.next) {
                if (equal(node.value, value)) {
                    return false;
                }
            }
            bucket.head = new Node<E>(value, bucket.head);
            return true;
        }
    }

    public boolean remove(E value) {
        Bucket<E> bucket = buckets[indexFor(value)];
        synchronized (bucket) {
            Node<E> previous = null;
            Node<E> current = bucket.head;
            while (current != null) {
                if (equal(current.value, value)) {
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
        Bucket<E> bucket = buckets[indexFor(value)];
        synchronized (bucket) {
            for (Node<E> node = bucket.head; node != null; node = node.next) {
                if (equal(node.value, value)) {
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
            for (Bucket<E> bucket : buckets) {
                for (Node<E> node = bucket.head; node != null; node = node.next) {
                    count++;
                }
            }

            Object[] result = new Object[count];
            int position = 0;
            for (Bucket<E> bucket : buckets) {
                for (Node<E> node = bucket.head; node != null; node = node.next) {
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
            for (Bucket<E> bucket : buckets) {
                bucket.head = null;
            }
            return;
        }

        synchronized (buckets[index]) {
            clearWithLocks(index + 1);
        }
    }

    private int indexFor(E value) {
        int hash = value == null ? 0 : value.hashCode();
        hash ^= hash >>> 16;
        return hash & (BUCKET_COUNT - 1);
    }

    private boolean equal(E first, E second) {
        return first == second || (first != null && first.equals(second));
    }
}

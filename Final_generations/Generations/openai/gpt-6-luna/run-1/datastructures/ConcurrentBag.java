@ConcurrentBag.ThreadSafe
public final class ConcurrentBag<E> {
    @interface ThreadSafe {}

    private static final int BUCKET_COUNT = 64;

    private static final class Node<T> {
        final T value;
        long occurrences;
        Node<T> next;

        Node(T value) {
            this.value = value;
            this.occurrences = 1L;
        }
    }

    private static final class Bucket<T> {
        final Object lock = new Object();
        Node<T> head;
    }

    private final Bucket<E>[] buckets;

    @SuppressWarnings("unchecked")
    public ConcurrentBag() {
        buckets = (Bucket<E>[]) new Bucket<?>[BUCKET_COUNT];
        for (int i = 0; i < buckets.length; i++) {
            buckets[i] = new Bucket<E>();
        }
    }

    /**
     * Adds one occurrence of value. Null values are supported.
     *
     * @return true after adding the occurrence
     */
    public boolean add(E value) {
        Bucket<E> bucket = buckets[bucketIndex(value)];
        synchronized (bucket.lock) {
            Node<E> node = bucket.head;
            while (node != null) {
                if (equalValues(node.value, value)) {
                    if (node.occurrences == Long.MAX_VALUE) {
                        throw new IllegalStateException("Occurrence count overflow");
                    }
                    node.occurrences++;
                    return true;
                }
                node = node.next;
            }

            Node<E> added = new Node<E>(value);
            added.next = bucket.head;
            bucket.head = added;
            return true;
        }
    }

    /**
     * Removes one occurrence of value, if present.
     *
     * @return true if an occurrence was removed
     */
    public boolean remove(E value) {
        Bucket<E> bucket = buckets[bucketIndex(value)];
        synchronized (bucket.lock) {
            Node<E> previous = null;
            Node<E> node = bucket.head;

            while (node != null) {
                if (equalValues(node.value, value)) {
                    if (node.occurrences > 1L) {
                        node.occurrences--;
                    } else if (previous == null) {
                        bucket.head = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    return true;
                }
                previous = node;
                node = node.next;
            }
            return false;
        }
    }

    public boolean contains(E value) {
        Bucket<E> bucket = buckets[bucketIndex(value)];
        synchronized (bucket.lock) {
            Node<E> node = bucket.head;
            while (node != null) {
                if (equalValues(node.value, value)) {
                    return true;
                }
                node = node.next;
            }
            return false;
        }
    }

    /**
     * Returns the number of occurrences of value.
     */
    public long count(E value) {
        Bucket<E> bucket = buckets[bucketIndex(value)];
        synchronized (bucket.lock) {
            Node<E> node = bucket.head;
            while (node != null) {
                if (equalValues(node.value, value)) {
                    return node.occurrences;
                }
                node = node.next;
            }
            return 0L;
        }
    }

    /**
     * Returns the total number of occurrences. All buckets are locked in a
     * fixed order so the result is an exact, linearizable snapshot.
     */
    public long size() {
        return sizeWithLocks(0);
    }

    public boolean isEmpty() {
        return size() == 0L;
    }

    /**
     * Returns a linearizable snapshot containing one array entry per
     * occurrence. The order of entries is unspecified.
     *
     * @throws IllegalStateException if the bag has more entries than an
     *         array can represent
     */
    public Object[] snapshot() {
        return snapshotWithLocks(0);
    }

    /**
     * Removes all occurrences. Buckets are locked in a fixed order.
     */
    public void clear() {
        clearWithLocks(0);
    }

    private int bucketIndex(E value) {
        int hash = value == null ? 0 : value.hashCode();
        hash ^= hash >>> 16;
        return (hash & 0x7fffffff) % buckets.length;
    }

    private boolean equalValues(E first, E second) {
        return first == null ? second == null : first.equals(second);
    }

    private long sizeWithLocks(int index) {
        Bucket<E> bucket = buckets[index];
        synchronized (bucket.lock) {
            if (index + 1 == buckets.length) {
                long total = 0L;
                for (int i = 0; i < buckets.length; i++) {
                    Node<E> node = buckets[i].head;
                    while (node != null) {
                        if (Long.MAX_VALUE - total < node.occurrences) {
                            throw new IllegalStateException("Bag size overflow");
                        }
                        total += node.occurrences;
                        node = node.next;
                    }
                }
                return total;
            }
            return sizeWithLocks(index + 1);
        }
    }

    private Object[] snapshotWithLocks(int index) {
        Bucket<E> bucket = buckets[index];
        synchronized (bucket.lock) {
            if (index + 1 == buckets.length) {
                long total = 0L;
                for (int i = 0; i < buckets.length; i++) {
                    Node<E> node = buckets[i].head;
                    while (node != null) {
                        if (Long.MAX_VALUE - total < node.occurrences) {
                            throw new IllegalStateException("Bag size overflow");
                        }
                        total += node.occurrences;
                        node = node.next;
                    }
                }

                if (total > Integer.MAX_VALUE) {
                    throw new IllegalStateException(
                            "Bag is too large to represent as an array");
                }

                Object[] result = new Object[(int) total];
                int position = 0;
                for (int i = 0; i < buckets.length; i++) {
                    Node<E> node = buckets[i].head;
                    while (node != null) {
                        for (long occurrence = 0L;
                             occurrence < node.occurrences;
                             occurrence++) {
                            result[position++] = node.value;
                        }
                        node = node.next;
                    }
                }
                return result;
            }
            return snapshotWithLocks(index + 1);
        }
    }

    private void clearWithLocks(int index) {
        Bucket<E> bucket = buckets[index];
        synchronized (bucket.lock) {
            if (index + 1 == buckets.length) {
                for (int i = 0; i < buckets.length; i++) {
                    buckets[i].head = null;
                }
                return;
            }
            clearWithLocks(index + 1);
        }
    }
}

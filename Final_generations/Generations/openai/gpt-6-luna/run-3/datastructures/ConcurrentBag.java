@ConcurrentBag.ThreadSafe
public class ConcurrentBag<E> {
    @interface ThreadSafe {}

    private static final int DEFAULT_BUCKET_COUNT = 64;

    private final Object[] locks;
    private final Node<E>[] buckets;
    private final int[] bucketSizes;

    private static final class Node<T> {
        final T item;
        Node<T> next;

        Node(T item, Node<T> next) {
            this.item = item;
            this.next = next;
        }
    }

    private interface Task<R> {
        R run();
    }

    public ConcurrentBag() {
        this(DEFAULT_BUCKET_COUNT);
    }

    @SuppressWarnings("unchecked")
    public ConcurrentBag(int bucketCount) {
        if (bucketCount <= 0) {
            throw new IllegalArgumentException("bucketCount must be positive");
        }

        locks = new Object[bucketCount];
        for (int i = 0; i < bucketCount; i++) {
            locks[i] = new Object();
        }

        buckets = (Node<E>[]) new Node<?>[bucketCount];
        bucketSizes = new int[bucketCount];
    }

    public void add(E item) {
        int index = bucketIndex(item);
        synchronized (locks[index]) {
            buckets[index] = new Node<E>(item, buckets[index]);
            bucketSizes[index]++;
        }
    }

    /**
     * Removes one occurrence of item, if present.
     *
     * @return true if an occurrence was removed
     */
    public boolean remove(E item) {
        int index = bucketIndex(item);
        synchronized (locks[index]) {
            Node<E> previous = null;
            Node<E> current = buckets[index];

            while (current != null) {
                if (itemsEqual(item, current.item)) {
                    if (previous == null) {
                        buckets[index] = current.next;
                    } else {
                        previous.next = current.next;
                    }
                    bucketSizes[index]--;
                    return true;
                }
                previous = current;
                current = current.next;
            }
            return false;
        }
    }

    public boolean contains(E item) {
        int index = bucketIndex(item);
        synchronized (locks[index]) {
            Node<E> current = buckets[index];
            while (current != null) {
                if (itemsEqual(item, current.item)) {
                    return true;
                }
                current = current.next;
            }
            return false;
        }
    }

    /**
     * Returns the number of occurrences in the bag.
     */
    public int size() {
        return withAllLocks(0, new Task<Integer>() {
            public Integer run() {
                int total = 0;
                for (int count : bucketSizes) {
                    total += count;
                }
                return total;
            }
        });
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Returns a point-in-time snapshot of the bag. The order of elements is
     * unspecified.
     */
    public Object[] toArray() {
        return withAllLocks(0, new Task<Object[]>() {
            public Object[] run() {
                int total = 0;
                for (int count : bucketSizes) {
                    total += count;
                }

                Object[] result = new Object[total];
                int position = 0;
                for (Node<E> bucket : buckets) {
                    Node<E> current = bucket;
                    while (current != null) {
                        result[position++] = current.item;
                        current = current.next;
                    }
                }
                return result;
            }
        });
    }

    /**
     * Removes all occurrences from the bag.
     */
    public void clear() {
        withAllLocks(0, new Task<Object>() {
            public Object run() {
                for (int i = 0; i < buckets.length; i++) {
                    buckets[i] = null;
                    bucketSizes[i] = 0;
                }
                return null;
            }
        });
    }

    private int bucketIndex(E item) {
        int hash = item == null ? 0 : item.hashCode();
        hash ^= hash >>> 16;
        return (hash & 0x7fffffff) % locks.length;
    }

    private boolean itemsEqual(E first, E second) {
        return first == null ? second == null : first.equals(second);
    }

    /*
     * Acquires all bucket locks in ascending order. Ordinary operations acquire
     * only one bucket lock, so they can proceed concurrently on different
     * buckets.
     */
    private <R> R withAllLocks(final int index, final Task<R> task) {
        if (index == locks.length) {
            return task.run();
        }
        synchronized (locks[index]) {
            return withAllLocks(index + 1, task);
        }
    }
}

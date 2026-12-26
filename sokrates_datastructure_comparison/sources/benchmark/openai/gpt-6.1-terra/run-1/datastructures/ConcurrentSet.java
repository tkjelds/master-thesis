/**
 * A thread-safe hash set with independently locked partitions.
 *
 * Null elements are supported. As with hash-based sets generally, an element's
 * hash code and equality must remain stable while it is in the set. Element
 * hashCode and equals implementations should not call back into this set.
 *
 * There is no fixed capacity and operations do not wait for space or elements.
 * Allocation can fail with OutOfMemoryError. Monitor acquisition may block.
 */
@ConcurrentSet.ThreadSafe
public class ConcurrentSet<E> {
    @interface ThreadSafe {}

    private static final int PARTITION_COUNT = 64;
    private static final int INITIAL_BUCKET_COUNT = 16;
    private static final int MAX_BUCKET_COUNT = 1 << 30;

    private static final int ACTION_SIZE = 0;
    private static final int ACTION_SNAPSHOT = 1;
    private static final int ACTION_CLEAR = 2;

    private static final class Node {
        final Object element;
        final int hash;
        Node next;

        Node(Object element, int hash, Node next) {
            this.element = element;
            this.hash = hash;
            this.next = next;
        }
    }

    private static final class Partition {
        Node[] buckets = new Node[INITIAL_BUCKET_COUNT];
        long count;
    }

    private final Partition[] partitions = new Partition[PARTITION_COUNT];

    public ConcurrentSet() {
        for (int i = 0; i < partitions.length; i++) {
            partitions[i] = new Partition();
        }
    }

    private static int hash(Object element) {
        int h = element == null ? 0 : element.hashCode();
        return h ^ (h >>> 16);
    }

    private static int partitionIndex(int hash) {
        return hash & (PARTITION_COUNT - 1);
    }

    private static int bucketIndex(int hash, int length) {
        int rotated = (hash >>> 6) | (hash << 26);
        return rotated & (length - 1);
    }

    private static boolean equal(Object a, Object b) {
        return a == b || (a != null && a.equals(b));
    }

    /**
     * Adds an element if it is absent.
     *
     * @return true if the set changed
     */
    public boolean add(E element) {
        int h = hash(element);
        Partition partition = partitions[partitionIndex(h)];

        synchronized (partition) {
            int index = bucketIndex(h, partition.buckets.length);
            for (Node node = partition.buckets[index]; node != null; node = node.next) {
                if (node.hash == h && equal(element, node.element)) {
                    return false;
                }
            }

            int length = partition.buckets.length;
            if (length < MAX_BUCKET_COUNT
                    && partition.count + 1 > length - (length >>> 2)) {
                resize(partition);
                index = bucketIndex(h, partition.buckets.length);
            }

            partition.buckets[index] = new Node(element, h, partition.buckets[index]);
            partition.count++;
            return true;
        }
    }

    /**
     * Removes an element if present.
     *
     * @return true if the set changed
     */
    public boolean remove(Object element) {
        int h = hash(element);
        Partition partition = partitions[partitionIndex(h)];

        synchronized (partition) {
            int index = bucketIndex(h, partition.buckets.length);
            Node previous = null;
            Node node = partition.buckets[index];

            while (node != null) {
                if (node.hash == h && equal(element, node.element)) {
                    if (previous == null) {
                        partition.buckets[index] = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    partition.count--;
                    return true;
                }
                previous = node;
                node = node.next;
            }
            return false;
        }
    }

    /** Returns whether the element is present. */
    public boolean contains(Object element) {
        int h = hash(element);
        Partition partition = partitions[partitionIndex(h)];

        synchronized (partition) {
            int index = bucketIndex(h, partition.buckets.length);
            for (Node node = partition.buckets[index]; node != null; node = node.next) {
                if (node.hash == h && equal(element, node.element)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Returns the number of elements, capped at Integer.MAX_VALUE.
     * The result reflects a single instant during this call.
     */
    public int size() {
        return ((Integer) withAllPartitionsLocked(0, ACTION_SIZE)).intValue();
    }

    /** Returns whether the set is empty at a single instant during this call. */
    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Returns an unordered, independent array of the elements present at a
     * single instant during this call. The elements themselves are not copied.
     *
     * @throws OutOfMemoryError if the snapshot cannot fit in an array
     */
    public Object[] snapshot() {
        return (Object[]) withAllPartitionsLocked(0, ACTION_SNAPSHOT);
    }

    /** Equivalent to snapshot(). */
    public Object[] toArray() {
        return snapshot();
    }

    /** Atomically removes all elements. */
    public void clear() {
        withAllPartitionsLocked(0, ACTION_CLEAR);
    }

    private static void resize(Partition partition) {
        Node[] oldBuckets = partition.buckets;
        Node[] newBuckets = new Node[oldBuckets.length << 1];

        for (int i = 0; i < oldBuckets.length; i++) {
            Node node = oldBuckets[i];
            while (node != null) {
                Node next = node.next;
                int index = bucketIndex(node.hash, newBuckets.length);
                node.next = newBuckets[index];
                newBuckets[index] = node;
                node = next;
            }
        }
        partition.buckets = newBuckets;
    }

    /*
     * Acquiring partitions in a fixed order provides an atomic view for
     * aggregate operations without imposing a global lock on ordinary calls.
     */
    private Object withAllPartitionsLocked(int index, int action) {
        if (index < partitions.length) {
            synchronized (partitions[index]) {
                return withAllPartitionsLocked(index + 1, action);
            }
        }

        if (action == ACTION_CLEAR) {
            for (int i = 0; i < partitions.length; i++) {
                Partition partition = partitions[i];
                for (int j = 0; j < partition.buckets.length; j++) {
                    partition.buckets[j] = null;
                }
                partition.count = 0;
            }
            return null;
        }

        long total = 0;
        for (int i = 0; i < partitions.length; i++) {
            total += partitions[i].count;
        }

        if (action == ACTION_SIZE) {
            return Integer.valueOf(
                    total > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total);
        }

        if (total > Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Set is too large for an array snapshot");
        }

        Object[] result = new Object[(int) total];
        int position = 0;
        for (int i = 0; i < partitions.length; i++) {
            Node[] buckets = partitions[i].buckets;
            for (int j = 0; j < buckets.length; j++) {
                for (Node node = buckets[j]; node != null; node = node.next) {
                    result[position++] = node.element;
                }
            }
        }
        return result;
    }
}

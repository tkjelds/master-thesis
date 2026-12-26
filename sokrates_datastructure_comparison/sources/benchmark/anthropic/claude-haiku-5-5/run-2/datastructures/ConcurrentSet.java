@ConcurrentSet.ThreadSafe
public final class ConcurrentSet<T> {
    @interface ThreadSafe {}


    private static final int DEFAULT_BUCKET_COUNT = 64;

    private final Bucket<T>[] buckets;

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

    /**
     * Each bucket is a lock stripe. Its monitor guards the bucket's chain
     * and element count. Node fields are only touched while holding the
     * bucket monitor, so the monitor also provides visibility.
     */
    private static final class Bucket<T> {
        Node<T> head;
        int count;
    }

    public ConcurrentSet() {
        this(DEFAULT_BUCKET_COUNT);
    }

    @SuppressWarnings("unchecked")
    public ConcurrentSet(int bucketCount) {
        if (bucketCount <= 0) {
            throw new IllegalArgumentException("bucketCount must be positive");
        }
        this.buckets = (Bucket<T>[]) new Bucket[bucketCount];
        for (int i = 0; i < bucketCount; i++) {
            buckets[i] = new Bucket<T>();
        }
    }

    /**
     * Adds the element if not already present.
     * Never blocks on capacity (the set is unbounded); only the bucket
     * monitor is held, for the duration of a short chain scan.
     *
     * @return true if the element was added, false if already present
     * @throws NullPointerException if element is null
     */
    public boolean add(T element) {
        if (element == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        int h = hash(element);
        Bucket<T> b = buckets[indexFor(h)];
        synchronized (b) {
            for (Node<T> n = b.head; n != null; n = n.next) {
                if (n.hash == h && element.equals(n.value)) {
                    return false;
                }
            }
            b.head = new Node<T>(element, h, b.head);
            b.count++;
            return true;
        }
    }

    /**
     * Removes the element if present.
     *
     * @return true if the element was removed, false if it was not present
     * @throws NullPointerException if element is null
     */
    public boolean remove(T element) {
        if (element == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        int h = hash(element);
        Bucket<T> b = buckets[indexFor(h)];
        synchronized (b) {
            Node<T> prev = null;
            for (Node<T> n = b.head; n != null; prev = n, n = n.next) {
                if (n.hash == h && element.equals(n.value)) {
                    if (prev == null) {
                        b.head = n.next;
                    } else {
                        prev.next = n.next;
                    }
                    n.next = null;
                    b.count--;
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Tests membership.
     *
     * @throws NullPointerException if element is null
     */
    public boolean contains(T element) {
        if (element == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        int h = hash(element);
        Bucket<T> b = buckets[indexFor(h)];
        synchronized (b) {
            for (Node<T> n = b.head; n != null; n = n.next) {
                if (n.hash == h && element.equals(n.value)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Returns the number of elements as a consistent snapshot.
     * All bucket monitors are acquired in ascending index order, which
     * prevents deadlock because every other operation holds at most one
     * bucket monitor at a time.
     */
    public int size() {
        return sumCountsFrom(0);
    }

    /**
     * Returns true if the set currently contains no elements (consistent snapshot).
     */
    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Removes all elements atomically with respect to size() snapshots.
     * Acquires all bucket monitors in ascending index order.
     */
    public void clear() {
        clearFrom(0);
    }

    // ---- helpers -------------------------------------------------------

    private int sumCountsFrom(int i) {
        if (i == buckets.length) {
            return 0;
        }
        Bucket<T> b = buckets[i];
        synchronized (b) {
            return b.count + sumCountsFrom(i + 1);
        }
    }

    private void clearFrom(int i) {
        if (i == buckets.length) {
            return;
        }
        Bucket<T> b = buckets[i];
        synchronized (b) {
            b.head = null;
            b.count = 0;
            clearFrom(i + 1);
        }
    }

    private int hash(Object o) {
        int h = o.hashCode();
        return h ^ (h >>> 16);
    }

    private int indexFor(int hash) {
        return (hash & 0x7fffffff) % buckets.length;
    }
}

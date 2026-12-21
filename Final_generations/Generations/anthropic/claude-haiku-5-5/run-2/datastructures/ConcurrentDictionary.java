@ConcurrentDictionary.ThreadSafe
public final class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}


    private static final int SEGMENT_BITS = 4;
    private static final int SEGMENT_COUNT = 1 << SEGMENT_BITS;
    private static final int SEGMENT_MASK = SEGMENT_COUNT - 1;
    private static final int INITIAL_BUCKETS_PER_SEGMENT = 8;

    private static final class Node<K, V> {
        final int hash;
        final K key;
        V value;
        Node<K, V> next;

        Node(int hash, K key, V value, Node<K, V> next) {
            this.hash = hash;
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    private static final class Segment<K, V> {
        final Object lock = new Object();
        Node<K, V>[] table;
        int count;

        @SuppressWarnings("unchecked")
        Segment(int buckets) {
            this.table = (Node<K, V>[]) new Node[buckets];
            this.count = 0;
        }
    }

    private final Segment<K, V>[] segments;

    /*
     * Concurrency design:
     *  - The key space is striped over SEGMENT_COUNT independent segments. Each segment
     *    has its own monitor, its own bucket table and its own element count.
     *  - Single-key operations (put, get, containsKey, remove, awaitKey) acquire only the
     *    monitor of the one segment that owns the key, so operations on different
     *    segments proceed in parallel.
     *  - Whole-dictionary operations (size, isEmpty, clear) acquire all segment monitors
     *    in ascending index order (nested synchronized blocks). Because ordinary operations
     *    never hold more than one segment monitor at a time, lock ordering is consistent
     *    and deadlock is impossible. This yields a linearizable snapshot for size().
     *
     * Policy:
     *  - The dictionary is unbounded, so put never blocks because of capacity.
     *  - get, containsKey, remove and put never block; they return immediately.
     *  - null keys and null values are rejected with NullPointerException.
     *  - awaitKey(key) blocks (wait/notifyAll on the owning segment monitor) until the key
     *    is present, then returns its value. It throws InterruptedException if interrupted.
     *    Waits are guarded by while loops to tolerate spurious wakeups.
     */
    @SuppressWarnings("unchecked")
    public ConcurrentDictionary() {
        this.segments = (Segment<K, V>[]) new Segment[SEGMENT_COUNT];
        for (int i = 0; i < SEGMENT_COUNT; i++) {
            segments[i] = new Segment<K, V>(INITIAL_BUCKETS_PER_SEGMENT);
        }
    }

    /** Inserts or replaces the mapping. Returns the previous value, or null if none existed. */
    public V put(K key, V value) {
        checkNotNull(key, value);
        int h = spread(key.hashCode());
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg.lock) {
            Node<K, V> existing = findLocked(seg, h, key);
            if (existing != null) {
                V old = existing.value;
                existing.value = value;
                return old;
            }
            int idx = indexFor(h, seg.table.length);
            seg.table[idx] = new Node<K, V>(h, key, value, seg.table[idx]);
            seg.count++;
            if (seg.count > seg.table.length * 3 / 4) {
                resizeLocked(seg);
            }
            seg.lock.notifyAll();
            return null;
        }
    }

    /** Returns the value mapped to key, or null if absent. */
    public V get(K key) {
        checkNotNull(key);
        int h = spread(key.hashCode());
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg.lock) {
            Node<K, V> n = findLocked(seg, h, key);
            return n == null ? null : n.value;
        }
    }

    /** Returns true if the key is present. */
    public boolean containsKey(K key) {
        checkNotNull(key);
        int h = spread(key.hashCode());
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg.lock) {
            return findLocked(seg, h, key) != null;
        }
    }

    /** Removes the mapping for key. Returns the removed value, or null if absent. */
    public V remove(K key) {
        checkNotNull(key);
        int h = spread(key.hashCode());
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg.lock) {
            int idx = indexFor(h, seg.table.length);
            Node<K, V> prev = null;
            Node<K, V> n = seg.table[idx];
            while (n != null) {
                if (n.hash == h && n.key.equals(key)) {
                    if (prev == null) {
                        seg.table[idx] = n.next;
                    } else {
                        prev.next = n.next;
                    }
                    n.next = null;
                    seg.count--;
                    return n.value;
                }
                prev = n;
                n = n.next;
            }
            return null;
        }
    }

    /**
     * Blocks until key is present in the dictionary and returns its value.
     * Waiters are woken by notifyAll when a new key is inserted into the owning segment.
     */
    public V awaitKey(K key) throws InterruptedException {
        checkNotNull(key);
        int h = spread(key.hashCode());
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg.lock) {
            while (true) {
                Node<K, V> n = findLocked(seg, h, key);
                if (n != null) {
                    return n.value;
                }
                seg.lock.wait();
            }
        }
    }

    /** Returns the number of mappings. The count is a consistent snapshot across all segments. */
    public int size() {
        return sizeLocked(0);
    }

    /** Returns true if the dictionary has no mappings (consistent snapshot). */
    public boolean isEmpty() {
        return size() == 0;
    }

    /** Removes all mappings. Atomic with respect to all other operations. */
    public void clear() {
        clearLocked(0);
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private int sizeLocked(int i) {
        if (i == SEGMENT_COUNT) {
            return 0;
        }
        Segment<K, V> seg = segments[i];
        synchronized (seg.lock) {
            return seg.count + sizeLocked(i + 1);
        }
    }

    private void clearLocked(int i) {
        if (i == SEGMENT_COUNT) {
            return;
        }
        Segment<K, V> seg = segments[i];
        synchronized (seg.lock) {
            clearSegmentLocked(seg);
            clearLocked(i + 1);
        }
    }

    @SuppressWarnings("unchecked")
    private void clearSegmentLocked(Segment<K, V> seg) {
        seg.table = (Node<K, V>[]) new Node[INITIAL_BUCKETS_PER_SEGMENT];
        seg.count = 0;
    }

    private static <K, V> Node<K, V> findLocked(Segment<K, V> seg, int h, Object key) {
        Node<K, V> n = seg.table[indexFor(h, seg.table.length)];
        while (n != null) {
            if (n.hash == h && n.key.equals(key)) {
                return n;
            }
            n = n.next;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static <K, V> void resizeLocked(Segment<K, V> seg) {
        Node<K, V>[] oldTable = seg.table;
        Node<K, V>[] newTable = (Node<K, V>[]) new Node[oldTable.length * 2];
        for (int i = 0; i < oldTable.length; i++) {
            Node<K, V> n = oldTable[i];
            while (n != null) {
                Node<K, V> next = n.next;
                int idx = indexFor(n.hash, newTable.length);
                n.next = newTable[idx];
                newTable[idx] = n;
                n = next;
            }
        }
        seg.table = newTable;
    }

    private Segment<K, V> segmentFor(int h) {
        return segments[h & SEGMENT_MASK];
    }

    private static int spread(int h) {
        return h ^ (h >>> 16);
    }

    private static int indexFor(int h, int tableLength) {
        return (h >>> SEGMENT_BITS) & (tableLength - 1);
    }

    private static void checkNotNull(Object key) {
        if (key == null) {
            throw new NullPointerException("key must not be null");
        }
    }

    private static void checkNotNull(Object key, Object value) {
        checkNotNull(key);
        if (value == null) {
            throw new NullPointerException("value must not be null");
        }
    }
}

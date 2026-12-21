/**
 * A thread-safe hash map using lock striping.
 *
 * Concurrency policy:
 * - The key space is partitioned into SEGMENT_COUNT independent segments.
 *   Each segment owns its own bucket table, element count and resize state,
 *   guarded by its own intrinsic monitor. Operations on different segments
 *   proceed in parallel; there is no single global lock.
 * - get, containsKey, put, putIfAbsent and remove each acquire exactly one
 *   segment monitor for their whole duration, so each is atomic and
 *   linearizable at the point where that monitor is held.
 * - size() and clear() need a consistent view across all segments. They
 *   acquire all segment monitors in ascending index order (a fixed lock order,
 *   so no deadlock is possible) and hold them while reading or resetting.
 *   Each such call is therefore an atomic snapshot of the whole map.
 * - The map is unbounded, so no operation ever has to wait for a condition.
 *   The only waiting is for a segment monitor, which is entered with the
 *   built-in synchronized block; no busy-waiting or sleeping is used.
 * - Null keys and null values are rejected with NullPointerException.
 */
@ConcurrentMap.ThreadSafe
public class ConcurrentMap<K, V> {
    @interface ThreadSafe {}


    private static final int SEGMENT_BITS = 4;
    private static final int SEGMENT_COUNT = 1 << SEGMENT_BITS;
    private static final int SEGMENT_MASK = SEGMENT_COUNT - 1;
    private static final int INITIAL_BUCKETS = 8;

    private final Segment<K, V>[] segments;

    @SuppressWarnings("unchecked")
    public ConcurrentMap() {
        segments = (Segment<K, V>[]) new Segment[SEGMENT_COUNT];
        for (int i = 0; i < SEGMENT_COUNT; i++) {
            segments[i] = new Segment<K, V>(INITIAL_BUCKETS);
        }
    }

    /**
     * Returns the value mapped to key, or null if there is no mapping.
     */
    public V get(K key) {
        checkKey(key);
        int h = spread(key);
        Segment<K, V> s = segmentFor(h);
        synchronized (s) {
            Node<K, V> n = s.find(h, key);
            return (n == null) ? null : n.value;
        }
    }

    /**
     * Returns true if the map contains a mapping for key.
     */
    public boolean containsKey(K key) {
        checkKey(key);
        int h = spread(key);
        Segment<K, V> s = segmentFor(h);
        synchronized (s) {
            return s.find(h, key) != null;
        }
    }

    /**
     * Associates value with key. Returns the previous value, or null if none.
     */
    public V put(K key, V value) {
        checkKey(key);
        checkValue(value);
        int h = spread(key);
        Segment<K, V> s = segmentFor(h);
        synchronized (s) {
            return s.put(h, key, value, false);
        }
    }

    /**
     * Associates value with key only if no mapping currently exists.
     * Returns the existing value if present (mapping unchanged), or null if
     * the new mapping was inserted.
     */
    public V putIfAbsent(K key, V value) {
        checkKey(key);
        checkValue(value);
        int h = spread(key);
        Segment<K, V> s = segmentFor(h);
        synchronized (s) {
            return s.put(h, key, value, true);
        }
    }

    /**
     * Removes the mapping for key. Returns the removed value, or null if none.
     */
    public V remove(K key) {
        checkKey(key);
        int h = spread(key);
        Segment<K, V> s = segmentFor(h);
        synchronized (s) {
            Node<K, V> removed = s.remove(h, key);
            return (removed == null) ? null : removed.value;
        }
    }

    /**
     * Returns the number of mappings. The result is an atomic snapshot
     * across all segments.
     */
    public int size() {
        return sizeLocked(0);
    }

    /**
     * Returns true if the map has no mappings (atomic snapshot).
     */
    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Removes all mappings atomically across all segments.
     */
    public void clear() {
        clearLocked(0);
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    /**
     * Acquires segment monitors from index i upward (ascending order) and
     * returns the sum of their counts while all of them are held.
     */
    private int sizeLocked(int i) {
        if (i == SEGMENT_COUNT) {
            return 0;
        }
        synchronized (segments[i]) {
            return segments[i].count + sizeLocked(i + 1);
        }
    }

    /**
     * Acquires segment monitors from index i upward (ascending order) and
     * resets each segment while all of them are held.
     */
    private void clearLocked(int i) {
        if (i == SEGMENT_COUNT) {
            return;
        }
        synchronized (segments[i]) {
            segments[i].clear();
            clearLocked(i + 1);
        }
    }

    private static int spread(Object key) {
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    private Segment<K, V> segmentFor(int h) {
        return segments[h & SEGMENT_MASK];
    }

    private static void checkKey(Object key) {
        if (key == null) {
            throw new NullPointerException("key must not be null");
        }
    }

    private static void checkValue(Object value) {
        if (value == null) {
            throw new NullPointerException("value must not be null");
        }
    }

    // ---------------------------------------------------------------------
    // Internal node and segment types. A Segment is only accessed while
    // its own monitor is held.
    // ---------------------------------------------------------------------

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
        Node<K, V>[] table;
        int count;
        int threshold;

        @SuppressWarnings("unchecked")
        Segment(int capacity) {
            table = (Node<K, V>[]) new Node[capacity];
            threshold = capacity * 3 / 4;
        }

        private static int indexFor(int h, int length) {
            return (h >>> SEGMENT_BITS) & (length - 1);
        }

        /** Caller must hold this segment's monitor. */
        Node<K, V> find(int h, Object key) {
            int idx = indexFor(h, table.length);
            for (Node<K, V> n = table[idx]; n != null; n = n.next) {
                if (n.hash == h && (n.key == key || n.key.equals(key))) {
                    return n;
                }
            }
            return null;
        }

        /**
         * Caller must hold this segment's monitor.
         * If a mapping exists: returns its old value; replaces it unless
         * onlyIfAbsent is true. If none exists: inserts and returns null.
         */
        V put(int h, K key, V value, boolean onlyIfAbsent) {
            Node<K, V> n = find(h, key);
            if (n != null) {
                V old = n.value;
                if (!onlyIfAbsent) {
                    n.value = value;
                }
                return old;
            }
            int idx = indexFor(h, table.length);
            table[idx] = new Node<K, V>(h, key, value, table[idx]);
            count++;
            if (count > threshold) {
                resize();
            }
            return null;
        }

        /** Caller must hold this segment's monitor. Returns removed node or null. */
        Node<K, V> remove(int h, Object key) {
            int idx = indexFor(h, table.length);
            Node<K, V> prev = null;
            for (Node<K, V> n = table[idx]; n != null; prev = n, n = n.next) {
                if (n.hash == h && (n.key == key || n.key.equals(key))) {
                    if (prev == null) {
                        table[idx] = n.next;
                    } else {
                        prev.next = n.next;
                    }
                    count--;
                    return n;
                }
            }
            return null;
        }

        /** Caller must hold this segment's monitor. */
        @SuppressWarnings("unchecked")
        void resize() {
            Node<K, V>[] oldTable = table;
            int newLength = oldTable.length * 2;
            Node<K, V>[] newTable = (Node<K, V>[]) new Node[newLength];
            for (int i = 0; i < oldTable.length; i++) {
                Node<K, V> n = oldTable[i];
                while (n != null) {
                    Node<K, V> next = n.next;
                    int idx = indexFor(n.hash, newLength);
                    n.next = newTable[idx];
                    newTable[idx] = n;
                    n = next;
                }
            }
            table = newTable;
            threshold = newLength * 3 / 4;
        }

        /** Caller must hold this segment's monitor. */
        @SuppressWarnings("unchecked")
        void clear() {
            table = (Node<K, V>[]) new Node[INITIAL_BUCKETS];
            threshold = INITIAL_BUCKETS * 3 / 4;
            count = 0;
        }
    }
}

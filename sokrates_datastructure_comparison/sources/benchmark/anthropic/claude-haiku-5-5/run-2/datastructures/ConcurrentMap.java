/**
 * A thread-safe, unbounded hash map implemented with lock striping.
 *
 * Concurrency design:
 * - The key space is partitioned into SEGMENT_COUNT independent segments. Each
 *   segment owns its own bucket table, its own entry count, and its own monitor.
 * - Every single-key operation (get, put, putIfAbsent, remove, containsKey,
 *   awaitValue) locks only the one segment that owns the key, so operations on
 *   keys in different segments proceed in parallel.
 * - size() takes the segment monitors in a fixed ascending order (a total
 *   order, so no deadlock is possible) and sums the counts while all of them
 *   are held. The result is therefore a consistent snapshot of the whole map.
 *
 * Blocking policy:
 * - The map is unbounded, so put never blocks for capacity reasons.
 * - get, containsKey, and remove never block on absent keys; they return null
 *   or false immediately.
 * - awaitValue(key) is the only operation that waits for a condition: it blocks
 *   until the key is present. Every insertion of a new key or update of an
 *   existing key calls notifyAll on the owning segment monitor. All waits are
 *   guarded by while loops and may throw InterruptedException.
 *
 * Null keys and null values are rejected with NullPointerException.
 */
@ConcurrentMap.ThreadSafe
public final class ConcurrentMap<K, V> {
    @interface ThreadSafe {}


    private static final int SEGMENT_BITS = 4;
    private static final int SEGMENT_COUNT = 1 << SEGMENT_BITS;
    private static final int SEGMENT_SHIFT = 32 - SEGMENT_BITS;
    private static final int INITIAL_BUCKETS_PER_SEGMENT = 16;
    private static final int MAXIMUM_BUCKETS_PER_SEGMENT = 1 << 28;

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

        @SuppressWarnings("unchecked")
        Segment(int buckets) {
            this.table = (Node<K, V>[]) new Node[buckets];
            this.count = 0;
        }
    }

    private final Segment<K, V>[] segments;

    @SuppressWarnings("unchecked")
    public ConcurrentMap() {
        this.segments = (Segment<K, V>[]) new Segment[SEGMENT_COUNT];
        for (int i = 0; i < SEGMENT_COUNT; i++) {
            segments[i] = new Segment<K, V>(INITIAL_BUCKETS_PER_SEGMENT);
        }
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    /** Returns the value mapped to key, or null if absent. */
    public V get(K key) {
        checkKey(key);
        int h = hash(key);
        Segment<K, V> seg = segments[segmentIndex(h)];
        synchronized (seg) {
            Node<K, V> n = findNode(seg, h, key);
            return n == null ? null : n.value;
        }
    }

    /** Returns true if the key is present. */
    public boolean containsKey(K key) {
        checkKey(key);
        int h = hash(key);
        Segment<K, V> seg = segments[segmentIndex(h)];
        synchronized (seg) {
            return findNode(seg, h, key) != null;
        }
    }

    /**
     * Associates value with key. Returns the previous value, or null if the
     * key was absent.
     */
    public V put(K key, V value) {
        checkKey(key);
        checkValue(value);
        int h = hash(key);
        Segment<K, V> seg = segments[segmentIndex(h)];
        synchronized (seg) {
            Node<K, V> n = findNode(seg, h, key);
            if (n != null) {
                V old = n.value;
                n.value = value;
                seg.notifyAll();
                return old;
            }
            insertNew(seg, h, key, value);
            seg.notifyAll();
            return null;
        }
    }

    /**
     * Associates value with key only if the key is absent. Returns the existing
     * value if present (and leaves the map unchanged), or null if the new
     * mapping was inserted.
     */
    public V putIfAbsent(K key, V value) {
        checkKey(key);
        checkValue(value);
        int h = hash(key);
        Segment<K, V> seg = segments[segmentIndex(h)];
        synchronized (seg) {
            Node<K, V> n = findNode(seg, h, key);
            if (n != null) {
                return n.value;
            }
            insertNew(seg, h, key, value);
            seg.notifyAll();
            return null;
        }
    }

    /**
     * Removes the mapping for key. Returns the removed value, or null if the
     * key was absent.
     */
    public V remove(K key) {
        checkKey(key);
        int h = hash(key);
        Segment<K, V> seg = segments[segmentIndex(h)];
        synchronized (seg) {
            int idx = h & (seg.table.length - 1);
            Node<K, V> prev = null;
            Node<K, V> cur = seg.table[idx];
            while (cur != null) {
                if (cur.hash == h && cur.key.equals(key)) {
                    if (prev == null) {
                        seg.table[idx] = cur.next;
                    } else {
                        prev.next = cur.next;
                    }
                    seg.count--;
                    return cur.value;
                }
                prev = cur;
                cur = cur.next;
            }
            return null;
        }
    }

    /**
     * Returns the number of mappings. All segment monitors are held in a fixed
     * ascending order while counting, so the result is a consistent snapshot.
     */
    public int size() {
        return sumLocked(0);
    }

    /** Returns true if the map contains no mappings (consistent snapshot). */
    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Blocks the calling thread until key is present, then returns its value.
     * Waits on the owning segment monitor inside a while loop and is woken by
     * notifyAll from put or putIfAbsent.
     *
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public V awaitValue(K key) throws InterruptedException {
        checkKey(key);
        int h = hash(key);
        Segment<K, V> seg = segments[segmentIndex(h)];
        synchronized (seg) {
            Node<K, V> n = findNode(seg, h, key);
            while (n == null) {
                seg.wait();
                n = findNode(seg, h, key);
            }
            return n.value;
        }
    }

    // ------------------------------------------------------------------
    // Internal helpers (callers must hold the segment monitor where noted)
    // ------------------------------------------------------------------

    private int sumLocked(int i) {
        if (i == SEGMENT_COUNT) {
            return 0;
        }
        synchronized (segments[i]) {
            return segments[i].count + sumLocked(i + 1);
        }
    }

    /** Requires seg monitor to be held. */
    private static <K, V> Node<K, V> findNode(Segment<K, V> seg, int h, K key) {
        Node<K, V> cur = seg.table[h & (seg.table.length - 1)];
        while (cur != null) {
            if (cur.hash == h && cur.key.equals(key)) {
                return cur;
            }
            cur = cur.next;
        }
        return null;
    }

    /** Requires seg monitor to be held. Key must not already be present. */
    private static <K, V> void insertNew(Segment<K, V> seg, int h, K key, V value) {
        int idx = h & (seg.table.length - 1);
        seg.table[idx] = new Node<K, V>(h, key, value, seg.table[idx]);
        seg.count++;
        if (seg.count * 4 > seg.table.length * 3) {
            resize(seg);
        }
    }

    /** Requires seg monitor to be held. Doubles the segment's bucket table. */
    @SuppressWarnings("unchecked")
    private static <K, V> void resize(Segment<K, V> seg) {
        Node<K, V>[] old = seg.table;
        if (old.length >= MAXIMUM_BUCKETS_PER_SEGMENT) {
            return;
        }
        Node<K, V>[] fresh = (Node<K, V>[]) new Node[old.length << 1];
        int mask = fresh.length - 1;
        for (int i = 0; i < old.length; i++) {
            Node<K, V> cur = old[i];
            while (cur != null) {
                Node<K, V> next = cur.next;
                int idx = cur.hash & mask;
                cur.next = fresh[idx];
                fresh[idx] = cur;
                cur = next;
            }
        }
        seg.table = fresh;
    }

    private static int hash(Object key) {
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    private static int segmentIndex(int h) {
        return h >>> SEGMENT_SHIFT;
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
}

@ConcurrentDictionary.ThreadSafe
public class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}


    private static final int SEGMENT_COUNT = 16; // power of two
    private static final int INITIAL_BUCKETS = 8; // power of two

    private static final class Node<K, V> {
        final K key;
        final int hash;
        V value;
        Node<K, V> next;

        Node(K key, int hash, V value, Node<K, V> next) {
            this.key = key;
            this.hash = hash;
            this.value = value;
            this.next = next;
        }
    }

    // Each segment is an independent hash table guarded by its own monitor.
    private static final class Segment<K, V> {
        Node<K, V>[] table;
        int count;

        @SuppressWarnings("unchecked")
        Segment() {
            table = (Node<K, V>[]) new Node[INITIAL_BUCKETS];
            count = 0;
        }

        // All methods below must be called while holding this segment's monitor.

        Node<K, V> find(Object key, int hash) {
            Node<K, V> n = table[hash & (table.length - 1)];
            while (n != null) {
                if (n.hash == hash && n.key.equals(key)) {
                    return n;
                }
                n = n.next;
            }
            return null;
        }

        void insertNew(K key, int hash, V value) {
            if (count + 1 > (table.length * 3) / 4) {
                resize();
            }
            int idx = hash & (table.length - 1);
            table[idx] = new Node<K, V>(key, hash, value, table[idx]);
            count++;
        }

        @SuppressWarnings("unchecked")
        void resize() {
            Node<K, V>[] old = table;
            Node<K, V>[] nt = (Node<K, V>[]) new Node[old.length * 2];
            for (int i = 0; i < old.length; i++) {
                Node<K, V> n = old[i];
                while (n != null) {
                    Node<K, V> next = n.next;
                    int idx = n.hash & (nt.length - 1);
                    n.next = nt[idx];
                    nt[idx] = n;
                    n = next;
                }
            }
            table = nt;
        }

        V removeKey(Object key, int hash) {
            int idx = hash & (table.length - 1);
            Node<K, V> prev = null;
            Node<K, V> n = table[idx];
            while (n != null) {
                if (n.hash == hash && n.key.equals(key)) {
                    if (prev == null) {
                        table[idx] = n.next;
                    } else {
                        prev.next = n.next;
                    }
                    count--;
                    return n.value;
                }
                prev = n;
                n = n.next;
            }
            return null;
        }

        @SuppressWarnings("unchecked")
        void clearAll() {
            table = (Node<K, V>[]) new Node[INITIAL_BUCKETS];
            count = 0;
        }
    }

    private final Segment<K, V>[] segments;

    @SuppressWarnings("unchecked")
    public ConcurrentDictionary() {
        segments = (Segment<K, V>[]) new Segment[SEGMENT_COUNT];
        for (int i = 0; i < SEGMENT_COUNT; i++) {
            segments[i] = new Segment<K, V>();
        }
    }

    private static int spread(Object key) {
        int h = key.hashCode();
        h ^= (h >>> 16);
        h *= 0x85ebca6b;
        h ^= (h >>> 13);
        return h;
    }

    private Segment<K, V> segmentFor(int hash) {
        return segments[(hash >>> 24) & (SEGMENT_COUNT - 1)];
    }

    private static void requireNonNull(Object o, String what) {
        if (o == null) {
            throw new NullPointerException(what + " must not be null");
        }
    }

    /** Associates value with key; returns previous value or null. */
    public V put(K key, V value) {
        requireNonNull(key, "key");
        requireNonNull(value, "value");
        int h = spread(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = seg.find(key, h);
            if (n != null) {
                V old = n.value;
                n.value = value;
                return old;
            }
            seg.insertNew(key, h, value);
            return null;
        }
    }

    /** Inserts only if absent; returns existing value or null if inserted. */
    public V putIfAbsent(K key, V value) {
        requireNonNull(key, "key");
        requireNonNull(value, "value");
        int h = spread(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = seg.find(key, h);
            if (n != null) {
                return n.value;
            }
            seg.insertNew(key, h, value);
            return null;
        }
    }

    /** Returns value for key or null if absent. */
    public V get(Object key) {
        requireNonNull(key, "key");
        int h = spread(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = seg.find(key, h);
            return n == null ? null : n.value;
        }
    }

    public boolean containsKey(Object key) {
        return get(key) != null;
    }

    /** Removes key; returns previous value or null. */
    public V remove(Object key) {
        requireNonNull(key, "key");
        int h = spread(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            return seg.removeKey(key, h);
        }
    }

    /** Removes key only if currently mapped to value. */
    public boolean remove(Object key, Object value) {
        requireNonNull(key, "key");
        requireNonNull(value, "value");
        int h = spread(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = seg.find(key, h);
            if (n != null && n.value.equals(value)) {
                seg.removeKey(key, h);
                return true;
            }
            return false;
        }
    }

    /** Replaces value only if key is present; returns previous value or null. */
    public V replace(K key, V value) {
        requireNonNull(key, "key");
        requireNonNull(value, "value");
        int h = spread(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = seg.find(key, h);
            if (n == null) {
                return null;
            }
            V old = n.value;
            n.value = value;
            return old;
        }
    }

    /** Replaces value only if currently mapped to expected. */
    public boolean replace(K key, V expected, V value) {
        requireNonNull(key, "key");
        requireNonNull(expected, "expected");
        requireNonNull(value, "value");
        int h = spread(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = seg.find(key, h);
            if (n != null && n.value.equals(expected)) {
                n.value = value;
                return true;
            }
            return false;
        }
    }

    /** Atomic size: acquires segment locks in fixed order (no deadlock). */
    public int size() {
        return sizeLocked(0);
    }

    private int sizeLocked(int i) {
        if (i == SEGMENT_COUNT) {
            int total = 0;
            for (int j = 0; j < SEGMENT_COUNT; j++) {
                total += segments[j].count;
            }
            return total;
        }
        synchronized (segments[i]) {
            return sizeLocked(i + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /** Atomically removes all entries. */
    public void clear() {
        clearLocked(0);
    }

    private void clearLocked(int i) {
        if (i == SEGMENT_COUNT) {
            for (int j = 0; j < SEGMENT_COUNT; j++) {
                segments[j].clearAll();
            }
            return;
        }
        synchronized (segments[i]) {
            clearLocked(i + 1);
        }
    }

    /** Returns an atomic snapshot of all keys. */
    public Object[] keysSnapshot() {
        return snapshotLocked(0)[0];
    }

    /** Returns an atomic snapshot of all values (same order as keysSnapshot of same snapshot). */
    public Object[] valuesSnapshot() {
        return snapshotLocked(0)[1];
    }

    /** Returns an atomic snapshot: result[0] = keys, result[1] = values (index-aligned). */
    public Object[][] entriesSnapshot() {
        return snapshotLocked(0);
    }

    private Object[][] snapshotLocked(int i) {
        if (i == SEGMENT_COUNT) {
            int total = 0;
            for (int j = 0; j < SEGMENT_COUNT; j++) {
                total += segments[j].count;
            }
            Object[] keys = new Object[total];
            Object[] vals = new Object[total];
            int pos = 0;
            for (int j = 0; j < SEGMENT_COUNT; j++) {
                Node<K, V>[] t = segments[j].table;
                for (int b = 0; b < t.length; b++) {
                    Node<K, V> n = t[b];
                    while (n != null) {
                        keys[pos] = n.key;
                        vals[pos] = n.value;
                        pos++;
                        n = n.next;
                    }
                }
            }
            return new Object[][] { keys, vals };
        }
        synchronized (segments[i]) {
            return snapshotLocked(i + 1);
        }
    }
}

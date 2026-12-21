@ConcurrentStripedMap.ThreadSafe
public class ConcurrentStripedMap<K, V> {
    @interface ThreadSafe {}


    /** Simple function interface defined locally (no library imports). */
    public interface ValueFunction<K, V> {
        V apply(K key);
    }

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

    /** Each segment is its own monitor and owns its own bucket table. */
    private static final class Segment<K, V> {
        Node<K, V>[] table;
        int count;

        @SuppressWarnings("unchecked")
        Segment(int capacity) {
            table = (Node<K, V>[]) new Node[capacity];
        }
    }

    private static final int DEFAULT_SEGMENTS = 32;
    private static final int INITIAL_BUCKETS = 8;

    private final Segment<K, V>[] segments;
    private final int segmentShift;

    public ConcurrentStripedMap() {
        this(DEFAULT_SEGMENTS);
    }

    @SuppressWarnings("unchecked")
    public ConcurrentStripedMap(int requestedSegments) {
        int n = 1;
        int bits = 0;
        while (n < requestedSegments && bits < 16) {
            n <<= 1;
            bits++;
        }
        if (bits == 0) {
            // keep at least 2 segments so the shift is valid
            n = 2;
            bits = 1;
        }
        segments = (Segment<K, V>[]) new Segment[n];
        for (int i = 0; i < n; i++) {
            segments[i] = new Segment<K, V>(INITIAL_BUCKETS);
        }
        segmentShift = 32 - bits;
    }

    private static int hash(Object key) {
        int h = key.hashCode();
        h ^= (h >>> 16);
        h *= 0x85ebca6b;
        h ^= (h >>> 13);
        return h;
    }

    private Segment<K, V> segmentFor(int hash) {
        return segments[hash >>> segmentShift];
    }

    private static void checkKey(Object key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }

    private static void checkValue(Object value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
    }

    // Must be called while holding the segment's monitor.
    private Node<K, V> find(Segment<K, V> seg, Object key, int h) {
        Node<K, V> n = seg.table[h & (seg.table.length - 1)];
        while (n != null) {
            if (n.hash == h && (n.key == key || n.key.equals(key))) {
                return n;
            }
            n = n.next;
        }
        return null;
    }

    // Must be called while holding the segment's monitor.
    private void insert(Segment<K, V> seg, K key, int h, V value) {
        if (seg.count + 1 > (seg.table.length * 3) / 4) {
            resize(seg);
        }
        int idx = h & (seg.table.length - 1);
        seg.table[idx] = new Node<K, V>(key, h, value, seg.table[idx]);
        seg.count++;
    }

    @SuppressWarnings("unchecked")
    private void resize(Segment<K, V> seg) {
        Node<K, V>[] old = seg.table;
        Node<K, V>[] nt = (Node<K, V>[]) new Node[old.length * 2];
        int mask = nt.length - 1;
        for (int i = 0; i < old.length; i++) {
            Node<K, V> n = old[i];
            while (n != null) {
                Node<K, V> next = n.next;
                int idx = n.hash & mask;
                n.next = nt[idx];
                nt[idx] = n;
                n = next;
            }
        }
        seg.table = nt;
    }

    // Must be called while holding the segment's monitor.
    private V unlink(Segment<K, V> seg, Object key, int h) {
        int idx = h & (seg.table.length - 1);
        Node<K, V> prev = null;
        Node<K, V> n = seg.table[idx];
        while (n != null) {
            if (n.hash == h && (n.key == key || n.key.equals(key))) {
                if (prev == null) {
                    seg.table[idx] = n.next;
                } else {
                    prev.next = n.next;
                }
                seg.count--;
                return n.value;
            }
            prev = n;
            n = n.next;
        }
        return null;
    }

    /** Returns the value mapped to key, or null if absent. */
    public V get(Object key) {
        checkKey(key);
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = find(seg, key, h);
            return n == null ? null : n.value;
        }
    }

    public boolean containsKey(Object key) {
        return get(key) != null;
    }

    /** Associates value with key; returns previous value or null. */
    public V put(K key, V value) {
        checkKey(key);
        checkValue(value);
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = find(seg, key, h);
            if (n != null) {
                V old = n.value;
                n.value = value;
                return old;
            }
            insert(seg, key, h, value);
            return null;
        }
    }

    /** Atomically inserts only if absent; returns existing value or null if inserted. */
    public V putIfAbsent(K key, V value) {
        checkKey(key);
        checkValue(value);
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = find(seg, key, h);
            if (n != null) {
                return n.value;
            }
            insert(seg, key, h, value);
            return null;
        }
    }

    /**
     * Atomically computes and inserts a value if key is absent. The function runs while
     * holding only the key's segment lock; it must not access this map. If it returns
     * null nothing is inserted. Returns the current (existing or new) value, or null.
     */
    public V computeIfAbsent(K key, ValueFunction<? super K, ? extends V> fn) {
        checkKey(key);
        if (fn == null) {
            throw new NullPointerException("fn");
        }
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = find(seg, key, h);
            if (n != null) {
                return n.value;
            }
            V v = fn.apply(key);
            if (v != null) {
                insert(seg, key, h, v);
            }
            return v;
        }
    }

    /** Replaces value only if key is present; returns previous value or null. */
    public V replace(K key, V value) {
        checkKey(key);
        checkValue(value);
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = find(seg, key, h);
            if (n == null) {
                return null;
            }
            V old = n.value;
            n.value = value;
            return old;
        }
    }

    /** Replaces value only if currently mapped to oldValue. */
    public boolean replace(K key, V oldValue, V newValue) {
        checkKey(key);
        checkValue(oldValue);
        checkValue(newValue);
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = find(seg, key, h);
            if (n == null || !n.value.equals(oldValue)) {
                return false;
            }
            n.value = newValue;
            return true;
        }
    }

    /** Removes mapping; returns previous value or null. */
    public V remove(Object key) {
        checkKey(key);
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            return unlink(seg, key, h);
        }
    }

    /** Removes mapping only if currently mapped to value. */
    public boolean remove(Object key, Object value) {
        checkKey(key);
        checkValue(value);
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = find(seg, key, h);
            if (n == null || !n.value.equals(value)) {
                return false;
            }
            unlink(seg, key, h);
            return true;
        }
    }

    /** Linearizable size: locks all segments in fixed index order (no deadlock). */
    public int size() {
        return sizeFrom(0, 0);
    }

    private int sizeFrom(int i, int acc) {
        if (i == segments.length) {
            return acc;
        }
        Segment<K, V> seg = segments[i];
        synchronized (seg) {
            return sizeFrom(i + 1, acc + seg.count);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /** Atomically removes all mappings (locks all segments in index order). */
    public void clear() {
        clearFrom(0);
    }

    @SuppressWarnings("unchecked")
    private void clearFrom(int i) {
        if (i == segments.length) {
            return;
        }
        Segment<K, V> seg = segments[i];
        synchronized (seg) {
            clearFrom(i + 1);
            seg.table = (Node<K, V>[]) new Node[INITIAL_BUCKETS];
            seg.count = 0;
        }
    }
}

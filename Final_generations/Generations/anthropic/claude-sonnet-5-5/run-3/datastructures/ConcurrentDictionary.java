@ConcurrentDictionary.ThreadSafe
public class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}


    private static final int SEGMENT_BITS = 4;
    private static final int SEGMENT_COUNT = 1 << SEGMENT_BITS;
    private static final int SEGMENT_MASK = SEGMENT_COUNT - 1;
    private static final int INITIAL_CAPACITY = 8;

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

    // Each segment is guarded by its own intrinsic monitor.
    private static final class Segment<K, V> {
        Node<K, V>[] table;
        int count;

        @SuppressWarnings("unchecked")
        Segment() {
            table = (Node<K, V>[]) new Node[INITIAL_CAPACITY];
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

    private static int hash(Object key) {
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    private Segment<K, V> segmentFor(int h) {
        return segments[h & SEGMENT_MASK];
    }

    private static int indexFor(int h, int length) {
        return (h >>> SEGMENT_BITS) & (length - 1);
    }

    // Must be called while holding the segment's lock.
    private Node<K, V> findNode(Segment<K, V> seg, Object key, int h) {
        Node<K, V> n = seg.table[indexFor(h, seg.table.length)];
        while (n != null) {
            if (n.hash == h && (n.key == key || n.key.equals(key))) {
                return n;
            }
            n = n.next;
        }
        return null;
    }

    // Must be called while holding the segment's lock.
    @SuppressWarnings("unchecked")
    private void resizeIfNeeded(Segment<K, V> seg) {
        Node<K, V>[] old = seg.table;
        if (seg.count <= (old.length * 3) / 4) {
            return;
        }
        int newLen = old.length * 2;
        Node<K, V>[] nt = (Node<K, V>[]) new Node[newLen];
        for (int i = 0; i < old.length; i++) {
            Node<K, V> n = old[i];
            while (n != null) {
                Node<K, V> next = n.next;
                int idx = indexFor(n.hash, newLen);
                n.next = nt[idx];
                nt[idx] = n;
                n = next;
            }
        }
        seg.table = nt;
    }

    // Must be called while holding the segment's lock; key known absent.
    private void insertNew(Segment<K, V> seg, K key, int h, V value) {
        int idx = indexFor(h, seg.table.length);
        seg.table[idx] = new Node<K, V>(key, h, value, seg.table[idx]);
        seg.count++;
        resizeIfNeeded(seg);
    }

    // Must be called while holding the segment's lock.
    private Node<K, V> unlink(Segment<K, V> seg, Object key, int h) {
        int idx = indexFor(h, seg.table.length);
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
                return n;
            }
            prev = n;
            n = n.next;
        }
        return null;
    }

    /** Associates value with key; returns previous value or null. */
    public V put(K key, V value) {
        if (key == null || value == null) throw new NullPointerException();
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = findNode(seg, key, h);
            if (n != null) {
                V old = n.value;
                n.value = value;
                return old;
            }
            insertNew(seg, key, h, value);
            return null;
        }
    }

    /** Puts only if absent; returns existing value or null if inserted. */
    public V putIfAbsent(K key, V value) {
        if (key == null || value == null) throw new NullPointerException();
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = findNode(seg, key, h);
            if (n != null) {
                return n.value;
            }
            insertNew(seg, key, h, value);
            return null;
        }
    }

    /** Returns the value for key, or null if absent. */
    public V get(Object key) {
        if (key == null) throw new NullPointerException();
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = findNode(seg, key, h);
            return n == null ? null : n.value;
        }
    }

    public boolean containsKey(Object key) {
        return get(key) != null;
    }

    /** Removes mapping; returns previous value or null. */
    public V remove(Object key) {
        if (key == null) throw new NullPointerException();
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = unlink(seg, key, h);
            return n == null ? null : n.value;
        }
    }

    /** Removes mapping only if currently mapped to the given value. */
    public boolean remove(Object key, Object value) {
        if (key == null || value == null) throw new NullPointerException();
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = findNode(seg, key, h);
            if (n != null && n.value.equals(value)) {
                unlink(seg, key, h);
                return true;
            }
            return false;
        }
    }

    /** Replaces value only if key is present; returns previous value or null. */
    public V replace(K key, V value) {
        if (key == null || value == null) throw new NullPointerException();
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = findNode(seg, key, h);
            if (n == null) return null;
            V old = n.value;
            n.value = value;
            return old;
        }
    }

    /** Replaces value only if currently mapped to oldValue. */
    public boolean replace(K key, V oldValue, V newValue) {
        if (key == null || oldValue == null || newValue == null) throw new NullPointerException();
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = findNode(seg, key, h);
            if (n != null && n.value.equals(oldValue)) {
                n.value = newValue;
                return true;
            }
            return false;
        }
    }

    // ---- Whole-dictionary operations: lock segments in fixed order (atomic snapshot) ----

    /** Atomic size: all segments are locked in index order while summing. */
    public int size() {
        return sizeRec(0);
    }

    private int sizeRec(int i) {
        if (i == SEGMENT_COUNT) return 0;
        synchronized (segments[i]) {
            return segments[i].count + sizeRec(i + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /** Atomically removes all mappings. */
    public void clear() {
        clearRec(0);
    }

    @SuppressWarnings("unchecked")
    private void clearRec(int i) {
        if (i == SEGMENT_COUNT) return;
        synchronized (segments[i]) {
            clearRec(i + 1);
            segments[i].table = (Node<K, V>[]) new Node[INITIAL_CAPACITY];
            segments[i].count = 0;
        }
    }

    /** Returns an atomic snapshot of all keys. */
    public Object[] keys() {
        Object[][] out = new Object[1][];
        snapshotRec(0, 0, out, false);
        return out[0];
    }

    /** Returns an atomic snapshot of all values. */
    public Object[] values() {
        Object[][] out = new Object[1][];
        snapshotRec(0, 0, out, true);
        return out[0];
    }

    private void snapshotRec(int i, int offset, Object[][] out, boolean vals) {
        if (i == SEGMENT_COUNT) {
            out[0] = new Object[offset];
            return;
        }
        Segment<K, V> seg = segments[i];
        synchronized (seg) {
            snapshotRec(i + 1, offset + seg.count, out, vals);
            int pos = offset;
            Node<K, V>[] t = seg.table;
            for (int b = 0; b < t.length; b++) {
                for (Node<K, V> n = t[b]; n != null; n = n.next) {
                    out[0][pos++] = vals ? (Object) n.value : (Object) n.key;
                }
            }
        }
    }
}

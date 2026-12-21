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

    // Each segment is guarded by its own intrinsic monitor.
    private static final class Segment<K, V> {
        Node<K, V>[] table;
        int count;

        @SuppressWarnings("unchecked")
        Segment() {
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

    private static int hash(Object key) {
        int h = key.hashCode();
        h *= 0x9E3779B9;
        h ^= (h >>> 16);
        return h;
    }

    private Segment<K, V> segmentFor(int h) {
        return segments[(h >>> 28) & (SEGMENT_COUNT - 1)];
    }

    // Must be called while holding the segment lock.
    @SuppressWarnings("unchecked")
    private void resize(Segment<K, V> seg) {
        Node<K, V>[] old = seg.table;
        int newLen = old.length * 2;
        Node<K, V>[] nt = (Node<K, V>[]) new Node[newLen];
        for (int i = 0; i < old.length; i++) {
            Node<K, V> n = old[i];
            while (n != null) {
                Node<K, V> next = n.next;
                int idx = n.hash & (newLen - 1);
                n.next = nt[idx];
                nt[idx] = n;
                n = next;
            }
        }
        seg.table = nt;
    }

    private Node<K, V> find(Segment<K, V> seg, Object key, int h) {
        Node<K, V> n = seg.table[h & (seg.table.length - 1)];
        while (n != null) {
            if (n.hash == h && n.key.equals(key)) {
                return n;
            }
            n = n.next;
        }
        return null;
    }

    private void insert(Segment<K, V> seg, K key, int h, V value) {
        if ((seg.count + 1) > (seg.table.length * 3) / 4) {
            resize(seg);
        }
        int idx = h & (seg.table.length - 1);
        seg.table[idx] = new Node<K, V>(key, h, value, seg.table[idx]);
        seg.count++;
    }

    private void unlink(Segment<K, V> seg, Node<K, V> target) {
        int idx = target.hash & (seg.table.length - 1);
        Node<K, V> prev = null;
        Node<K, V> n = seg.table[idx];
        while (n != null) {
            if (n == target) {
                if (prev == null) {
                    seg.table[idx] = n.next;
                } else {
                    prev.next = n.next;
                }
                seg.count--;
                return;
            }
            prev = n;
            n = n.next;
        }
    }

    public V get(Object key) {
        if (key == null) throw new NullPointerException("key");
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = find(seg, key, h);
            return n == null ? null : n.value;
        }
    }

    public boolean containsKey(Object key) {
        if (key == null) throw new NullPointerException("key");
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            return find(seg, key, h) != null;
        }
    }

    // Associates value with key; returns previous value or null.
    public V put(K key, V value) {
        if (key == null || value == null) throw new NullPointerException();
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

    // Puts only if absent; returns existing value or null if inserted.
    public V putIfAbsent(K key, V value) {
        if (key == null || value == null) throw new NullPointerException();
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

    // Removes key; returns previous value or null.
    public V remove(Object key) {
        if (key == null) throw new NullPointerException("key");
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = find(seg, key, h);
            if (n == null) return null;
            V old = n.value;
            unlink(seg, n);
            return old;
        }
    }

    // Removes key only if currently mapped to value.
    public boolean remove(Object key, Object value) {
        if (key == null || value == null) throw new NullPointerException();
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = find(seg, key, h);
            if (n == null || !n.value.equals(value)) return false;
            unlink(seg, n);
            return true;
        }
    }

    // Replaces value only if key is present; returns previous value or null.
    public V replace(K key, V value) {
        if (key == null || value == null) throw new NullPointerException();
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = find(seg, key, h);
            if (n == null) return null;
            V old = n.value;
            n.value = value;
            return old;
        }
    }

    public boolean replace(K key, V oldValue, V newValue) {
        if (key == null || oldValue == null || newValue == null) throw new NullPointerException();
        int h = hash(key);
        Segment<K, V> seg = segmentFor(h);
        synchronized (seg) {
            Node<K, V> n = find(seg, key, h);
            if (n == null || !n.value.equals(oldValue)) return false;
            n.value = newValue;
            return true;
        }
    }

    // Consistent snapshot: all segment locks are held (in fixed order) while counting.
    public int size() {
        return sizeFrom(0);
    }

    private int sizeFrom(int i) {
        if (i == segments.length) return 0;
        synchronized (segments[i]) {
            return segments[i].count + sizeFrom(i + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public boolean containsValue(Object value) {
        if (value == null) throw new NullPointerException("value");
        return containsValueFrom(0, value);
    }

    private boolean containsValueFrom(int i, Object value) {
        if (i == segments.length) return false;
        synchronized (segments[i]) {
            Segment<K, V> seg = segments[i];
            for (int b = 0; b < seg.table.length; b++) {
                Node<K, V> n = seg.table[b];
                while (n != null) {
                    if (n.value.equals(value)) return true;
                    n = n.next;
                }
            }
            return containsValueFrom(i + 1, value);
        }
    }

    // Atomically clears the whole dictionary.
    public void clear() {
        clearFrom(0);
    }

    @SuppressWarnings("unchecked")
    private void clearFrom(int i) {
        if (i == segments.length) return;
        synchronized (segments[i]) {
            Segment<K, V> seg = segments[i];
            seg.table = (Node<K, V>[]) new Node[INITIAL_BUCKETS];
            seg.count = 0;
            clearFrom(i + 1);
        }
    }
}

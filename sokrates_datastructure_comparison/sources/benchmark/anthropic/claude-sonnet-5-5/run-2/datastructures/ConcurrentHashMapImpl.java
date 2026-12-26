@ConcurrentHashMapImpl.ThreadSafe
public class ConcurrentHashMapImpl<K, V> {
    @interface ThreadSafe {}


    public interface Function<A, R> {
        R apply(A a);
    }

    public interface BiFunction<A, B, R> {
        R apply(A a, B b);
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

    // Each segment is guarded by its own intrinsic monitor.
    private static final class Segment<K, V> {
        Node<K, V>[] table;
        int count;

        @SuppressWarnings("unchecked")
        Segment(int cap) {
            table = (Node<K, V>[]) new Node[cap];
        }

        Node<K, V> find(Object key, int hash) {
            Node<K, V> n = table[(hash >>> 4) & (table.length - 1)];
            while (n != null) {
                if (n.hash == hash && n.key.equals(key)) {
                    return n;
                }
                n = n.next;
            }
            return null;
        }

        void insert(K key, int hash, V value) {
            if (count + 1 > table.length * 3 / 4) {
                resize();
            }
            int idx = (hash >>> 4) & (table.length - 1);
            table[idx] = new Node<K, V>(key, hash, value, table[idx]);
            count++;
        }

        V removeNode(Object key, int hash) {
            int idx = (hash >>> 4) & (table.length - 1);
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
        void resize() {
            Node<K, V>[] old = table;
            Node<K, V>[] nt = (Node<K, V>[]) new Node[old.length * 2];
            for (int i = 0; i < old.length; i++) {
                Node<K, V> n = old[i];
                while (n != null) {
                    Node<K, V> next = n.next;
                    int idx = (n.hash >>> 4) & (nt.length - 1);
                    n.next = nt[idx];
                    nt[idx] = n;
                    n = next;
                }
            }
            table = nt;
        }
    }

    private static final int SEGMENTS = 32; // power of two
    private final Segment<K, V>[] segments;

    @SuppressWarnings("unchecked")
    public ConcurrentHashMapImpl() {
        segments = (Segment<K, V>[]) new Segment[SEGMENTS];
        for (int i = 0; i < SEGMENTS; i++) {
            segments[i] = new Segment<K, V>(8);
        }
    }

    private static int hash(Object key) {
        if (key == null) {
            throw new NullPointerException("null key");
        }
        int h = key.hashCode();
        h ^= (h >>> 16);
        h *= 0x85ebca6b;
        h ^= (h >>> 13);
        return h;
    }

    private Segment<K, V> segFor(int h) {
        return segments[h & (SEGMENTS - 1)];
    }

    public V get(Object key) {
        int h = hash(key);
        Segment<K, V> s = segFor(h);
        synchronized (s) {
            Node<K, V> n = s.find(key, h);
            return n == null ? null : n.value;
        }
    }

    public boolean containsKey(Object key) {
        int h = hash(key);
        Segment<K, V> s = segFor(h);
        synchronized (s) {
            return s.find(key, h) != null;
        }
    }

    public V put(K key, V value) {
        if (value == null) {
            throw new NullPointerException("null value");
        }
        int h = hash(key);
        Segment<K, V> s = segFor(h);
        synchronized (s) {
            Node<K, V> n = s.find(key, h);
            if (n != null) {
                V old = n.value;
                n.value = value;
                return old;
            }
            s.insert(key, h, value);
            return null;
        }
    }

    public V putIfAbsent(K key, V value) {
        if (value == null) {
            throw new NullPointerException("null value");
        }
        int h = hash(key);
        Segment<K, V> s = segFor(h);
        synchronized (s) {
            Node<K, V> n = s.find(key, h);
            if (n != null) {
                return n.value;
            }
            s.insert(key, h, value);
            return null;
        }
    }

    public V remove(Object key) {
        int h = hash(key);
        Segment<K, V> s = segFor(h);
        synchronized (s) {
            return s.removeNode(key, h);
        }
    }

    public boolean remove(Object key, Object value) {
        if (value == null) {
            throw new NullPointerException("null value");
        }
        int h = hash(key);
        Segment<K, V> s = segFor(h);
        synchronized (s) {
            Node<K, V> n = s.find(key, h);
            if (n != null && n.value.equals(value)) {
                s.removeNode(key, h);
                return true;
            }
            return false;
        }
    }

    public V replace(K key, V value) {
        if (value == null) {
            throw new NullPointerException("null value");
        }
        int h = hash(key);
        Segment<K, V> s = segFor(h);
        synchronized (s) {
            Node<K, V> n = s.find(key, h);
            if (n == null) {
                return null;
            }
            V old = n.value;
            n.value = value;
            return old;
        }
    }

    public boolean replace(K key, V oldValue, V newValue) {
        if (oldValue == null || newValue == null) {
            throw new NullPointerException("null value");
        }
        int h = hash(key);
        Segment<K, V> s = segFor(h);
        synchronized (s) {
            Node<K, V> n = s.find(key, h);
            if (n != null && n.value.equals(oldValue)) {
                n.value = newValue;
                return true;
            }
            return false;
        }
    }

    // The function runs atomically under the segment lock; it must not access this map.
    public V computeIfAbsent(K key, Function<? super K, ? extends V> fn) {
        if (fn == null) {
            throw new NullPointerException("null function");
        }
        int h = hash(key);
        Segment<K, V> s = segFor(h);
        synchronized (s) {
            Node<K, V> n = s.find(key, h);
            if (n != null) {
                return n.value;
            }
            V v = fn.apply(key);
            if (v != null) {
                s.insert(key, h, v);
            }
            return v;
        }
    }

    // Returns the new value; if fn returns null the mapping is removed.
    public V compute(K key, BiFunction<? super K, ? super V, ? extends V> fn) {
        if (fn == null) {
            throw new NullPointerException("null function");
        }
        int h = hash(key);
        Segment<K, V> s = segFor(h);
        synchronized (s) {
            Node<K, V> n = s.find(key, h);
            V v = fn.apply(key, n == null ? null : n.value);
            if (v == null) {
                if (n != null) {
                    s.removeNode(key, h);
                }
            } else if (n != null) {
                n.value = v;
            } else {
                s.insert(key, h, v);
            }
            return v;
        }
    }

    public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> fn) {
        if (value == null || fn == null) {
            throw new NullPointerException();
        }
        int h = hash(key);
        Segment<K, V> s = segFor(h);
        synchronized (s) {
            Node<K, V> n = s.find(key, h);
            if (n == null) {
                s.insert(key, h, value);
                return value;
            }
            V v = fn.apply(n.value, value);
            if (v == null) {
                s.removeNode(key, h);
            } else {
                n.value = v;
            }
            return v;
        }
    }

    // Whole-map operations lock segments in index order (deadlock-free) for a consistent snapshot.
    public int size() {
        return sizeFrom(0);
    }

    private int sizeFrom(int i) {
        if (i == SEGMENTS) {
            return 0;
        }
        synchronized (segments[i]) {
            return segments[i].count + sizeFrom(i + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public boolean containsValue(Object value) {
        if (value == null) {
            throw new NullPointerException("null value");
        }
        return containsValueFrom(0, value);
    }

    private boolean containsValueFrom(int i, Object value) {
        if (i == SEGMENTS) {
            return false;
        }
        synchronized (segments[i]) {
            Segment<K, V> s = segments[i];
            for (int b = 0; b < s.table.length; b++) {
                for (Node<K, V> n = s.table[b]; n != null; n = n.next) {
                    if (n.value.equals(value)) {
                        return true;
                    }
                }
            }
            return containsValueFrom(i + 1, value);
        }
    }

    public void clear() {
        clearFrom(0);
    }

    @SuppressWarnings("unchecked")
    private void clearFrom(int i) {
        if (i == SEGMENTS) {
            return;
        }
        synchronized (segments[i]) {
            Segment<K, V> s = segments[i];
            s.table = (Node<K, V>[]) new Node[8];
            s.count = 0;
            clearFrom(i + 1);
        }
    }
}

import java.lang.*;

@Main.ThreadSafe
public class Main {
    @interface ThreadSafe {}


    public interface Function<K, V> {
        V apply(K key);
    }

    public interface BiFunction<V> {
        V apply(V oldValue, V newValue);
    }

    /**
     * Lock-striped concurrent hash map. The key space is partitioned into
     * independent segments, each guarded by its own monitor. Operations on
     * different segments proceed in parallel. Whole-map operations (size,
     * clear, containsValue) lock the segments in a fixed order to produce an
     * atomic snapshot, but ordinary single-key operations never take a global lock.
     * Null keys and null values are rejected with NullPointerException.
     * Functions passed to computeIfAbsent/merge run while holding a segment lock,
     * so they must be short and must not access this map.
     */
    public static final class StripedConcurrentMap<K, V> {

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

        private static final class Segment<K, V> {
            Node<K, V>[] table;
            int count;

            @SuppressWarnings("unchecked")
            Segment(int capacity) {
                table = (Node<K, V>[]) new Node[capacity];
            }

            private Node<K, V> find(Object key, int h) {
                Node<K, V> n = table[h & (table.length - 1)];
                while (n != null) {
                    if (n.hash == h && n.key.equals(key)) {
                        return n;
                    }
                    n = n.next;
                }
                return null;
            }

            @SuppressWarnings("unchecked")
            private void resize() {
                Node<K, V>[] old = table;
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
                table = nt;
            }

            private void insert(K key, int h, V value) {
                if (count + 1 > table.length - (table.length >> 2)) {
                    resize();
                }
                int idx = h & (table.length - 1);
                table[idx] = new Node<K, V>(key, h, value, table[idx]);
                count++;
            }

            private void unlink(Object key, int h) {
                int idx = h & (table.length - 1);
                Node<K, V> prev = null;
                Node<K, V> n = table[idx];
                while (n != null) {
                    if (n.hash == h && n.key.equals(key)) {
                        if (prev == null) {
                            table[idx] = n.next;
                        } else {
                            prev.next = n.next;
                        }
                        count--;
                        return;
                    }
                    prev = n;
                    n = n.next;
                }
            }

            V get(Object key, int h) {
                synchronized (this) {
                    Node<K, V> n = find(key, h);
                    return n == null ? null : n.value;
                }
            }

            boolean containsKey(Object key, int h) {
                synchronized (this) {
                    return find(key, h) != null;
                }
            }

            V put(K key, int h, V value, boolean onlyIfAbsent) {
                synchronized (this) {
                    Node<K, V> n = find(key, h);
                    if (n != null) {
                        V old = n.value;
                        if (!onlyIfAbsent) {
                            n.value = value;
                        }
                        return old;
                    }
                    insert(key, h, value);
                    return null;
                }
            }

            V remove(Object key, int h) {
                synchronized (this) {
                    Node<K, V> n = find(key, h);
                    if (n == null) {
                        return null;
                    }
                    V old = n.value;
                    unlink(key, h);
                    return old;
                }
            }

            boolean remove(Object key, int h, Object value) {
                synchronized (this) {
                    Node<K, V> n = find(key, h);
                    if (n == null || !n.value.equals(value)) {
                        return false;
                    }
                    unlink(key, h);
                    return true;
                }
            }

            V replace(K key, int h, V value) {
                synchronized (this) {
                    Node<K, V> n = find(key, h);
                    if (n == null) {
                        return null;
                    }
                    V old = n.value;
                    n.value = value;
                    return old;
                }
            }

            boolean replace(K key, int h, V expected, V value) {
                synchronized (this) {
                    Node<K, V> n = find(key, h);
                    if (n == null || !n.value.equals(expected)) {
                        return false;
                    }
                    n.value = value;
                    return true;
                }
            }

            V computeIfAbsent(K key, int h, Function<? super K, ? extends V> fn) {
                synchronized (this) {
                    Node<K, V> n = find(key, h);
                    if (n != null) {
                        return n.value;
                    }
                    V v = fn.apply(key);
                    if (v == null) {
                        return null;
                    }
                    insert(key, h, v);
                    return v;
                }
            }

            V merge(K key, int h, V value, BiFunction<V> fn) {
                synchronized (this) {
                    Node<K, V> n = find(key, h);
                    if (n == null) {
                        insert(key, h, value);
                        return value;
                    }
                    V nv = fn.apply(n.value, value);
                    if (nv == null) {
                        unlink(key, h);
                        return null;
                    }
                    n.value = nv;
                    return nv;
                }
            }

            boolean containsValue(Object value) {
                synchronized (this) {
                    for (int i = 0; i < table.length; i++) {
                        Node<K, V> n = table[i];
                        while (n != null) {
                            if (n.value.equals(value)) {
                                return true;
                            }
                            n = n.next;
                        }
                    }
                    return false;
                }
            }

            void clear() {
                synchronized (this) {
                    for (int i = 0; i < table.length; i++) {
                        table[i] = null;
                    }
                    count = 0;
                }
            }

            int size() {
                synchronized (this) {
                    return count;
                }
            }
        }

        private final Segment<K, V>[] segments;
        private final int segmentShift;

        public StripedConcurrentMap() {
            this(16, 16);
        }

        @SuppressWarnings("unchecked")
        public StripedConcurrentMap(int segmentCount, int initialSegmentCapacity) {
            int sc = 1;
            int shift = 0;
            while (sc < segmentCount) {
                sc <<= 1;
                shift++;
            }
            int cap = 2;
            while (cap < initialSegmentCapacity) {
                cap <<= 1;
            }
            segments = (Segment<K, V>[]) new Segment[sc];
            for (int i = 0; i < sc; i++) {
                segments[i] = new Segment<K, V>(cap);
            }
            this.segmentShift = shift;
        }

        private static int hash(Object key) {
            if (key == null) {
                throw new NullPointerException("key");
            }
            int h = key.hashCode();
            h ^= (h >>> 20) ^ (h >>> 12);
            return h ^ (h >>> 7) ^ (h >>> 4);
        }

        private Segment<K, V> segFor(int h) {
            if (segmentShift == 0) {
                return segments[0];
            }
            return segments[(h >>> (32 - segmentShift)) & (segments.length - 1)];
        }

        private static void nn(Object v) {
            if (v == null) {
                throw new NullPointerException("value");
            }
        }

        public V get(Object key) {
            int h = hash(key);
            return segFor(h).get(key, h);
        }

        public boolean containsKey(Object key) {
            int h = hash(key);
            return segFor(h).containsKey(key, h);
        }

        public V put(K key, V value) {
            int h = hash(key);
            nn(value);
            return segFor(h).put(key, h, value, false);
        }

        public V putIfAbsent(K key, V value) {
            int h = hash(key);
            nn(value);
            return segFor(h).put(key, h, value, true);
        }

        public V remove(Object key) {
            int h = hash(key);
            return segFor(h).remove(key, h);
        }

        public boolean remove(Object key, Object value) {
            int h = hash(key);
            if (value == null) {
                return false;
            }
            return segFor(h).remove(key, h, value);
        }

        public V replace(K key, V value) {
            int h = hash(key);
            nn(value);
            return segFor(h).replace(key, h, value);
        }

        public boolean replace(K key, V expected, V value) {
            int h = hash(key);
            nn(expected);
            nn(value);
            return segFor(h).replace(key, h, expected, value);
        }

        public V computeIfAbsent(K key, Function<? super K, ? extends V> fn) {
            int h = hash(key);
            if (fn == null) {
                throw new NullPointerException("fn");
            }
            return segFor(h).computeIfAbsent(key, h, fn);
        }

        public V merge(K key, V value, BiFunction<V> fn) {
            int h = hash(key);
            nn(value);
            if (fn == null) {
                throw new NullPointerException("fn");
            }
            return segFor(h).merge(key, h, value, fn);
        }

        // Whole-map operations: acquire all segment locks in index order (no deadlock).
        private int sizeFrom(int i) {
            if (i == segments.length) {
                return 0;
            }
            synchronized (segments[i]) {
                return segments[i].count + sizeFrom(i + 1);
            }
        }

        private boolean containsValueFrom(int i, Object value) {
            if (i == segments.length) {
                return false;
            }
            synchronized (segments[i]) {
                boolean here = segments[i].containsValue(value);
                boolean rest = containsValueFrom(i + 1, value);
                return here || rest;
            }
        }

        private void clearFrom(int i) {
            if (i == segments.length) {
                return;
            }
            synchronized (segments[i]) {
                segments[i].clear();
                clearFrom(i + 1);
            }
        }

        public int size() {
            return sizeFrom(0);
        }

        public boolean isEmpty() {
            return sizeFrom(0) == 0;
        }

        public boolean containsValue(Object value) {
            nn(value);
            return containsValueFrom(0, value);
        }

        public void clear() {
            clearFrom(0);
        }
    }

    public static void main(String[] args) throws InterruptedException {
        final StripedConcurrentMap<Integer, Integer> map = new StripedConcurrentMap<Integer, Integer>();
        Thread[] ts = new Thread[4];
        for (int t = 0; t < ts.length; t++) {
            final int id = t;
            ts[t] = new Thread(new Runnable() {
                public void run() {
                    for (int i = 0; i < 1000; i++) {
                        map.put(id * 1000 + i, i);
                    }
                }
            });
            ts[t].start();
        }
        for (int t = 0; t < ts.length; t++) {
            ts[t].join();
        }
        System.out.println(map.size());
    }
}

@ConcurrentMap.ThreadSafe
public final class ConcurrentMap<K, V> {
    @interface ThreadSafe {}

    private static final int SEGMENT_COUNT = 16;
    private static final int INITIAL_CAPACITY = 16;

    private final Segment<K, V>[] segments;

    @SuppressWarnings("unchecked")
    public ConcurrentMap() {
        segments = (Segment<K, V>[]) new Segment[SEGMENT_COUNT];
        for (int i = 0; i < SEGMENT_COUNT; i++) {
            segments[i] = new Segment<K, V>(INITIAL_CAPACITY);
        }
    }

    /**
     * Associates the value with the key, returning the previous value or null
     * if the key was not present. Null keys and values are not permitted.
     */
    public V put(K key, V value) {
        requireKey(key);
        requireValue(value);
        int hash = spread(key.hashCode());
        Segment<K, V> segment = segmentFor(hash);

        synchronized (segment) {
            int index = bucketIndex(hash, segment.table.length);
            Node<K, V> node = segment.table[index];

            while (node != null) {
                if (node.hash == hash && key.equals(node.key)) {
                    V previous = node.value;
                    node.value = value;
                    return previous;
                }
                node = node.next;
            }

            segment.table[index] =
                    new Node<K, V>(hash, key, value, segment.table[index]);
            segment.count++;

            if (segment.count > segment.table.length * 3 / 4
                    && segment.table.length < (1 << 30)) {
                segment.resize();
            }
            return null;
        }
    }

    /**
     * Returns the value for the key, or null if the key is absent.
     */
    public V get(K key) {
        requireKey(key);
        int hash = spread(key.hashCode());
        Segment<K, V> segment = segmentFor(hash);

        synchronized (segment) {
            Node<K, V> node = segment.table[bucketIndex(hash, segment.table.length)];
            while (node != null) {
                if (node.hash == hash && key.equals(node.key)) {
                    return node.value;
                }
                node = node.next;
            }
            return null;
        }
    }

    public boolean containsKey(K key) {
        requireKey(key);
        int hash = spread(key.hashCode());
        Segment<K, V> segment = segmentFor(hash);

        synchronized (segment) {
            Node<K, V> node = segment.table[bucketIndex(hash, segment.table.length)];
            while (node != null) {
                if (node.hash == hash && key.equals(node.key)) {
                    return true;
                }
                node = node.next;
            }
            return false;
        }
    }

    /**
     * Removes the key and returns its value, or null if the key was absent.
     */
    public V remove(K key) {
        requireKey(key);
        int hash = spread(key.hashCode());
        Segment<K, V> segment = segmentFor(hash);

        synchronized (segment) {
            int index = bucketIndex(hash, segment.table.length);
            Node<K, V> previous = null;
            Node<K, V> node = segment.table[index];

            while (node != null) {
                if (node.hash == hash && key.equals(node.key)) {
                    if (previous == null) {
                        segment.table[index] = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    segment.count--;
                    return node.value;
                }
                previous = node;
                node = node.next;
            }
            return null;
        }
    }

    /**
     * Adds the mapping only if the key is absent. Returns the existing value,
     * or null if the new mapping was added.
     */
    public V putIfAbsent(K key, V value) {
        requireKey(key);
        requireValue(value);
        int hash = spread(key.hashCode());
        Segment<K, V> segment = segmentFor(hash);

        synchronized (segment) {
            int index = bucketIndex(hash, segment.table.length);
            Node<K, V> node = segment.table[index];

            while (node != null) {
                if (node.hash == hash && key.equals(node.key)) {
                    return node.value;
                }
                node = node.next;
            }

            segment.table[index] =
                    new Node<K, V>(hash, key, value, segment.table[index]);
            segment.count++;

            if (segment.count > segment.table.length * 3 / 4
                    && segment.table.length < (1 << 30)) {
                segment.resize();
            }
            return null;
        }
    }

    /**
     * Replaces the value only if the key is present. Returns the old value,
     * or null if the key was absent.
     */
    public V replace(K key, V value) {
        requireKey(key);
        requireValue(value);
        int hash = spread(key.hashCode());
        Segment<K, V> segment = segmentFor(hash);

        synchronized (segment) {
            Node<K, V> node = segment.table[bucketIndex(hash, segment.table.length)];
            while (node != null) {
                if (node.hash == hash && key.equals(node.key)) {
                    V previous = node.value;
                    node.value = value;
                    return previous;
                }
                node = node.next;
            }
            return null;
        }
    }

    /**
     * Removes the mapping only if its current value equals expectedValue.
     */
    public boolean remove(K key, V expectedValue) {
        requireKey(key);
        requireValue(expectedValue);
        int hash = spread(key.hashCode());
        Segment<K, V> segment = segmentFor(hash);

        synchronized (segment) {
            int index = bucketIndex(hash, segment.table.length);
            Node<K, V> previous = null;
            Node<K, V> node = segment.table[index];

            while (node != null) {
                if (node.hash == hash && key.equals(node.key)) {
                    if (!expectedValue.equals(node.value)) {
                        return false;
                    }
                    if (previous == null) {
                        segment.table[index] = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    segment.count--;
                    return true;
                }
                previous = node;
                node = node.next;
            }
            return false;
        }
    }

    /**
     * Returns the number of mappings at one instant during this call.
     */
    public int size() {
        final int[] result = new int[1];
        withAllLocks(0, new LockedAction() {
            public void run() {
                int total = 0;
                for (int i = 0; i < segments.length; i++) {
                    total += segments[i].count;
                }
                result[0] = total;
            }
        });
        return result[0];
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Removes all mappings atomically with respect to other map operations.
     */
    public void clear() {
        withAllLocks(0, new LockedAction() {
            public void run() {
                for (int i = 0; i < segments.length; i++) {
                    segments[i].clear();
                }
            }
        });
    }

    /**
     * Returns an immutable snapshot of the mappings at one instant during
     * this call. Keys and values themselves are not copied.
     */
    public Snapshot<K, V> snapshot() {
        final SnapshotHolder<K, V> holder = new SnapshotHolder<K, V>();
        withAllLocks(0, new LockedAction() {
            public void run() {
                int total = 0;
                for (int i = 0; i < segments.length; i++) {
                    total += segments[i].count;
                }

                @SuppressWarnings("unchecked")
                Entry<K, V>[] entries = (Entry<K, V>[]) new Entry[total];
                int position = 0;

                for (int i = 0; i < segments.length; i++) {
                    Segment<K, V> segment = segments[i];
                    for (int bucket = 0; bucket < segment.table.length; bucket++) {
                        Node<K, V> node = segment.table[bucket];
                        while (node != null) {
                            entries[position++] = new Entry<K, V>(node.key, node.value);
                            node = node.next;
                        }
                    }
                }

                holder.snapshot = new Snapshot<K, V>(entries);
            }
        });
        return holder.snapshot;
    }

    private Segment<K, V> segmentFor(int hash) {
        return segments[hash & (SEGMENT_COUNT - 1)];
    }

    private static int bucketIndex(int hash, int capacity) {
        return (hash >>> 4) & (capacity - 1);
    }

    private static int spread(int hash) {
        return hash ^ (hash >>> 16);
    }

    private static void requireKey(Object key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }

    private static void requireValue(Object value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
    }

    private void withAllLocks(int index, LockedAction action) {
        if (index == segments.length) {
            action.run();
            return;
        }
        synchronized (segments[index]) {
            withAllLocks(index + 1, action);
        }
    }

    private interface LockedAction {
        void run();
    }

    private static final class SnapshotHolder<K, V> {
        Snapshot<K, V> snapshot;
    }

    private static final class Segment<K, V> {
        Node<K, V>[] table;
        int count;

        Segment(int capacity) {
            table = newTable(capacity);
        }

        void resize() {
            Node<K, V>[] oldTable = table;
            Node<K, V>[] newTable = newTable(oldTable.length << 1);

            for (int i = 0; i < oldTable.length; i++) {
                Node<K, V> node = oldTable[i];
                while (node != null) {
                    Node<K, V> next = node.next;
                    int index = bucketIndex(node.hash, newTable.length);
                    node.next = newTable[index];
                    newTable[index] = node;
                    node = next;
                }
            }
            table = newTable;
        }

        void clear() {
            table = newTable(INITIAL_CAPACITY);
            count = 0;
        }

        @SuppressWarnings("unchecked")
        private static <K, V> Node<K, V>[] newTable(int capacity) {
            return (Node<K, V>[]) new Node[capacity];
        }
    }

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

    public static final class Entry<K, V> {
        private final K key;
        private final V value;

        private Entry(K key, V value) {
            this.key = key;
            this.value = value;
        }

        public K getKey() {
            return key;
        }

        public V getValue() {
            return value;
        }
    }

    public static final class Snapshot<K, V> {
        private final Entry<K, V>[] entries;

        private Snapshot(Entry<K, V>[] entries) {
            this.entries = entries;
        }

        public int size() {
            return entries.length;
        }

        public Entry<K, V> get(int index) {
            return entries[index];
        }
    }
}

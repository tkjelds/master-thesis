/**
 * A concurrent hash map with non-null keys and values.
 *
 * Ordinary key-based operations lock only one of sixteen independent segments.
 * Size, clear, and snapshot lock all segments to provide atomic results.
 * Keys must not change their hash code or equality while stored in the map.
 */
@ConcurrentMap.ThreadSafe
public final class ConcurrentMap<K, V> {
    @interface ThreadSafe {}

    private static final int SEGMENT_COUNT = 16;
    private static final int INITIAL_CAPACITY = 16;
    private static final int MAX_CAPACITY = 1 << 28;

    private final Segment<K, V>[] segments;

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
        long count;

        Segment() {
            table = newNodeArray(INITIAL_CAPACITY);
        }
    }

    /**
     * An immutable key-value pair. The referenced key and value objects
     * themselves are not copied.
     */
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

    @SuppressWarnings("unchecked")
    private static <K, V> Node<K, V>[] newNodeArray(int length) {
        return (Node<K, V>[]) new Node<?, ?>[length];
    }

    @SuppressWarnings("unchecked")
    public ConcurrentMap() {
        segments = (Segment<K, V>[]) new Segment<?, ?>[SEGMENT_COUNT];
        for (int i = 0; i < SEGMENT_COUNT; i++) {
            segments[i] = new Segment<K, V>();
        }
    }

    private static int hash(Object key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    private static void requireValue(Object value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
    }

    private Segment<K, V> segmentFor(int hash) {
        return segments[hash & (SEGMENT_COUNT - 1)];
    }

    private static int bucketFor(int hash, int length) {
        return (hash >>> 4) & (length - 1);
    }

    private static <K, V> Node<K, V> find(
            Segment<K, V> segment, int hash, Object key) {
        Node<K, V> node = segment.table[bucketFor(hash, segment.table.length)];
        while (node != null) {
            if (node.hash == hash && key.equals(node.key)) {
                return node;
            }
            node = node.next;
        }
        return null;
    }

    private static <K, V> void growIfNeeded(Segment<K, V> segment) {
        Node<K, V>[] oldTable = segment.table;
        int oldLength = oldTable.length;
        if (oldLength == MAX_CAPACITY
                || segment.count + 1 <= oldLength - (oldLength >>> 2)) {
            return;
        }

        Node<K, V>[] newTable = newNodeArray(oldLength << 1);
        for (int i = 0; i < oldLength; i++) {
            Node<K, V> node = oldTable[i];
            while (node != null) {
                Node<K, V> next = node.next;
                int index = bucketFor(node.hash, newTable.length);
                node.next = newTable[index];
                newTable[index] = node;
                node = next;
            }
        }
        segment.table = newTable;
    }

    /**
     * Returns the value associated with key, or null if key is absent.
     */
    public V get(Object key) {
        int h = hash(key);
        Segment<K, V> segment = segmentFor(h);
        synchronized (segment) {
            Node<K, V> node = find(segment, h, key);
            return node == null ? null : node.value;
        }
    }

    public boolean containsKey(Object key) {
        int h = hash(key);
        Segment<K, V> segment = segmentFor(h);
        synchronized (segment) {
            return find(segment, h, key) != null;
        }
    }

    /**
     * Associates key with value and returns the previous value, or null
     * if the key was absent.
     */
    public V put(K key, V value) {
        int h = hash(key);
        requireValue(value);
        Segment<K, V> segment = segmentFor(h);
        synchronized (segment) {
            Node<K, V> node = find(segment, h, key);
            if (node != null) {
                V previous = node.value;
                node.value = value;
                return previous;
            }

            growIfNeeded(segment);
            int index = bucketFor(h, segment.table.length);
            segment.table[index] =
                    new Node<K, V>(h, key, value, segment.table[index]);
            segment.count++;
            return null;
        }
    }

    /**
     * Inserts the mapping only if key is absent. Returns the existing value,
     * or null if the new mapping was inserted.
     */
    public V putIfAbsent(K key, V value) {
        int h = hash(key);
        requireValue(value);
        Segment<K, V> segment = segmentFor(h);
        synchronized (segment) {
            Node<K, V> node = find(segment, h, key);
            if (node != null) {
                return node.value;
            }

            growIfNeeded(segment);
            int index = bucketFor(h, segment.table.length);
            segment.table[index] =
                    new Node<K, V>(h, key, value, segment.table[index]);
            segment.count++;
            return null;
        }
    }

    /**
     * Removes key and returns its previous value, or null if it was absent.
     */
    public V remove(Object key) {
        int h = hash(key);
        Segment<K, V> segment = segmentFor(h);
        synchronized (segment) {
            int index = bucketFor(h, segment.table.length);
            Node<K, V> previous = null;
            Node<K, V> node = segment.table[index];
            while (node != null) {
                if (node.hash == h && key.equals(node.key)) {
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
     * Removes the mapping only if its current value equals value.
     */
    public boolean remove(Object key, Object value) {
        int h = hash(key);
        requireValue(value);
        Segment<K, V> segment = segmentFor(h);
        synchronized (segment) {
            int index = bucketFor(h, segment.table.length);
            Node<K, V> previous = null;
            Node<K, V> node = segment.table[index];
            while (node != null) {
                if (node.hash == h && key.equals(node.key)) {
                    if (!value.equals(node.value)) {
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
     * Replaces the value only if key is present. Returns the previous value,
     * or null if key was absent.
     */
    public V replace(K key, V value) {
        int h = hash(key);
        requireValue(value);
        Segment<K, V> segment = segmentFor(h);
        synchronized (segment) {
            Node<K, V> node = find(segment, h, key);
            if (node == null) {
                return null;
            }
            V previous = node.value;
            node.value = value;
            return previous;
        }
    }

    /**
     * Replaces the value only if it equals oldValue.
     */
    public boolean replace(K key, V oldValue, V newValue) {
        int h = hash(key);
        requireValue(oldValue);
        requireValue(newValue);
        Segment<K, V> segment = segmentFor(h);
        synchronized (segment) {
            Node<K, V> node = find(segment, h, key);
            if (node == null || !oldValue.equals(node.value)) {
                return false;
            }
            node.value = newValue;
            return true;
        }
    }

    /**
     * Returns the number of mappings, capped at Integer.MAX_VALUE.
     * The count is taken atomically across all segments.
     */
    public int size() {
        long count = lockAllAndCount(0);
        return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
    }

    public boolean isEmpty() {
        return lockAllAndCount(0) == 0;
    }

    private long lockAllAndCount(int index) {
        if (index == SEGMENT_COUNT) {
            long count = 0;
            for (int i = 0; i < SEGMENT_COUNT; i++) {
                count += segments[i].count;
            }
            return count;
        }
        synchronized (segments[index]) {
            return lockAllAndCount(index + 1);
        }
    }

    /**
     * Atomically removes all mappings.
     */
    public void clear() {
        lockAllAndClear(0);
    }

    private void lockAllAndClear(int index) {
        if (index == SEGMENT_COUNT) {
            for (int i = 0; i < SEGMENT_COUNT; i++) {
                Segment<K, V> segment = segments[i];
                for (int j = 0; j < segment.table.length; j++) {
                    segment.table[j] = null;
                }
                segment.count = 0;
            }
            return;
        }
        synchronized (segments[index]) {
            lockAllAndClear(index + 1);
        }
    }

    /**
     * Returns an atomic snapshot of the mappings in unspecified order.
     * The array and entries are independent of subsequent map changes.
     * Throws IllegalStateException if the snapshot cannot fit in an array.
     */
    public Entry<K, V>[] snapshot() {
        return lockAllAndSnapshot(0);
    }

    @SuppressWarnings("unchecked")
    private Entry<K, V>[] lockAllAndSnapshot(int index) {
        if (index == SEGMENT_COUNT) {
            long count = 0;
            for (int i = 0; i < SEGMENT_COUNT; i++) {
                count += segments[i].count;
            }
            if (count > Integer.MAX_VALUE) {
                throw new IllegalStateException("snapshot too large");
            }

            Entry<K, V>[] result =
                    (Entry<K, V>[]) new Entry<?, ?>[(int) count];
            int position = 0;
            for (int i = 0; i < SEGMENT_COUNT; i++) {
                Node<K, V>[] table = segments[i].table;
                for (int j = 0; j < table.length; j++) {
                    Node<K, V> node = table[j];
                    while (node != null) {
                        result[position++] = new Entry<K, V>(node.key, node.value);
                        node = node.next;
                    }
                }
            }
            return result;
        }
        synchronized (segments[index]) {
            return lockAllAndSnapshot(index + 1);
        }
    }
}

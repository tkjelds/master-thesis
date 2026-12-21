/**
 * A thread-safe dictionary with independently locked hash-table segments.
 *
 * Null keys and values are not supported. Keys must have stable, side-effect-free
 * hashCode and equals methods while stored in the dictionary.
 *
 * The dictionary grows as needed; operations do not wait for capacity. Threads
 * may block while acquiring intrinsic monitors. size() and clear() lock all
 * segments to provide an atomic result or effect.
 */
@ConcurrentDictionary.ThreadSafe
public final class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}

    private static final int SEGMENT_COUNT = 16;
    private static final int INITIAL_BUCKET_COUNT = 16;
    private static final int MAX_BUCKET_COUNT = 1 << 28;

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
        Node<K, V>[] buckets;
        long count;

        @SuppressWarnings("unchecked")
        Segment() {
            buckets = (Node<K, V>[]) new Node[INITIAL_BUCKET_COUNT];
        }
    }

    private final Segment<K, V>[] segments;

    @SuppressWarnings("unchecked")
    public ConcurrentDictionary() {
        segments = (Segment<K, V>[]) new Segment[SEGMENT_COUNT];
        for (int i = 0; i < segments.length; i++) {
            segments[i] = new Segment<K, V>();
        }
    }

    private static int hash(Object key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        int h = key.hashCode();
        h ^= h >>> 16;
        return h;
    }

    private Segment<K, V> segmentFor(int hash) {
        return segments[hash & (SEGMENT_COUNT - 1)];
    }

    private static int bucketIndex(int hash, int bucketCount) {
        return (hash >>> 4) & (bucketCount - 1);
    }

    private static boolean matches(Object key, Object storedKey) {
        return key == storedKey || key.equals(storedKey);
    }

    /**
     * Returns the value associated with key, or null if key is absent.
     */
    public V get(K key) {
        int h = hash(key);
        Segment<K, V> segment = segmentFor(h);
        synchronized (segment) {
            int index = bucketIndex(h, segment.buckets.length);
            for (Node<K, V> node = segment.buckets[index];
                 node != null; node = node.next) {
                if (node.hash == h && matches(key, node.key)) {
                    return node.value;
                }
            }
            return null;
        }
    }

    public boolean containsKey(K key) {
        return get(key) != null;
    }

    /**
     * Associates value with key and returns the previous value, or null if
     * the key was absent.
     */
    public V put(K key, V value) {
        int h = hash(key);
        if (value == null) {
            throw new NullPointerException("value");
        }

        Segment<K, V> segment = segmentFor(h);
        synchronized (segment) {
            int index = bucketIndex(h, segment.buckets.length);
            for (Node<K, V> node = segment.buckets[index];
                 node != null; node = node.next) {
                if (node.hash == h && matches(key, node.key)) {
                    V previous = node.value;
                    node.value = value;
                    return previous;
                }
            }

            int length = segment.buckets.length;
            if (length < MAX_BUCKET_COUNT
                    && segment.count >= length - (length >>> 2)) {
                grow(segment);
                index = bucketIndex(h, segment.buckets.length);
            }

            segment.buckets[index] =
                    new Node<K, V>(h, key, value, segment.buckets[index]);
            segment.count++;
            return null;
        }
    }

    /**
     * Removes key and returns its previous value, or null if it was absent.
     */
    public V remove(K key) {
        int h = hash(key);
        Segment<K, V> segment = segmentFor(h);
        synchronized (segment) {
            int index = bucketIndex(h, segment.buckets.length);
            Node<K, V> previous = null;
            Node<K, V> node = segment.buckets[index];

            while (node != null) {
                if (node.hash == h && matches(key, node.key)) {
                    if (previous == null) {
                        segment.buckets[index] = node.next;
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
     * Returns the number of entries in an atomic snapshot, capped at
     * Integer.MAX_VALUE.
     */
    public int size() {
        long count = withAllSegmentsLocked(0, false);
        return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Atomically removes all entries.
     */
    public void clear() {
        withAllSegmentsLocked(0, true);
    }

    private long withAllSegmentsLocked(int index, boolean clear) {
        if (index < segments.length) {
            synchronized (segments[index]) {
                return withAllSegmentsLocked(index + 1, clear);
            }
        }

        long total = 0;
        for (int i = 0; i < segments.length; i++) {
            Segment<K, V> segment = segments[i];
            if (clear) {
                for (int j = 0; j < segment.buckets.length; j++) {
                    segment.buckets[j] = null;
                }
                segment.count = 0;
            } else {
                total += segment.count;
            }
        }
        return total;
    }

    @SuppressWarnings("unchecked")
    private static <K, V> void grow(Segment<K, V> segment) {
        Node<K, V>[] oldBuckets = segment.buckets;
        Node<K, V>[] newBuckets =
                (Node<K, V>[]) new Node[oldBuckets.length << 1];

        for (int i = 0; i < oldBuckets.length; i++) {
            Node<K, V> node = oldBuckets[i];
            while (node != null) {
                Node<K, V> next = node.next;
                int index = bucketIndex(node.hash, newBuckets.length);
                node.next = newBuckets[index];
                newBuckets[index] = node;
                node = next;
            }
        }
        segment.buckets = newBuckets;
    }
}

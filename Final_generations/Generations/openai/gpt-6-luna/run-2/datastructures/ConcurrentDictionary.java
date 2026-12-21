@ConcurrentDictionary.ThreadSafe
public final class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}

    private static final int DEFAULT_BUCKET_COUNT = 64;

    private static final class Node<K, V> {
        final K key;
        V value;
        Node<K, V> next;

        Node(K key, V value, Node<K, V> next) {
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    private final Object[] locks;
    private final Node<K, V>[] buckets;
    private final int[] bucketSizes;

    public ConcurrentDictionary() {
        this(DEFAULT_BUCKET_COUNT);
    }

    @SuppressWarnings("unchecked")
    public ConcurrentDictionary(int bucketCount) {
        if (bucketCount <= 0) {
            throw new IllegalArgumentException("bucketCount must be positive");
        }

        locks = new Object[bucketCount];
        buckets = (Node<K, V>[]) new Node[bucketCount];
        bucketSizes = new int[bucketCount];

        for (int i = 0; i < bucketCount; i++) {
            locks[i] = new Object();
        }
    }

    /**
     * Keys and values must be non-null. The table has a fixed number of buckets;
     * collisions are stored in linked lists.
     */
    public V put(K key, V value) {
        checkKey(key);
        checkValue(value);

        int index = bucketIndex(key);
        synchronized (locks[index]) {
            Node<K, V> node = buckets[index];
            while (node != null) {
                if (key.equals(node.key)) {
                    V previous = node.value;
                    node.value = value;
                    return previous;
                }
                node = node.next;
            }

            buckets[index] = new Node<K, V>(key, value, buckets[index]);
            bucketSizes[index]++;
            return null;
        }
    }

    public V get(K key) {
        checkKey(key);

        int index = bucketIndex(key);
        synchronized (locks[index]) {
            Node<K, V> node = buckets[index];
            while (node != null) {
                if (key.equals(node.key)) {
                    return node.value;
                }
                node = node.next;
            }
            return null;
        }
    }

    public boolean containsKey(K key) {
        checkKey(key);

        int index = bucketIndex(key);
        synchronized (locks[index]) {
            Node<K, V> node = buckets[index];
            while (node != null) {
                if (key.equals(node.key)) {
                    return true;
                }
                node = node.next;
            }
            return false;
        }
    }

    public V remove(K key) {
        checkKey(key);

        int index = bucketIndex(key);
        synchronized (locks[index]) {
            Node<K, V> previous = null;
            Node<K, V> node = buckets[index];

            while (node != null) {
                if (key.equals(node.key)) {
                    if (previous == null) {
                        buckets[index] = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    bucketSizes[index]--;
                    return node.value;
                }

                previous = node;
                node = node.next;
            }
            return null;
        }
    }

    /**
     * Returns an exact snapshot. Bucket locks are acquired in a consistent order,
     * so updates can continue independently while the snapshot is being formed.
     */
    public int size() {
        return sizeWithLocks(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Atomically removes all entries.
     */
    public void clear() {
        clearWithLocks(0);
    }

    private int sizeWithLocks(int index) {
        if (index == locks.length) {
            int total = 0;
            for (int count : bucketSizes) {
                total += count;
            }
            return total;
        }

        synchronized (locks[index]) {
            return sizeWithLocks(index + 1);
        }
    }

    private void clearWithLocks(int index) {
        if (index == locks.length) {
            for (int i = 0; i < buckets.length; i++) {
                buckets[i] = null;
                bucketSizes[i] = 0;
            }
            return;
        }

        synchronized (locks[index]) {
            clearWithLocks(index + 1);
        }
    }

    private int bucketIndex(K key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        return (hash & 0x7fffffff) % buckets.length;
    }

    private void checkKey(K key) {
        if (key == null) {
            throw new IllegalArgumentException("null keys are not supported");
        }
    }

    private void checkValue(V value) {
        if (value == null) {
            throw new IllegalArgumentException("null values are not supported");
        }
    }
}

@ConcurrentDictionary.ThreadSafe
public final class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}

    public static final class Entry<K, V> {
        public final K key;
        public final V value;

        private Entry(K key, V value) {
            this.key = key;
            this.value = value;
        }
    }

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

    private final Object[] bucketLocks;
    private final Node<K, V>[] buckets;
    private final Object countLock = new Object();
    private int count;

    public ConcurrentDictionary() {
        this(64);
    }

    @SuppressWarnings("unchecked")
    public ConcurrentDictionary(int bucketCount) {
        if (bucketCount <= 0) {
            throw new IllegalArgumentException("bucketCount must be positive");
        }

        bucketLocks = new Object[bucketCount];
        buckets = (Node<K, V>[]) new Node[bucketCount];

        for (int i = 0; i < bucketCount; i++) {
            bucketLocks[i] = new Object();
        }
    }

    public V get(K key) {
        requireKey(key);
        int index = bucketIndex(key);

        synchronized (bucketLocks[index]) {
            for (Node<K, V> node = buckets[index]; node != null; node = node.next) {
                if (node.key.equals(key)) {
                    return node.value;
                }
            }
            return null;
        }
    }

    public boolean containsKey(K key) {
        requireKey(key);
        int index = bucketIndex(key);

        synchronized (bucketLocks[index]) {
            for (Node<K, V> node = buckets[index]; node != null; node = node.next) {
                if (node.key.equals(key)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Associates the value with the key and returns the previous value,
     * or null if the key was not present.
     */
    public V put(K key, V value) {
        requireKey(key);
        requireValue(value);
        int index = bucketIndex(key);

        synchronized (bucketLocks[index]) {
            Node<K, V> previous = null;
            Node<K, V> node = buckets[index];

            while (node != null) {
                if (node.key.equals(key)) {
                    V oldValue = node.value;
                    node.value = value;
                    return oldValue;
                }
                previous = node;
                node = node.next;
            }

            synchronized (countLock) {
                Node<K, V> inserted = new Node<K, V>(key, value, null);
                if (previous == null) {
                    buckets[index] = inserted;
                } else {
                    previous.next = inserted;
                }
                count++;
            }
            return null;
        }
    }

    /**
     * Removes the key and returns its previous value, or null if absent.
     */
    public V remove(K key) {
        requireKey(key);
        int index = bucketIndex(key);

        synchronized (bucketLocks[index]) {
            Node<K, V> previous = null;
            Node<K, V> node = buckets[index];

            while (node != null) {
                if (node.key.equals(key)) {
                    V oldValue = node.value;
                    synchronized (countLock) {
                        if (previous == null) {
                            buckets[index] = node.next;
                        } else {
                            previous.next = node.next;
                        }
                        count--;
                    }
                    return oldValue;
                }
                previous = node;
                node = node.next;
            }
            return null;
        }
    }

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Removes all mappings atomically with respect to other dictionary operations.
     */
    public void clear() {
        clearWithLocks(0);
    }

    private void clearWithLocks(int index) {
        synchronized (bucketLocks[index]) {
            if (index + 1 < bucketLocks.length) {
                clearWithLocks(index + 1);
                return;
            }

            synchronized (countLock) {
                for (int i = 0; i < buckets.length; i++) {
                    buckets[i] = null;
                }
                count = 0;
            }
        }
    }

    /**
     * Returns a point-in-time snapshot. The returned entries and array are
     * independent of subsequent changes to this dictionary.
     */
    @SuppressWarnings("unchecked")
    public Entry<K, V>[] snapshot() {
        return snapshotWithLocks(0);
    }

    @SuppressWarnings("unchecked")
    private Entry<K, V>[] snapshotWithLocks(int index) {
        synchronized (bucketLocks[index]) {
            if (index + 1 < bucketLocks.length) {
                return snapshotWithLocks(index + 1);
            }

            int entryCount = 0;
            for (int i = 0; i < buckets.length; i++) {
                for (Node<K, V> node = buckets[i]; node != null; node = node.next) {
                    entryCount++;
                }
            }

            Entry<K, V>[] result = (Entry<K, V>[]) new Entry[entryCount];
            int position = 0;
            for (int i = 0; i < buckets.length; i++) {
                for (Node<K, V> node = buckets[i]; node != null; node = node.next) {
                    result[position++] = new Entry<K, V>(node.key, node.value);
                }
            }
            return result;
        }
    }

    private int bucketIndex(K key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        return (hash & 0x7fffffff) % buckets.length;
    }

    private static void requireKey(Object key) {
        if (key == null) {
            throw new IllegalArgumentException("null keys are not supported");
        }
    }

    private static void requireValue(Object value) {
        if (value == null) {
            throw new IllegalArgumentException("null values are not supported");
        }
    }
}

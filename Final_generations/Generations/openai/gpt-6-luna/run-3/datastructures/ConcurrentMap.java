@ConcurrentMap.ThreadSafe
public final class ConcurrentMap<K, V> {
    @interface ThreadSafe {}

    private static final int BUCKET_COUNT = 256;

    private final Bucket<K, V>[] buckets;

    @SuppressWarnings("unchecked")
    public ConcurrentMap() {
        buckets = (Bucket<K, V>[]) new Bucket[BUCKET_COUNT];
        for (int i = 0; i < BUCKET_COUNT; i++) {
            buckets[i] = new Bucket<K, V>();
        }
    }

    public V put(K key, V value) {
        int index = bucketIndex(key);
        Bucket<K, V> bucket = buckets[index];

        synchronized (bucket) {
            Node<K, V> node = bucket.head;
            while (node != null) {
                if (keysEqual(node.key, key)) {
                    V oldValue = node.value;
                    node.value = value;
                    return oldValue;
                }
                node = node.next;
            }

            bucket.head = new Node<K, V>(key, value, bucket.head);
            return null;
        }
    }

    public V get(K key) {
        int index = bucketIndex(key);
        Bucket<K, V> bucket = buckets[index];

        synchronized (bucket) {
            Node<K, V> node = bucket.head;
            while (node != null) {
                if (keysEqual(node.key, key)) {
                    return node.value;
                }
                node = node.next;
            }
            return null;
        }
    }

    public boolean containsKey(K key) {
        int index = bucketIndex(key);
        Bucket<K, V> bucket = buckets[index];

        synchronized (bucket) {
            Node<K, V> node = bucket.head;
            while (node != null) {
                if (keysEqual(node.key, key)) {
                    return true;
                }
                node = node.next;
            }
            return false;
        }
    }

    public V remove(K key) {
        int index = bucketIndex(key);
        Bucket<K, V> bucket = buckets[index];

        synchronized (bucket) {
            Node<K, V> previous = null;
            Node<K, V> node = bucket.head;

            while (node != null) {
                if (keysEqual(node.key, key)) {
                    if (previous == null) {
                        bucket.head = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    return node.value;
                }

                previous = node;
                node = node.next;
            }
            return null;
        }
    }

    /**
     * Returns the number of mappings in a consistent snapshot of the map.
     */
    public int size() {
        return sizeWithAllBucketsLocked(0);
    }

    private int sizeWithAllBucketsLocked(int index) {
        if (index == BUCKET_COUNT) {
            int count = 0;
            for (int i = 0; i < BUCKET_COUNT; i++) {
                Node<K, V> node = buckets[i].head;
                while (node != null) {
                    count++;
                    node = node.next;
                }
            }
            return count;
        }

        synchronized (buckets[index]) {
            return sizeWithAllBucketsLocked(index + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Returns whether at least one mapping has a value equal to the argument.
     * Null values are supported.
     */
    public boolean containsValue(V value) {
        return containsValueWithAllBucketsLocked(0, value);
    }

    private boolean containsValueWithAllBucketsLocked(int index, V value) {
        if (index == BUCKET_COUNT) {
            for (int i = 0; i < BUCKET_COUNT; i++) {
                Node<K, V> node = buckets[i].head;
                while (node != null) {
                    if (valuesEqual(node.value, value)) {
                        return true;
                    }
                    node = node.next;
                }
            }
            return false;
        }

        synchronized (buckets[index]) {
            return containsValueWithAllBucketsLocked(index + 1, value);
        }
    }

    /**
     * Removes every mapping atomically with respect to other map operations.
     */
    public void clear() {
        clearWithAllBucketsLocked(0);
    }

    private void clearWithAllBucketsLocked(int index) {
        if (index == BUCKET_COUNT) {
            for (int i = 0; i < BUCKET_COUNT; i++) {
                buckets[i].head = null;
            }
            return;
        }

        synchronized (buckets[index]) {
            clearWithAllBucketsLocked(index + 1);
        }
    }

    private int bucketIndex(K key) {
        int hash = key == null ? 0 : key.hashCode();
        hash ^= hash >>> 16;
        return hash & (BUCKET_COUNT - 1);
    }

    private boolean keysEqual(K first, K second) {
        return first == null ? second == null : first.equals(second);
    }

    private boolean valuesEqual(V first, V second) {
        return first == null ? second == null : first.equals(second);
    }

    private static final class Bucket<K, V> {
        private Node<K, V> head;
    }

    private static final class Node<K, V> {
        private final K key;
        private V value;
        private Node<K, V> next;

        private Node(K key, V value, Node<K, V> next) {
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }
}

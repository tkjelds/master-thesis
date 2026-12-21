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

    private static final class Bucket<K, V> {
        final Object lock = new Object();
        Node<K, V> head;
        int count;
    }

    private final Bucket<K, V>[] buckets;

    @SuppressWarnings("unchecked")
    public ConcurrentDictionary() {
        buckets = (Bucket<K, V>[]) new Bucket[DEFAULT_BUCKET_COUNT];
        for (int i = 0; i < buckets.length; i++) {
            buckets[i] = new Bucket<K, V>();
        }
    }

    private void requireKey(K key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }

    private void requireValue(V value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
    }

    private int bucketIndex(K key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        return (hash & 0x7fffffff) % buckets.length;
    }

    /**
     * Associates the value with the key, returning the previous value if one
     * existed. Null keys and values are not supported.
     */
    public V put(K key, V value) {
        requireKey(key);
        requireValue(value);
        Bucket<K, V> bucket = buckets[bucketIndex(key)];

        synchronized (bucket.lock) {
            for (Node<K, V> node = bucket.head; node != null; node = node.next) {
                if (node.key.equals(key)) {
                    V previous = node.value;
                    node.value = value;
                    return previous;
                }
            }

            bucket.head = new Node<K, V>(key, value, bucket.head);
            bucket.count++;
            return null;
        }
    }

    /**
     * Associates the value with the key only if the key is not already present.
     * Returns the existing value, or null if the association was added.
     */
    public V putIfAbsent(K key, V value) {
        requireKey(key);
        requireValue(value);
        Bucket<K, V> bucket = buckets[bucketIndex(key)];

        synchronized (bucket.lock) {
            for (Node<K, V> node = bucket.head; node != null; node = node.next) {
                if (node.key.equals(key)) {
                    return node.value;
                }
            }

            bucket.head = new Node<K, V>(key, value, bucket.head);
            bucket.count++;
            return null;
        }
    }

    /**
     * Returns the value associated with the key, or null if the key is absent.
     */
    public V get(K key) {
        requireKey(key);
        Bucket<K, V> bucket = buckets[bucketIndex(key)];

        synchronized (bucket.lock) {
            for (Node<K, V> node = bucket.head; node != null; node = node.next) {
                if (node.key.equals(key)) {
                    return node.value;
                }
            }
            return null;
        }
    }

    public boolean containsKey(K key) {
        requireKey(key);
        Bucket<K, V> bucket = buckets[bucketIndex(key)];

        synchronized (bucket.lock) {
            for (Node<K, V> node = bucket.head; node != null; node = node.next) {
                if (node.key.equals(key)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Removes the key and returns its former value, or null if it was absent.
     */
    public V remove(K key) {
        requireKey(key);
        Bucket<K, V> bucket = buckets[bucketIndex(key)];

        synchronized (bucket.lock) {
            Node<K, V> previous = null;
            Node<K, V> current = bucket.head;

            while (current != null) {
                if (current.key.equals(key)) {
                    if (previous == null) {
                        bucket.head = current.next;
                    } else {
                        previous.next = current.next;
                    }
                    bucket.count--;
                    return current.value;
                }
                previous = current;
                current = current.next;
            }
            return null;
        }
    }

    /**
     * Returns an exact, consistent count of the entries.
     */
    public int size() {
        return sizeWithAllLocks(0);
    }

    private int sizeWithAllLocks(int index) {
        if (index == buckets.length) {
            int total = 0;
            for (int i = 0; i < buckets.length; i++) {
                total += buckets[i].count;
            }
            return total;
        }

        synchronized (buckets[index].lock) {
            return sizeWithAllLocks(index + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Removes all entries. Operations on individual buckets can proceed
     * independently; clear holds all bucket locks while performing the reset.
     */
    public void clear() {
        clearWithAllLocks(0);
    }

    private void clearWithAllLocks(int index) {
        if (index == buckets.length) {
            for (int i = 0; i < buckets.length; i++) {
                buckets[i].head = null;
                buckets[i].count = 0;
            }
            return;
        }

        synchronized (buckets[index].lock) {
            clearWithAllLocks(index + 1);
        }
    }
}

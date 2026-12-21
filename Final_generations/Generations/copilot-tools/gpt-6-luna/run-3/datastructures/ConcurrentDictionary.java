@ConcurrentDictionary.ThreadSafe
public final class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}

    private static final int DEFAULT_BUCKET_COUNT = 256;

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

    private final Node<K, V>[] buckets;
    private final Object[] locks;

    public ConcurrentDictionary() {
        this(DEFAULT_BUCKET_COUNT);
    }

    public ConcurrentDictionary(int bucketCount) {
        if (bucketCount <= 0) {
            throw new IllegalArgumentException("bucketCount must be positive");
        }

        buckets = (Node<K, V>[]) new Node[bucketCount];
        locks = new Object[bucketCount];
        for (int i = 0; i < bucketCount; i++) {
            locks[i] = new Object();
        }
    }

    public V put(K key, V value) {
        int index = bucketIndex(key);
        synchronized (locks[index]) {
            for (Node<K, V> node = buckets[index]; node != null; node = node.next) {
                if (keysEqual(key, node.key)) {
                    V previous = node.value;
                    node.value = value;
                    return previous;
                }
            }

            buckets[index] = new Node<K, V>(key, value, buckets[index]);
            return null;
        }
    }

    public V get(K key) {
        int index = bucketIndex(key);
        synchronized (locks[index]) {
            for (Node<K, V> node = buckets[index]; node != null; node = node.next) {
                if (keysEqual(key, node.key)) {
                    return node.value;
                }
            }
            return null;
        }
    }

    public boolean containsKey(K key) {
        int index = bucketIndex(key);
        synchronized (locks[index]) {
            for (Node<K, V> node = buckets[index]; node != null; node = node.next) {
                if (keysEqual(key, node.key)) {
                    return true;
                }
            }
            return false;
        }
    }

    public V remove(K key) {
        int index = bucketIndex(key);
        synchronized (locks[index]) {
            Node<K, V> previous = null;
            Node<K, V> node = buckets[index];

            while (node != null) {
                if (keysEqual(key, node.key)) {
                    if (previous == null) {
                        buckets[index] = node.next;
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

    public int size() {
        return countWithAllLocks(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        clearWithAllLocks(0);
    }

    private int countWithAllLocks(int index) {
        if (index == locks.length) {
            int count = 0;
            for (int i = 0; i < buckets.length; i++) {
                for (Node<K, V> node = buckets[i]; node != null; node = node.next) {
                    count++;
                }
            }
            return count;
        }

        synchronized (locks[index]) {
            return countWithAllLocks(index + 1);
        }
    }

    private void clearWithAllLocks(int index) {
        if (index == locks.length) {
            for (int i = 0; i < buckets.length; i++) {
                buckets[i] = null;
            }
            return;
        }

        synchronized (locks[index]) {
            clearWithAllLocks(index + 1);
        }
    }

    private int bucketIndex(K key) {
        int hash = key == null ? 0 : key.hashCode();
        hash ^= hash >>> 16;
        return (hash & 0x7fffffff) % buckets.length;
    }

    private boolean keysEqual(K first, K second) {
        return first == second || (first != null && first.equals(second));
    }
}

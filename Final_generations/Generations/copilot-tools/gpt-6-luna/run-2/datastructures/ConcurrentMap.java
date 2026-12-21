@ConcurrentMap.ThreadSafe
public final class ConcurrentMap<K, V> {
    @interface ThreadSafe {}

    private static final int DEFAULT_BUCKET_COUNT = 256;
    private static final int LOCK_COUNT = 16;

    private final Node<K, V>[] buckets;
    private final Object[] locks;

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

    @SuppressWarnings("unchecked")
    public ConcurrentMap() {
        buckets = (Node<K, V>[]) new Node[DEFAULT_BUCKET_COUNT];
        locks = new Object[LOCK_COUNT];
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new Object();
        }
    }

    public V get(K key) {
        requireKey(key);
        int bucket = bucketIndex(key);
        synchronized (lockFor(bucket)) {
            for (Node<K, V> node = buckets[bucket]; node != null; node = node.next) {
                if (key.equals(node.key)) {
                    return node.value;
                }
            }
            return null;
        }
    }

    public boolean containsKey(K key) {
        requireKey(key);
        int bucket = bucketIndex(key);
        synchronized (lockFor(bucket)) {
            for (Node<K, V> node = buckets[bucket]; node != null; node = node.next) {
                if (key.equals(node.key)) {
                    return true;
                }
            }
            return false;
        }
    }

    public V put(K key, V value) {
        requireKey(key);
        if (value == null) {
            throw new NullPointerException("value");
        }

        int bucket = bucketIndex(key);
        synchronized (lockFor(bucket)) {
            for (Node<K, V> node = buckets[bucket]; node != null; node = node.next) {
                if (key.equals(node.key)) {
                    V previous = node.value;
                    node.value = value;
                    return previous;
                }
            }
            buckets[bucket] = new Node<K, V>(key, value, buckets[bucket]);
            return null;
        }
    }

    public V remove(K key) {
        requireKey(key);
        int bucket = bucketIndex(key);
        synchronized (lockFor(bucket)) {
            Node<K, V> previous = null;
            Node<K, V> current = buckets[bucket];
            while (current != null) {
                if (key.equals(current.key)) {
                    if (previous == null) {
                        buckets[bucket] = current.next;
                    } else {
                        previous.next = current.next;
                    }
                    return current.value;
                }
                previous = current;
                current = current.next;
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

    private int countWithAllLocks(int lockIndex) {
        synchronized (locks[lockIndex]) {
            if (lockIndex + 1 < locks.length) {
                return countWithAllLocks(lockIndex + 1);
            }

            int count = 0;
            for (Node<K, V> bucket : buckets) {
                for (Node<K, V> node = bucket; node != null; node = node.next) {
                    count++;
                }
            }
            return count;
        }
    }

    private void clearWithAllLocks(int lockIndex) {
        synchronized (locks[lockIndex]) {
            if (lockIndex + 1 < locks.length) {
                clearWithAllLocks(lockIndex + 1);
                return;
            }

            for (int i = 0; i < buckets.length; i++) {
                buckets[i] = null;
            }
        }
    }

    private Object lockFor(int bucket) {
        return locks[bucket % locks.length];
    }

    private int bucketIndex(K key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        return (hash & 0x7fffffff) % buckets.length;
    }

    private void requireKey(K key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }
}

@ConcurrentMap.ThreadSafe
public final class ConcurrentMap<K, V> {
    @interface ThreadSafe {}

    private static final int DEFAULT_CAPACITY = 16;

    private final Object[] locks;
    private final Node<K, V>[] buckets;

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

    public ConcurrentMap() {
        this(DEFAULT_CAPACITY);
    }

    @SuppressWarnings("unchecked")
    public ConcurrentMap(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }

        locks = new Object[capacity];
        buckets = (Node<K, V>[]) new Node<?, ?>[capacity];
        for (int i = 0; i < capacity; i++) {
            locks[i] = new Object();
        }
    }

    public V get(K key) {
        requireKey(key);
        int index = indexFor(key);

        synchronized (locks[index]) {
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
        int index = indexFor(key);

        synchronized (locks[index]) {
            for (Node<K, V> node = buckets[index]; node != null; node = node.next) {
                if (node.key.equals(key)) {
                    return true;
                }
            }
            return false;
        }
    }

    public V put(K key, V value) {
        requireKey(key);
        requireValue(value);
        int index = indexFor(key);

        synchronized (locks[index]) {
            for (Node<K, V> node = buckets[index]; node != null; node = node.next) {
                if (node.key.equals(key)) {
                    V previous = node.value;
                    node.value = value;
                    return previous;
                }
            }

            buckets[index] = new Node<K, V>(key, value, buckets[index]);
            return null;
        }
    }

    public V remove(K key) {
        requireKey(key);
        int index = indexFor(key);

        synchronized (locks[index]) {
            Node<K, V> previous = null;
            Node<K, V> current = buckets[index];

            while (current != null) {
                if (current.key.equals(key)) {
                    if (previous == null) {
                        buckets[index] = current.next;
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

    private int indexFor(K key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        int index = hash % buckets.length;
        return index < 0 ? index + buckets.length : index;
    }

    private static void requireKey(Object key) {
        if (key == null) {
            throw new IllegalArgumentException("Null keys are not supported");
        }
    }

    private static void requireValue(Object value) {
        if (value == null) {
            throw new IllegalArgumentException("Null values are not supported");
        }
    }
}

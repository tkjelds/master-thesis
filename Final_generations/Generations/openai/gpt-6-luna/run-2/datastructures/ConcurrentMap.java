@ConcurrentMap.ThreadSafe
public final class ConcurrentMap<K, V> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 64;
    private static final int MIN_CAPACITY = STRIPE_COUNT;
    private static final int MAX_CAPACITY = 1 << 30;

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
    private final int[] stripeSizes;

    public ConcurrentMap() {
        this(256);
    }

    @SuppressWarnings("unchecked")
    public ConcurrentMap(int initialCapacity) {
        if (initialCapacity < 0) {
            throw new IllegalArgumentException("initialCapacity must not be negative");
        }

        int capacity = MIN_CAPACITY;
        int requested = Math.max(initialCapacity, MIN_CAPACITY);
        while (capacity < requested) {
            if (capacity >= MAX_CAPACITY) {
                throw new IllegalArgumentException("initialCapacity is too large");
            }
            capacity <<= 1;
        }

        buckets = (Node<K, V>[]) new Node[capacity];
        locks = new Object[STRIPE_COUNT];
        stripeSizes = new int[STRIPE_COUNT];

        for (int i = 0; i < STRIPE_COUNT; i++) {
            locks[i] = new Object();
        }
    }

    public V get(K key) {
        requireKey(key);
        int bucket = bucketIndex(key);
        int stripe = bucket & (STRIPE_COUNT - 1);

        synchronized (locks[stripe]) {
            for (Node<K, V> node = buckets[bucket]; node != null; node = node.next) {
                if (node.key.equals(key)) {
                    return node.value;
                }
            }
            return null;
        }
    }

    public boolean containsKey(K key) {
        requireKey(key);
        int bucket = bucketIndex(key);
        int stripe = bucket & (STRIPE_COUNT - 1);

        synchronized (locks[stripe]) {
            for (Node<K, V> node = buckets[bucket]; node != null; node = node.next) {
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
        int bucket = bucketIndex(key);
        int stripe = bucket & (STRIPE_COUNT - 1);

        synchronized (locks[stripe]) {
            for (Node<K, V> node = buckets[bucket]; node != null; node = node.next) {
                if (node.key.equals(key)) {
                    V previous = node.value;
                    node.value = value;
                    return previous;
                }
            }

            buckets[bucket] = new Node<K, V>(key, value, buckets[bucket]);
            stripeSizes[stripe]++;
            return null;
        }
    }

    public V putIfAbsent(K key, V value) {
        requireKey(key);
        requireValue(value);
        int bucket = bucketIndex(key);
        int stripe = bucket & (STRIPE_COUNT - 1);

        synchronized (locks[stripe]) {
            for (Node<K, V> node = buckets[bucket]; node != null; node = node.next) {
                if (node.key.equals(key)) {
                    return node.value;
                }
            }

            buckets[bucket] = new Node<K, V>(key, value, buckets[bucket]);
            stripeSizes[stripe]++;
            return null;
        }
    }

    public V remove(K key) {
        requireKey(key);
        int bucket = bucketIndex(key);
        int stripe = bucket & (STRIPE_COUNT - 1);

        synchronized (locks[stripe]) {
            Node<K, V> previous = null;
            Node<K, V> node = buckets[bucket];

            while (node != null) {
                if (node.key.equals(key)) {
                    if (previous == null) {
                        buckets[bucket] = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    stripeSizes[stripe]--;
                    return node.value;
                }
                previous = node;
                node = node.next;
            }
            return null;
        }
    }

    public boolean replace(K key, V oldValue, V newValue) {
        requireKey(key);
        requireValue(oldValue);
        requireValue(newValue);
        int bucket = bucketIndex(key);
        int stripe = bucket & (STRIPE_COUNT - 1);

        synchronized (locks[stripe]) {
            for (Node<K, V> node = buckets[bucket]; node != null; node = node.next) {
                if (node.key.equals(key)) {
                    if (node.value.equals(oldValue)) {
                        node.value = newValue;
                        return true;
                    }
                    return false;
                }
            }
            return false;
        }
    }

    public V replace(K key, V value) {
        requireKey(key);
        requireValue(value);
        int bucket = bucketIndex(key);
        int stripe = bucket & (STRIPE_COUNT - 1);

        synchronized (locks[stripe]) {
            for (Node<K, V> node = buckets[bucket]; node != null; node = node.next) {
                if (node.key.equals(key)) {
                    V previous = node.value;
                    node.value = value;
                    return previous;
                }
            }
            return null;
        }
    }

    public boolean containsValue(V value) {
        if (value == null) {
            return false;
        }
        return containsValueWithAllLocks(0, value);
    }

    private boolean containsValueWithAllLocks(int stripe, V value) {
        if (stripe == STRIPE_COUNT) {
            for (int i = 0; i < buckets.length; i++) {
                for (Node<K, V> node = buckets[i]; node != null; node = node.next) {
                    if (node.value.equals(value)) {
                        return true;
                    }
                }
            }
            return false;
        }

        synchronized (locks[stripe]) {
            return containsValueWithAllLocks(stripe + 1, value);
        }
    }

    public int size() {
        return sizeWithAllLocks(0);
    }

    private int sizeWithAllLocks(int stripe) {
        if (stripe == STRIPE_COUNT) {
            int total = 0;
            for (int count : stripeSizes) {
                total += count;
            }
            return total;
        }

        synchronized (locks[stripe]) {
            return sizeWithAllLocks(stripe + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        clearWithAllLocks(0);
    }

    private void clearWithAllLocks(int stripe) {
        if (stripe == STRIPE_COUNT) {
            for (int i = 0; i < buckets.length; i++) {
                buckets[i] = null;
            }
            for (int i = 0; i < stripeSizes.length; i++) {
                stripeSizes[i] = 0;
            }
            return;
        }

        synchronized (locks[stripe]) {
            clearWithAllLocks(stripe + 1);
        }
    }

    private int bucketIndex(K key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        return hash & (buckets.length - 1);
    }

    private void requireKey(K key) {
        if (key == null) {
            throw new NullPointerException("key must not be null");
        }
    }

    private void requireValue(V value) {
        if (value == null) {
            throw new NullPointerException("value must not be null");
        }
    }
}

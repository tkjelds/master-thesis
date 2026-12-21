@ConcurrentDictionary.ThreadSafe
public final class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}

    private static final int DEFAULT_CAPACITY = 64;
    private static final int MAX_LOCKS = 64;

    private static final class Entry<K, V> {
        final K key;
        V value;
        Entry<K, V> next;

        Entry(K key, V value, Entry<K, V> next) {
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    private final Entry<K, V>[] buckets;
    private final Object[] locks;
    private final int[] sizes;

    public ConcurrentDictionary() {
        this(DEFAULT_CAPACITY);
    }

    @SuppressWarnings("unchecked")
    public ConcurrentDictionary(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }

        buckets = (Entry<K, V>[]) new Entry[capacity];
        int lockCount = Math.min(capacity, MAX_LOCKS);
        locks = new Object[lockCount];
        sizes = new int[lockCount];

        for (int i = 0; i < lockCount; i++) {
            locks[i] = new Object();
        }
    }

    public V put(K key, V value) {
        requireKey(key);
        requireValue(value);

        int bucket = bucketIndex(key);
        int lock = lockIndex(bucket);

        synchronized (locks[lock]) {
            for (Entry<K, V> entry = buckets[bucket]; entry != null; entry = entry.next) {
                if (entry.key.equals(key)) {
                    V previous = entry.value;
                    entry.value = value;
                    return previous;
                }
            }

            buckets[bucket] = new Entry<K, V>(key, value, buckets[bucket]);
            sizes[lock]++;
            return null;
        }
    }

    public V get(K key) {
        requireKey(key);

        int bucket = bucketIndex(key);
        synchronized (locks[lockIndex(bucket)]) {
            for (Entry<K, V> entry = buckets[bucket]; entry != null; entry = entry.next) {
                if (entry.key.equals(key)) {
                    return entry.value;
                }
            }
            return null;
        }
    }

    public boolean containsKey(K key) {
        requireKey(key);

        int bucket = bucketIndex(key);
        synchronized (locks[lockIndex(bucket)]) {
            for (Entry<K, V> entry = buckets[bucket]; entry != null; entry = entry.next) {
                if (entry.key.equals(key)) {
                    return true;
                }
            }
            return false;
        }
    }

    public V remove(K key) {
        requireKey(key);

        int bucket = bucketIndex(key);
        int lock = lockIndex(bucket);

        synchronized (locks[lock]) {
            Entry<K, V> previous = null;
            Entry<K, V> entry = buckets[bucket];

            while (entry != null) {
                if (entry.key.equals(key)) {
                    if (previous == null) {
                        buckets[bucket] = entry.next;
                    } else {
                        previous.next = entry.next;
                    }
                    sizes[lock]--;
                    return entry.value;
                }
                previous = entry;
                entry = entry.next;
            }

            return null;
        }
    }

    public int size() {
        return sizeWithLocks(0);
    }

    private int sizeWithLocks(int lock) {
        if (lock == locks.length) {
            int total = 0;
            for (int count : sizes) {
                total += count;
            }
            return total;
        }

        synchronized (locks[lock]) {
            return sizeWithLocks(lock + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        clearWithLocks(0);
    }

    private void clearWithLocks(int lock) {
        if (lock == locks.length) {
            for (int i = 0; i < buckets.length; i++) {
                buckets[i] = null;
            }
            for (int i = 0; i < sizes.length; i++) {
                sizes[i] = 0;
            }
            return;
        }

        synchronized (locks[lock]) {
            clearWithLocks(lock + 1);
        }
    }

    private int bucketIndex(K key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        return (hash & 0x7fffffff) % buckets.length;
    }

    private int lockIndex(int bucket) {
        return bucket % locks.length;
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
}

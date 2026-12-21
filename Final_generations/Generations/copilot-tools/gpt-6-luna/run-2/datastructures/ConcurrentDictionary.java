@ConcurrentDictionary.ThreadSafe
public class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}

    private static final int DEFAULT_BUCKET_COUNT = 64;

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

    private static final class Bucket<K, V> {
        Entry<K, V> head;
    }

    private final Bucket<K, V>[] buckets;

    public ConcurrentDictionary() {
        this(DEFAULT_BUCKET_COUNT);
    }

    @SuppressWarnings("unchecked")
    public ConcurrentDictionary(int bucketCount) {
        if (bucketCount <= 0) {
            throw new IllegalArgumentException("bucketCount must be positive");
        }

        buckets = (Bucket<K, V>[]) new Bucket[bucketCount];
        for (int i = 0; i < bucketCount; i++) {
            buckets[i] = new Bucket<K, V>();
        }
    }

    public V put(K key, V value) {
        requireKey(key);
        if (value == null) {
            throw new IllegalArgumentException("value must not be null");
        }

        Bucket<K, V> bucket = buckets[indexFor(key)];
        synchronized (bucket) {
            for (Entry<K, V> entry = bucket.head; entry != null; entry = entry.next) {
                if (entry.key.equals(key)) {
                    V previous = entry.value;
                    entry.value = value;
                    return previous;
                }
            }

            bucket.head = new Entry<K, V>(key, value, bucket.head);
            return null;
        }
    }

    public V get(K key) {
        requireKey(key);

        Bucket<K, V> bucket = buckets[indexFor(key)];
        synchronized (bucket) {
            for (Entry<K, V> entry = bucket.head; entry != null; entry = entry.next) {
                if (entry.key.equals(key)) {
                    return entry.value;
                }
            }
            return null;
        }
    }

    public boolean containsKey(K key) {
        requireKey(key);

        Bucket<K, V> bucket = buckets[indexFor(key)];
        synchronized (bucket) {
            for (Entry<K, V> entry = bucket.head; entry != null; entry = entry.next) {
                if (entry.key.equals(key)) {
                    return true;
                }
            }
            return false;
        }
    }

    public V remove(K key) {
        requireKey(key);

        Bucket<K, V> bucket = buckets[indexFor(key)];
        synchronized (bucket) {
            Entry<K, V> previous = null;
            Entry<K, V> entry = bucket.head;

            while (entry != null) {
                if (entry.key.equals(key)) {
                    if (previous == null) {
                        bucket.head = entry.next;
                    } else {
                        previous.next = entry.next;
                    }
                    return entry.value;
                }
                previous = entry;
                entry = entry.next;
            }
            return null;
        }
    }

    public int size() {
        return countWithAllBucketsLocked(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        clearWithAllBucketsLocked(0);
    }

    private int countWithAllBucketsLocked(int index) {
        if (index == buckets.length) {
            return 0;
        }

        Bucket<K, V> bucket = buckets[index];
        synchronized (bucket) {
            int count = countWithAllBucketsLocked(index + 1);
            for (Entry<K, V> entry = bucket.head; entry != null; entry = entry.next) {
                count++;
            }
            return count;
        }
    }

    private void clearWithAllBucketsLocked(int index) {
        if (index == buckets.length) {
            return;
        }

        Bucket<K, V> bucket = buckets[index];
        synchronized (bucket) {
            clearWithAllBucketsLocked(index + 1);
            bucket.head = null;
        }
    }

    private int indexFor(K key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        return (hash & 0x7fffffff) % buckets.length;
    }

    private void requireKey(K key) {
        if (key == null) {
            throw new IllegalArgumentException("key must not be null");
        }
    }
}

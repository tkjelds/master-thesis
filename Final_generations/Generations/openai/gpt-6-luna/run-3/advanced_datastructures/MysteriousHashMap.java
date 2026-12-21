@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}

    @FunctionalInterface
    public interface BiConsumer<K, V> {
        void accept(K key, V value);
    }

    private static final int DEFAULT_STRIPE_COUNT = 16;
    private static final int DEFAULT_BUCKET_CAPACITY = 16;
    private static final int MAX_BUCKET_CAPACITY = 1 << 30;

    private final Stripe[] stripes;

    private static final class Entry<K, V> {
        final K key;
        final V value;
        final int hash;
        final Entry<K, V> next;

        Entry(K key, V value, int hash, Entry<K, V> next) {
            this.key = key;
            this.value = value;
            this.hash = hash;
            this.next = next;
        }
    }

    private static final class Bucket<K, V> {
        volatile Entry<K, V> head;
    }

    private static final class Stripe<K, V> {
        final Object lock = new Object();
        volatile Bucket<K, V>[] buckets;
        int size;

        @SuppressWarnings("unchecked")
        Stripe(int capacity) {
            buckets = (Bucket<K, V>[]) new Bucket[capacity];
            for (int i = 0; i < capacity; i++) {
                buckets[i] = new Bucket<K, V>();
            }
        }
    }

    public MysteriousHashMap() {
        this(DEFAULT_STRIPE_COUNT, DEFAULT_BUCKET_CAPACITY);
    }

    public MysteriousHashMap(int stripeCount) {
        this(stripeCount, DEFAULT_BUCKET_CAPACITY);
    }

    public MysteriousHashMap(int stripeCount, int initialCapacityPerStripe) {
        if (stripeCount <= 0) {
            throw new IllegalArgumentException("stripeCount must be positive");
        }
        if (initialCapacityPerStripe <= 0) {
            throw new IllegalArgumentException("initialCapacityPerStripe must be positive");
        }

        stripes = new Stripe[stripeCount];
        for (int i = 0; i < stripeCount; i++) {
            stripes[i] = new Stripe<K, V>(initialCapacityPerStripe);
        }
    }

    public boolean containsKey(K key) {
        requireKey(key);
        int hash = spreadHash(key.hashCode());
        Stripe<K, V> stripe = stripes[indexFor(hash, stripes.length)];
        Bucket<K, V>[] buckets = stripe.buckets;
        Entry<K, V> entry = buckets[indexFor(hash, buckets.length)].head;

        while (entry != null) {
            if (entry.hash == hash && key.equals(entry.key)) {
                return true;
            }
            entry = entry.next;
        }
        return false;
    }

    public V get(K key) {
        requireKey(key);
        int hash = spreadHash(key.hashCode());
        Stripe<K, V> stripe = stripes[indexFor(hash, stripes.length)];
        Bucket<K, V>[] buckets = stripe.buckets;
        Entry<K, V> entry = buckets[indexFor(hash, buckets.length)].head;

        while (entry != null) {
            if (entry.hash == hash && key.equals(entry.key)) {
                return entry.value;
            }
            entry = entry.next;
        }
        return null;
    }

    public V put(K key, V value) {
        requireKey(key);
        requireValue(value);

        int hash = spreadHash(key.hashCode());
        Stripe<K, V> stripe = stripes[indexFor(hash, stripes.length)];

        synchronized (stripe.lock) {
            Bucket<K, V>[] buckets = stripe.buckets;
            Bucket<K, V> bucket = buckets[indexFor(hash, buckets.length)];
            Entry<K, V> entry = bucket.head;
            Entry<K, V> reversedPrefix = null;

            while (entry != null) {
                if (entry.hash == hash && key.equals(entry.key)) {
                    V oldValue = entry.value;
                    Entry<K, V> rebuilt = new Entry<K, V>(
                            entry.key, value, entry.hash, entry.next);

                    while (reversedPrefix != null) {
                        rebuilt = new Entry<K, V>(
                                reversedPrefix.key,
                                reversedPrefix.value,
                                reversedPrefix.hash,
                                rebuilt);
                        reversedPrefix = reversedPrefix.next;
                    }

                    bucket.head = rebuilt;
                    return oldValue;
                }

                reversedPrefix = new Entry<K, V>(
                        entry.key, entry.value, entry.hash, reversedPrefix);
                entry = entry.next;
            }

            bucket.head = new Entry<K, V>(key, value, hash, bucket.head);
            stripe.size++;

            int threshold = buckets.length - (buckets.length >>> 2);
            if (stripe.size > threshold && buckets.length < MAX_BUCKET_CAPACITY) {
                resizeStripe(stripe, buckets);
            }

            return null;
        }
    }

    public V remove(K key) {
        requireKey(key);
        int hash = spreadHash(key.hashCode());
        Stripe<K, V> stripe = stripes[indexFor(hash, stripes.length)];

        synchronized (stripe.lock) {
            Bucket<K, V>[] buckets = stripe.buckets;
            Bucket<K, V> bucket = buckets[indexFor(hash, buckets.length)];
            Entry<K, V> entry = bucket.head;
            Entry<K, V> reversedPrefix = null;

            while (entry != null) {
                if (entry.hash == hash && key.equals(entry.key)) {
                    V oldValue = entry.value;
                    Entry<K, V> rebuilt = entry.next;

                    while (reversedPrefix != null) {
                        rebuilt = new Entry<K, V>(
                                reversedPrefix.key,
                                reversedPrefix.value,
                                reversedPrefix.hash,
                                rebuilt);
                        reversedPrefix = reversedPrefix.next;
                    }

                    bucket.head = rebuilt;
                    stripe.size--;
                    return oldValue;
                }

                reversedPrefix = new Entry<K, V>(
                        entry.key, entry.value, entry.hash, reversedPrefix);
                entry = entry.next;
            }

            return null;
        }
    }

    public int size() {
        return sizeWithLocks(0);
    }

    public void forEach(BiConsumer<K, V> consumer) {
        if (consumer == null) {
            throw new NullPointerException("consumer");
        }

        for (Stripe<K, V> stripe : stripes) {
            Bucket<K, V>[] buckets = stripe.buckets;
            for (Bucket<K, V> bucket : buckets) {
                Entry<K, V> entry = bucket.head;
                while (entry != null) {
                    consumer.accept(entry.key, entry.value);
                    entry = entry.next;
                }
            }
        }
    }

    private int sizeWithLocks(int stripeIndex) {
        if (stripeIndex == stripes.length) {
            long total = 0;
            for (Stripe<K, V> stripe : stripes) {
                total += stripe.size;
            }
            return total > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total;
        }

        Stripe<K, V> stripe = stripes[stripeIndex];
        synchronized (stripe.lock) {
            return sizeWithLocks(stripeIndex + 1);
        }
    }

    @SuppressWarnings("unchecked")
    private void resizeStripe(Stripe<K, V> stripe, Bucket<K, V>[] oldBuckets) {
        int newCapacity = oldBuckets.length << 1;
        if (newCapacity <= 0 || newCapacity > MAX_BUCKET_CAPACITY) {
            return;
        }

        Bucket<K, V>[] newBuckets = (Bucket<K, V>[]) new Bucket[newCapacity];
        for (int i = 0; i < newCapacity; i++) {
            newBuckets[i] = new Bucket<K, V>();
        }

        for (Bucket<K, V> oldBucket : oldBuckets) {
            for (Entry<K, V> entry = oldBucket.head; entry != null; entry = entry.next) {
                Bucket<K, V> destination = newBuckets[indexFor(entry.hash, newCapacity)];
                destination.head = new Entry<K, V>(
                        entry.key, entry.value, entry.hash, destination.head);
            }
        }

        stripe.buckets = newBuckets;
    }

    private static int spreadHash(int hash) {
        return (hash ^ (hash >>> 16)) & 0x7fffffff;
    }

    private static int indexFor(int hash, int length) {
        return hash % length;
    }

    private static void requireKey(Object key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }

    private static void requireValue(Object value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
    }
}

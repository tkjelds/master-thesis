@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}

    @FunctionalInterface
    public interface BiConsumer<K, V> {
        void accept(K key, V value);
    }

    private static final int STRIPE_COUNT = 16;
    private static final int INITIAL_BUCKETS = 8;
    private static final int MAX_BUCKETS = 1 << 30;

    private static final class Entry<K, V> {
        final int hash;
        final K key;
        final V value;
        final Entry<K, V> next;

        Entry(int hash, K key, V value, Entry<K, V> next) {
            this.hash = hash;
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    private static final class Bucket<K, V> {
        volatile Entry<K, V> head;
    }

    private static final class Stripe<K, V> {
        volatile Bucket<K, V>[] buckets;
        long count;

        Stripe() {
            buckets = newBuckets(INITIAL_BUCKETS);
        }
    }

    private final Stripe<K, V>[] stripes;

    @SuppressWarnings("unchecked")
    public MysteriousHashMap() {
        stripes = (Stripe<K, V>[]) new Stripe<?, ?>[STRIPE_COUNT];
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe<K, V>();
        }
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Bucket<K, V>[] newBuckets(int capacity) {
        Bucket<K, V>[] buckets = (Bucket<K, V>[]) new Bucket<?, ?>[capacity];
        for (int i = 0; i < capacity; i++) {
            buckets[i] = new Bucket<K, V>();
        }
        return buckets;
    }

    private static int hash(Object key) {
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    private Stripe<K, V> stripe(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static int bucketIndex(int hash, int capacity) {
        return (hash >>> 4) & (capacity - 1);
    }

    public boolean containsKey(K k) {
        return get(k) != null;
    }

    public V get(K k) {
        if (k == null) {
            throw new NullPointerException();
        }
        int hash = hash(k);
        Bucket<K, V>[] buckets = stripe(hash).buckets;
        Entry<K, V> entry = buckets[bucketIndex(hash, buckets.length)].head;
        while (entry != null) {
            if (entry.hash == hash && k.equals(entry.key)) {
                return entry.value;
            }
            entry = entry.next;
        }
        return null;
    }

    public V put(K k, V v) {
        if (k == null || v == null) {
            throw new NullPointerException();
        }
        int hash = hash(k);
        Stripe<K, V> stripe = stripe(hash);
        synchronized (stripe) {
            Bucket<K, V>[] buckets = stripe.buckets;
            Bucket<K, V> bucket = buckets[bucketIndex(hash, buckets.length)];
            Entry<K, V> head = bucket.head;
            for (Entry<K, V> entry = head; entry != null; entry = entry.next) {
                if (entry.hash == hash && k.equals(entry.key)) {
                    bucket.head = rebuild(head, entry, v, false);
                    return entry.value;
                }
            }

            if (buckets.length < MAX_BUCKETS
                    && stripe.count + 1 > buckets.length - (buckets.length >>> 2)) {
                Bucket<K, V>[] expanded = newBuckets(buckets.length * 2);
                for (Bucket<K, V> oldBucket : buckets) {
                    for (Entry<K, V> entry = oldBucket.head;
                            entry != null; entry = entry.next) {
                        Bucket<K, V> destination =
                                expanded[bucketIndex(entry.hash, expanded.length)];
                        destination.head = new Entry<K, V>(
                                entry.hash, entry.key, entry.value, destination.head);
                    }
                }
                Bucket<K, V> destination = expanded[bucketIndex(hash, expanded.length)];
                destination.head = new Entry<K, V>(hash, k, v, destination.head);
                stripe.buckets = expanded;
            } else {
                bucket.head = new Entry<K, V>(hash, k, v, head);
            }
            stripe.count++;
            return null;
        }
    }

    public V remove(K k) {
        if (k == null) {
            throw new NullPointerException();
        }
        int hash = hash(k);
        Stripe<K, V> stripe = stripe(hash);
        synchronized (stripe) {
            Bucket<K, V>[] buckets = stripe.buckets;
            Bucket<K, V> bucket = buckets[bucketIndex(hash, buckets.length)];
            Entry<K, V> head = bucket.head;
            for (Entry<K, V> entry = head; entry != null; entry = entry.next) {
                if (entry.hash == hash && k.equals(entry.key)) {
                    bucket.head = rebuild(head, entry, null, true);
                    stripe.count--;
                    return entry.value;
                }
            }
            return null;
        }
    }

    private static <K, V> Entry<K, V> rebuild(
            Entry<K, V> head, Entry<K, V> target, V value, boolean remove) {
        Entry<K, V> prefix = null;
        for (Entry<K, V> entry = head; entry != target; entry = entry.next) {
            prefix = new Entry<K, V>(entry.hash, entry.key, entry.value, prefix);
        }
        Entry<K, V> result = remove
                ? target.next
                : new Entry<K, V>(target.hash, target.key, value, target.next);
        for (Entry<K, V> entry = prefix; entry != null; entry = entry.next) {
            result = new Entry<K, V>(entry.hash, entry.key, entry.value, result);
        }
        return result;
    }

    public int size() {
        long count = lockedSize(0);
        return count >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
    }

    private long lockedSize(int index) {
        if (index == stripes.length) {
            return 0;
        }
        Stripe<K, V> stripe = stripes[index];
        synchronized (stripe) {
            return stripe.count + lockedSize(index + 1);
        }
    }

    public void forEach(BiConsumer<K, V> consumer) {
        if (consumer == null) {
            throw new NullPointerException();
        }
        for (Stripe<K, V> stripe : stripes) {
            Bucket<K, V>[] buckets = stripe.buckets;
            for (Bucket<K, V> bucket : buckets) {
                for (Entry<K, V> entry = bucket.head;
                        entry != null; entry = entry.next) {
                    consumer.accept(entry.key, entry.value);
                }
            }
        }
    }
}

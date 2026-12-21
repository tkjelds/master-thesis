/**
 * A thread-safe, striped hash dictionary.
 *
 * Keys and values must be non-null. Keys must have stable hashCode and equals
 * behavior while stored. Those methods must not call back into this dictionary.
 *
 * Individual key operations lock only one stripe. Global operations acquire all
 * stripes in a fixed order. Snapshots are shallow: keys and values themselves
 * are not copied.
 */
@ConcurrentDictionary.ThreadSafe
public final class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;
    private static final int INITIAL_CAPACITY = 16;
    private static final int MAX_CAPACITY = 1 << 30;

    private static final class Entry {
        final int hash;
        final Object key;
        Object value;
        Entry next;

        Entry(int hash, Object key, Object value, Entry next) {
            this.hash = hash;
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    private static final class Stripe {
        Entry[] buckets = new Entry[INITIAL_CAPACITY];
        long count;
    }

    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    public ConcurrentDictionary() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    private static int hash(Object key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        int h = key.hashCode();
        h ^= h >>> 16;
        h *= 0x7feb352d;
        h ^= h >>> 15;
        h *= 0x846ca68b;
        h ^= h >>> 16;
        return h;
    }

    private static void requireValue(Object value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
    }

    private Stripe stripeFor(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static int bucketFor(int hash, int capacity) {
        return (hash >>> 5) & (capacity - 1);
    }

    private static Entry find(Stripe stripe, int hash, Object key) {
        int index = bucketFor(hash, stripe.buckets.length);
        for (Entry e = stripe.buckets[index]; e != null; e = e.next) {
            if (e.hash == hash && key.equals(e.key)) {
                return e;
            }
        }
        return null;
    }

    private static void grow(Stripe stripe) {
        Entry[] oldBuckets = stripe.buckets;
        if (oldBuckets.length == MAX_CAPACITY) {
            return;
        }

        Entry[] newBuckets = new Entry[oldBuckets.length << 1];
        for (int i = 0; i < oldBuckets.length; i++) {
            Entry e = oldBuckets[i];
            while (e != null) {
                Entry next = e.next;
                int index = bucketFor(e.hash, newBuckets.length);
                e.next = newBuckets[index];
                newBuckets[index] = e;
                e = next;
            }
        }
        stripe.buckets = newBuckets;
    }

    /**
     * Returns the associated value, or null if the key is absent.
     */
    @SuppressWarnings("unchecked")
    public V get(K key) {
        int h = hash(key);
        Stripe stripe = stripeFor(h);
        synchronized (stripe) {
            Entry e = find(stripe, h, key);
            return e == null ? null : (V) e.value;
        }
    }

    public boolean containsKey(K key) {
        int h = hash(key);
        Stripe stripe = stripeFor(h);
        synchronized (stripe) {
            return find(stripe, h, key) != null;
        }
    }

    /**
     * Associates the value with the key and returns the previous value,
     * or null if the key was absent.
     */
    @SuppressWarnings("unchecked")
    public V put(K key, V value) {
        int h = hash(key);
        requireValue(value);
        Stripe stripe = stripeFor(h);
        synchronized (stripe) {
            Entry existing = find(stripe, h, key);
            if (existing != null) {
                V old = (V) existing.value;
                existing.value = value;
                return old;
            }

            Entry added = new Entry(h, key, value, null);
            if (stripe.count + 1 > (stripe.buckets.length * 3L) / 4) {
                grow(stripe);
            }
            int index = bucketFor(h, stripe.buckets.length);
            added.next = stripe.buckets[index];
            stripe.buckets[index] = added;
            stripe.count++;
            return null;
        }
    }

    /**
     * Associates the value only if the key is absent. Returns the existing
     * value, or null if the new mapping was inserted.
     */
    @SuppressWarnings("unchecked")
    public V putIfAbsent(K key, V value) {
        int h = hash(key);
        requireValue(value);
        Stripe stripe = stripeFor(h);
        synchronized (stripe) {
            Entry existing = find(stripe, h, key);
            if (existing != null) {
                return (V) existing.value;
            }

            Entry added = new Entry(h, key, value, null);
            if (stripe.count + 1 > (stripe.buckets.length * 3L) / 4) {
                grow(stripe);
            }
            int index = bucketFor(h, stripe.buckets.length);
            added.next = stripe.buckets[index];
            stripe.buckets[index] = added;
            stripe.count++;
            return null;
        }
    }

    /**
     * Removes the key and returns its previous value, or null if absent.
     */
    @SuppressWarnings("unchecked")
    public V remove(K key) {
        int h = hash(key);
        Stripe stripe = stripeFor(h);
        synchronized (stripe) {
            int index = bucketFor(h, stripe.buckets.length);
            Entry previous = null;
            Entry e = stripe.buckets[index];
            while (e != null) {
                if (e.hash == h && key.equals(e.key)) {
                    if (previous == null) {
                        stripe.buckets[index] = e.next;
                    } else {
                        previous.next = e.next;
                    }
                    stripe.count--;
                    return (V) e.value;
                }
                previous = e;
                e = e.next;
            }
            return null;
        }
    }

    /**
     * Returns the exact number of mappings as a long.
     */
    public long longSize() {
        return sizeWithLocks(0);
    }

    private long sizeWithLocks(int index) {
        if (index == stripes.length) {
            long total = 0;
            for (int i = 0; i < stripes.length; i++) {
                total += stripes[i].count;
            }
            return total;
        }
        synchronized (stripes[index]) {
            return sizeWithLocks(index + 1);
        }
    }

    /**
     * Returns the number of mappings, capped at Integer.MAX_VALUE.
     */
    public int size() {
        long count = longSize();
        return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
    }

    public boolean isEmpty() {
        return longSize() == 0;
    }

    /**
     * Atomically removes all mappings.
     */
    public void clear() {
        clearWithLocks(0);
    }

    private void clearWithLocks(int index) {
        if (index == stripes.length) {
            for (int i = 0; i < stripes.length; i++) {
                Stripe stripe = stripes[i];
                for (int j = 0; j < stripe.buckets.length; j++) {
                    stripe.buckets[j] = null;
                }
                stripe.count = 0;
            }
            return;
        }
        synchronized (stripes[index]) {
            clearWithLocks(index + 1);
        }
    }

    /**
     * Returns a consistent, shallow snapshot of all mappings.
     * Throws IllegalStateException if the snapshot cannot be indexed by int.
     */
    public Snapshot<K, V> snapshot() {
        return snapshotWithLocks(0);
    }

    private Snapshot<K, V> snapshotWithLocks(int index) {
        if (index == stripes.length) {
            long total = 0;
            for (int i = 0; i < stripes.length; i++) {
                total += stripes[i].count;
            }
            if (total > Integer.MAX_VALUE) {
                throw new IllegalStateException("snapshot is too large");
            }

            Object[] keys = new Object[(int) total];
            Object[] values = new Object[(int) total];
            int position = 0;
            for (int i = 0; i < stripes.length; i++) {
                Entry[] buckets = stripes[i].buckets;
                for (int j = 0; j < buckets.length; j++) {
                    for (Entry e = buckets[j]; e != null; e = e.next) {
                        keys[position] = e.key;
                        values[position] = e.value;
                        position++;
                    }
                }
            }
            return new Snapshot<K, V>(keys, values);
        }
        synchronized (stripes[index]) {
            return snapshotWithLocks(index + 1);
        }
    }

    public static final class Snapshot<K, V> {
        private final Object[] keys;
        private final Object[] values;

        private Snapshot(Object[] keys, Object[] values) {
            this.keys = keys;
            this.values = values;
        }

        public int size() {
            return keys.length;
        }

        @SuppressWarnings("unchecked")
        public K keyAt(int index) {
            return (K) keys[index];
        }

        @SuppressWarnings("unchecked")
        public V valueAt(int index) {
            return (V) values[index];
        }
    }
}

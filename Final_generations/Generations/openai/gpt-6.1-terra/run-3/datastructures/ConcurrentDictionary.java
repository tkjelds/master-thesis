/**
 * A striped, thread-safe hash dictionary.
 *
 * Keys and values must be non-null. Keys must have stable hashCode and equals
 * behavior while present, and those methods must not call back into this
 * dictionary. Values and snapshot entries are shallow references.
 *
 * Ordinary operations lock only one stripe. Aggregate operations lock all
 * stripes in a fixed order. There is no capacity limit imposed by the
 * dictionary; allocation failures propagate normally. Monitor acquisition
 * may block, and no fairness guarantee is made.
 */
@ConcurrentDictionary.ThreadSafe
public final class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 64;
    private static final int INITIAL_BUCKET_COUNT = 16;
    private static final int MAX_BUCKET_COUNT = 1 << 30;

    private static final class Node<K, V> {
        final int hash;
        final K key;
        V value;
        Node<K, V> next;

        Node(int hash, K key, V value, Node<K, V> next) {
            this.hash = hash;
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    private static final class Stripe<K, V> {
        Node<K, V>[] buckets;
        long count;

        @SuppressWarnings("unchecked")
        Stripe() {
            buckets = (Node<K, V>[]) new Node<?, ?>[INITIAL_BUCKET_COUNT];
        }
    }

    /** An immutable key-value pair containing shallow references. */
    public static final class Entry<K, V> {
        public final K key;
        public final V value;

        private Entry(K key, V value) {
            this.key = key;
            this.value = value;
        }
    }

    private final Stripe<K, V>[] stripes;

    @SuppressWarnings("unchecked")
    public ConcurrentDictionary() {
        stripes = (Stripe<K, V>[]) new Stripe<?, ?>[STRIPE_COUNT];
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe<K, V>();
        }
    }

    private static void requireNonNull(Object object) {
        if (object == null) {
            throw new NullPointerException();
        }
    }

    private static int hash(Object key) {
        int h = key.hashCode();
        h ^= h >>> 16;
        h *= 0x7feb352d;
        h ^= h >>> 15;
        h *= 0x846ca68b;
        h ^= h >>> 16;
        return h;
    }

    private Stripe<K, V> stripeFor(int hash) {
        return stripes[hash >>> 26];
    }

    private static int bucketIndex(int hash, int length) {
        return hash & (length - 1);
    }

    private static <K, V> Node<K, V> find(
            Stripe<K, V> stripe, int hash, K key) {
        int index = bucketIndex(hash, stripe.buckets.length);
        for (Node<K, V> node = stripe.buckets[index];
             node != null; node = node.next) {
            if (node.hash == hash && key.equals(node.key)) {
                return node;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static <K, V> void growIfNeeded(Stripe<K, V> stripe) {
        Node<K, V>[] oldBuckets = stripe.buckets;
        if (oldBuckets.length == MAX_BUCKET_COUNT
                || stripe.count + 1 <= (long) oldBuckets.length * 3 / 4) {
            return;
        }

        Node<K, V>[] newBuckets =
                (Node<K, V>[]) new Node<?, ?>[oldBuckets.length * 2];
        for (int i = 0; i < oldBuckets.length; i++) {
            Node<K, V> node = oldBuckets[i];
            while (node != null) {
                Node<K, V> next = node.next;
                int index = bucketIndex(node.hash, newBuckets.length);
                node.next = newBuckets[index];
                newBuckets[index] = node;
                node = next;
            }
        }
        stripe.buckets = newBuckets;
    }

    /** Returns the value for key, or null if key is absent. */
    public V get(K key) {
        requireNonNull(key);
        int hash = hash(key);
        Stripe<K, V> stripe = stripeFor(hash);
        synchronized (stripe) {
            Node<K, V> node = find(stripe, hash, key);
            return node == null ? null : node.value;
        }
    }

    public boolean containsKey(K key) {
        requireNonNull(key);
        int hash = hash(key);
        Stripe<K, V> stripe = stripeFor(hash);
        synchronized (stripe) {
            return find(stripe, hash, key) != null;
        }
    }

    /** Associates key with value and returns the previous value, or null. */
    public V put(K key, V value) {
        requireNonNull(key);
        requireNonNull(value);
        int hash = hash(key);
        Stripe<K, V> stripe = stripeFor(hash);
        synchronized (stripe) {
            Node<K, V> existing = find(stripe, hash, key);
            if (existing != null) {
                V previous = existing.value;
                existing.value = value;
                return previous;
            }

            Node<K, V> node = new Node<K, V>(hash, key, value, null);
            growIfNeeded(stripe);
            int index = bucketIndex(hash, stripe.buckets.length);
            node.next = stripe.buckets[index];
            stripe.buckets[index] = node;
            stripe.count++;
            return null;
        }
    }

    /** Inserts only if absent, returning the existing value or null. */
    public V putIfAbsent(K key, V value) {
        requireNonNull(key);
        requireNonNull(value);
        int hash = hash(key);
        Stripe<K, V> stripe = stripeFor(hash);
        synchronized (stripe) {
            Node<K, V> existing = find(stripe, hash, key);
            if (existing != null) {
                return existing.value;
            }

            Node<K, V> node = new Node<K, V>(hash, key, value, null);
            growIfNeeded(stripe);
            int index = bucketIndex(hash, stripe.buckets.length);
            node.next = stripe.buckets[index];
            stripe.buckets[index] = node;
            stripe.count++;
            return null;
        }
    }

    /** Replaces an existing value and returns the previous value, or null. */
    public V replace(K key, V value) {
        requireNonNull(key);
        requireNonNull(value);
        int hash = hash(key);
        Stripe<K, V> stripe = stripeFor(hash);
        synchronized (stripe) {
            Node<K, V> node = find(stripe, hash, key);
            if (node == null) {
                return null;
            }
            V previous = node.value;
            node.value = value;
            return previous;
        }
    }

    /** Removes key and returns its previous value, or null if absent. */
    public V remove(K key) {
        requireNonNull(key);
        int hash = hash(key);
        Stripe<K, V> stripe = stripeFor(hash);
        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            Node<K, V> previous = null;
            Node<K, V> node = stripe.buckets[index];
            while (node != null) {
                if (node.hash == hash && key.equals(node.key)) {
                    if (previous == null) {
                        stripe.buckets[index] = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    stripe.count--;
                    return node.value;
                }
                previous = node;
                node = node.next;
            }
            return null;
        }
    }

    /** Returns the exact number of mappings at one instant. */
    public long mappingCount() {
        return countWithLocks(0);
    }

    private long countWithLocks(int index) {
        if (index == stripes.length) {
            long total = 0;
            for (int i = 0; i < stripes.length; i++) {
                total += stripes[i].count;
            }
            return total;
        }
        synchronized (stripes[index]) {
            return countWithLocks(index + 1);
        }
    }

    /** Returns the count, saturated at the largest int value. */
    public int size() {
        long count = mappingCount();
        return count > 2147483647L ? 2147483647 : (int) count;
    }

    public boolean isEmpty() {
        return mappingCount() == 0;
    }

    /** Atomically removes all mappings. */
    public void clear() {
        clearWithLocks(0);
    }

    private void clearWithLocks(int index) {
        if (index == stripes.length) {
            for (int i = 0; i < stripes.length; i++) {
                Stripe<K, V> stripe = stripes[i];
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
     * Returns a shallow, point-in-time snapshot in unspecified order.
     * Throws IllegalStateException if the result cannot fit in a Java array.
     */
    public Entry<K, V>[] snapshot() {
        return snapshotWithLocks(0);
    }

    @SuppressWarnings("unchecked")
    private Entry<K, V>[] snapshotWithLocks(int index) {
        if (index == stripes.length) {
            long count = 0;
            for (int i = 0; i < stripes.length; i++) {
                count += stripes[i].count;
            }
            if (count > 2147483647L) {
                throw new IllegalStateException("Snapshot is too large");
            }

            Entry<K, V>[] result =
                    (Entry<K, V>[]) new Entry<?, ?>[(int) count];
            int position = 0;
            for (int i = 0; i < stripes.length; i++) {
                Node<K, V>[] buckets = stripes[i].buckets;
                for (int j = 0; j < buckets.length; j++) {
                    for (Node<K, V> node = buckets[j];
                         node != null; node = node.next) {
                        result[position++] =
                                new Entry<K, V>(node.key, node.value);
                    }
                }
            }
            return result;
        }
        synchronized (stripes[index]) {
            return snapshotWithLocks(index + 1);
        }
    }
}

/**
 * A striped, thread-safe hash map.
 *
 * Null keys and values are not supported. Keys must have stable hashCode and
 * equals behavior while stored in the map. Key and value methods should not
 * call back into this map.
 *
 * Ordinary operations lock only one stripe. Aggregate operations lock every
 * stripe in a fixed order. Monitor acquisition may block; no fairness
 * guarantee is made.
 */
@ConcurrentHashMap.ThreadSafe
public final class ConcurrentHashMap<K, V> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 16;
    private static final int INITIAL_BUCKETS = 16;
    private static final int MAX_BUCKETS = 1 << 28;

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
        int size;
        int threshold;

        @SuppressWarnings("unchecked")
        Stripe() {
            buckets = (Node<K, V>[]) new Node[INITIAL_BUCKETS];
            threshold = INITIAL_BUCKETS - (INITIAL_BUCKETS >>> 2);
        }

        @SuppressWarnings("unchecked")
        void grow() {
            int oldLength = buckets.length;
            if (oldLength == MAX_BUCKETS) {
                threshold = Integer.MAX_VALUE;
                return;
            }

            Node<K, V>[] newBuckets = (Node<K, V>[]) new Node[oldLength << 1];
            for (int i = 0; i < oldLength; i++) {
                Node<K, V> node = buckets[i];
                while (node != null) {
                    Node<K, V> next = node.next;
                    int index = (node.hash >>> 4) & (newBuckets.length - 1);
                    node.next = newBuckets[index];
                    newBuckets[index] = node;
                    node = next;
                }
            }
            buckets = newBuckets;
            threshold = newBuckets.length - (newBuckets.length >>> 2);
        }
    }

    /**
     * An immutable key-value pair returned as part of a snapshot.
     * The key and value objects themselves are not copied.
     */
    public static final class Entry<K, V> {
        private final K key;
        private final V value;

        private Entry(K key, V value) {
            this.key = key;
            this.value = value;
        }

        public K getKey() {
            return key;
        }

        public V getValue() {
            return value;
        }
    }

    private final Stripe<K, V>[] stripes;

    @SuppressWarnings("unchecked")
    public ConcurrentHashMap() {
        stripes = (Stripe<K, V>[]) new Stripe[STRIPE_COUNT];
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe<K, V>();
        }
    }

    private static int hash(Object key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    private static void requireValue(Object value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
    }

    private Stripe<K, V> stripeFor(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static int bucketIndex(int hash, int length) {
        return (hash >>> 4) & (length - 1);
    }

    public V get(Object key) {
        int hash = hash(key);
        Stripe<K, V> stripe = stripeFor(hash);
        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            for (Node<K, V> node = stripe.buckets[index];
                 node != null; node = node.next) {
                if (node.hash == hash && key.equals(node.key)) {
                    return node.value;
                }
            }
            return null;
        }
    }

    public boolean containsKey(Object key) {
        return get(key) != null;
    }

    /**
     * Associates the value with the key and returns the previous value,
     * or null if the key was absent.
     */
    public V put(K key, V value) {
        return putInternal(key, value, false);
    }

    /**
     * Associates the value only if the key is absent. Returns the existing
     * value, or null if the new mapping was inserted.
     */
    public V putIfAbsent(K key, V value) {
        return putInternal(key, value, true);
    }

    private V putInternal(K key, V value, boolean onlyIfAbsent) {
        int hash = hash(key);
        requireValue(value);
        Stripe<K, V> stripe = stripeFor(hash);
        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            for (Node<K, V> node = stripe.buckets[index];
                 node != null; node = node.next) {
                if (node.hash == hash && key.equals(node.key)) {
                    V previous = node.value;
                    if (!onlyIfAbsent) {
                        node.value = value;
                    }
                    return previous;
                }
            }

            if (stripe.size == Integer.MAX_VALUE) {
                throw new IllegalStateException("stripe is full");
            }
            if (stripe.size >= stripe.threshold) {
                stripe.grow();
                index = bucketIndex(hash, stripe.buckets.length);
            }
            stripe.buckets[index] =
                    new Node<K, V>(hash, key, value, stripe.buckets[index]);
            stripe.size++;
            return null;
        }
    }

    /**
     * Removes a mapping and returns its previous value, or null if absent.
     */
    public V remove(Object key) {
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
                    stripe.size--;
                    return node.value;
                }
                previous = node;
                node = node.next;
            }
            return null;
        }
    }

    /**
     * Removes the mapping only if its value equals the supplied value.
     */
    public boolean remove(Object key, Object value) {
        int hash = hash(key);
        requireValue(value);
        Stripe<K, V> stripe = stripeFor(hash);
        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            Node<K, V> previous = null;
            Node<K, V> node = stripe.buckets[index];
            while (node != null) {
                if (node.hash == hash && key.equals(node.key)) {
                    if (!value.equals(node.value)) {
                        return false;
                    }
                    if (previous == null) {
                        stripe.buckets[index] = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    stripe.size--;
                    return true;
                }
                previous = node;
                node = node.next;
            }
            return false;
        }
    }

    /**
     * Replaces an existing value and returns the previous value, or null
     * if the key was absent.
     */
    public V replace(K key, V value) {
        int hash = hash(key);
        requireValue(value);
        Stripe<K, V> stripe = stripeFor(hash);
        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            for (Node<K, V> node = stripe.buckets[index];
                 node != null; node = node.next) {
                if (node.hash == hash && key.equals(node.key)) {
                    V previous = node.value;
                    node.value = value;
                    return previous;
                }
            }
            return null;
        }
    }

    /**
     * Replaces a value only if it equals the expected value.
     */
    public boolean replace(K key, V expectedValue, V newValue) {
        int hash = hash(key);
        requireValue(expectedValue);
        requireValue(newValue);
        Stripe<K, V> stripe = stripeFor(hash);
        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            for (Node<K, V> node = stripe.buckets[index];
                 node != null; node = node.next) {
                if (node.hash == hash && key.equals(node.key)) {
                    if (!expectedValue.equals(node.value)) {
                        return false;
                    }
                    node.value = newValue;
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Returns the exact number of mappings.
     */
    public long longSize() {
        return sizeWithLocks(0);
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

    private long sizeWithLocks(int index) {
        if (index == stripes.length) {
            long count = 0;
            for (int i = 0; i < stripes.length; i++) {
                count += stripes[i].size;
            }
            return count;
        }
        synchronized (stripes[index]) {
            return sizeWithLocks(index + 1);
        }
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
                Stripe<K, V> stripe = stripes[i];
                for (int j = 0; j < stripe.buckets.length; j++) {
                    stripe.buckets[j] = null;
                }
                stripe.size = 0;
            }
            return;
        }
        synchronized (stripes[index]) {
            clearWithLocks(index + 1);
        }
    }

    /**
     * Returns an independent array representing one atomic snapshot.
     * Snapshot entries are immutable, but their keys and values are not copied.
     */
    public Entry<K, V>[] snapshot() {
        return snapshotWithLocks(0);
    }

    @SuppressWarnings("unchecked")
    private Entry<K, V>[] snapshotWithLocks(int index) {
        if (index == stripes.length) {
            long count = 0;
            for (int i = 0; i < stripes.length; i++) {
                count += stripes[i].size;
            }
            if (count > Integer.MAX_VALUE) {
                throw new OutOfMemoryError("snapshot is too large for an array");
            }

            Entry<K, V>[] result = (Entry<K, V>[]) new Entry[(int) count];
            int position = 0;
            for (int i = 0; i < stripes.length; i++) {
                Stripe<K, V> stripe = stripes[i];
                for (int j = 0; j < stripe.buckets.length; j++) {
                    for (Node<K, V> node = stripe.buckets[j];
                         node != null; node = node.next) {
                        result[position++] = new Entry<K, V>(node.key, node.value);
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

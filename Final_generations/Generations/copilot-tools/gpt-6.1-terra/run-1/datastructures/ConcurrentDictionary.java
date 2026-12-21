/**
 * A striped, thread-safe dictionary. Null keys and values are not supported.
 * Keys must have stable hashCode/equals implementations and must not call back
 * into this dictionary from those methods.
 *
 * Ordinary operations lock only one stripe. size, clear, and snapshot lock
 * every stripe in a fixed order. Lock acquisition may block.
 *
 * Ordinary operations take expected constant time, excluding resizing and
 * hash collisions. Snapshots are shallow and have unspecified iteration order.
 */
@ConcurrentDictionary.ThreadSafe
public final class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;
    private static final int INITIAL_CAPACITY = 16;
    private static final int MAX_CAPACITY = 1 << 30;

    private static final class Node {
        final int hash;
        final Object key;
        Object value;
        Node next;

        Node(int hash, Object key, Object value, Node next) {
            this.hash = hash;
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    private static final class Stripe {
        Node[] buckets = new Node[INITIAL_CAPACITY];
        long size;
    }

    /**
     * An immutable snapshot of key and value references.
     */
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
        int hash = key.hashCode();
        return hash ^ (hash >>> 16);
    }

    private Stripe stripeFor(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static int bucketFor(int hash, int length) {
        return (hash >>> 5) & (length - 1);
    }

    private static Node find(Stripe stripe, int hash, Object key) {
        int bucket = bucketFor(hash, stripe.buckets.length);
        for (Node node = stripe.buckets[bucket]; node != null; node = node.next) {
            if (node.hash == hash && key.equals(node.key)) {
                return node;
            }
        }
        return null;
    }

    /**
     * Returns the value associated with key, or null if absent.
     */
    @SuppressWarnings("unchecked")
    public V get(K key) {
        int hash = hash(key);
        Stripe stripe = stripeFor(hash);
        synchronized (stripe) {
            Node node = find(stripe, hash, key);
            return node == null ? null : (V) node.value;
        }
    }

    public boolean containsKey(K key) {
        int hash = hash(key);
        Stripe stripe = stripeFor(hash);
        synchronized (stripe) {
            return find(stripe, hash, key) != null;
        }
    }

    /**
     * Associates value with key and returns the previous value, or null.
     */
    @SuppressWarnings("unchecked")
    public V put(K key, V value) {
        int hash = hash(key);
        if (value == null) {
            throw new NullPointerException("value");
        }
        Stripe stripe = stripeFor(hash);
        synchronized (stripe) {
            Node existing = find(stripe, hash, key);
            if (existing != null) {
                V previous = (V) existing.value;
                existing.value = value;
                return previous;
            }

            Node node = new Node(hash, key, value, null);
            if (stripe.buckets.length < MAX_CAPACITY
                    && stripe.size + 1 > (long) stripe.buckets.length * 3 / 4) {
                resize(stripe);
            }
            int bucket = bucketFor(hash, stripe.buckets.length);
            node.next = stripe.buckets[bucket];
            stripe.buckets[bucket] = node;
            stripe.size++;
            return null;
        }
    }

    private static void resize(Stripe stripe) {
        Node[] oldBuckets = stripe.buckets;
        Node[] newBuckets = new Node[oldBuckets.length * 2];
        for (int i = 0; i < oldBuckets.length; i++) {
            Node node = oldBuckets[i];
            while (node != null) {
                Node next = node.next;
                int bucket = bucketFor(node.hash, newBuckets.length);
                node.next = newBuckets[bucket];
                newBuckets[bucket] = node;
                node = next;
            }
        }
        stripe.buckets = newBuckets;
    }

    /**
     * Removes key and returns its previous value, or null if absent.
     */
    @SuppressWarnings("unchecked")
    public V remove(K key) {
        int hash = hash(key);
        Stripe stripe = stripeFor(hash);
        synchronized (stripe) {
            int bucket = bucketFor(hash, stripe.buckets.length);
            Node previous = null;
            Node node = stripe.buckets[bucket];
            while (node != null) {
                if (node.hash == hash && key.equals(node.key)) {
                    if (previous == null) {
                        stripe.buckets[bucket] = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    stripe.size--;
                    return (V) node.value;
                }
                previous = node;
                node = node.next;
            }
            return null;
        }
    }

    public long size() {
        return sizeLocked(0);
    }

    private long sizeLocked(int index) {
        if (index == stripes.length) {
            long total = 0;
            for (int i = 0; i < stripes.length; i++) {
                total += stripes[i].size;
            }
            return total;
        }
        synchronized (stripes[index]) {
            return sizeLocked(index + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        clearLocked(0);
    }

    private void clearLocked(int index) {
        if (index == stripes.length) {
            for (int i = 0; i < stripes.length; i++) {
                Stripe stripe = stripes[i];
                for (int j = 0; j < stripe.buckets.length; j++) {
                    stripe.buckets[j] = null;
                }
                stripe.size = 0;
            }
            return;
        }
        synchronized (stripes[index]) {
            clearLocked(index + 1);
        }
    }

    /**
     * Returns a point-in-time snapshot. Throws IllegalStateException if the
     * number of entries cannot be represented by a Java array index.
     */
    public Snapshot<K, V> snapshot() {
        return snapshotLocked(0);
    }

    private Snapshot<K, V> snapshotLocked(int index) {
        if (index == stripes.length) {
            long total = 0;
            for (int i = 0; i < stripes.length; i++) {
                total += stripes[i].size;
            }
            if (total > Integer.MAX_VALUE) {
                throw new IllegalStateException("snapshot too large");
            }

            Object[] keys = new Object[(int) total];
            Object[] values = new Object[(int) total];
            int position = 0;
            for (int i = 0; i < stripes.length; i++) {
                Node[] buckets = stripes[i].buckets;
                for (int j = 0; j < buckets.length; j++) {
                    for (Node node = buckets[j]; node != null; node = node.next) {
                        keys[position] = node.key;
                        values[position] = node.value;
                        position++;
                    }
                }
            }
            return new Snapshot<K, V>(keys, values);
        }
        synchronized (stripes[index]) {
            return snapshotLocked(index + 1);
        }
    }
}

/**
 * A thread-safe striped hash map. Null keys and values are not supported.
 * Keys must maintain stable hashCode and equals behavior while in the map.
 * Operations wait for the necessary intrinsic locks; there is no capacity bound.
 */
@ConcurrentMap.ThreadSafe
public final class ConcurrentMap<K, V> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;
    private static final int STRIPE_BITS = 5;
    private static final int INITIAL_BUCKETS = 16;
    private static final int MAX_BUCKETS = 1 << 27;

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
            buckets = (Node<K, V>[]) new Node<?, ?>[INITIAL_BUCKETS];
        }
    }

    private final Stripe<K, V>[] stripes;

    @SuppressWarnings("unchecked")
    public ConcurrentMap() {
        stripes = (Stripe<K, V>[]) new Stripe<?, ?>[STRIPE_COUNT];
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

    private static int bucketIndex(int hash, int length) {
        return (hash >>> STRIPE_BITS) & (length - 1);
    }

    private Stripe<K, V> stripe(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    public V get(K key) {
        int hash = hash(key);
        Stripe<K, V> stripe = stripe(hash);
        synchronized (stripe) {
            Node<K, V> node = stripe.buckets[bucketIndex(hash, stripe.buckets.length)];
            while (node != null) {
                if (node.hash == hash && key.equals(node.key)) {
                    return node.value;
                }
                node = node.next;
            }
            return null;
        }
    }

    public boolean containsKey(K key) {
        return get(key) != null;
    }

    public V put(K key, V value) {
        int hash = hash(key);
        if (value == null) {
            throw new NullPointerException("value");
        }
        Stripe<K, V> stripe = stripe(hash);
        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            for (Node<K, V> node = stripe.buckets[index]; node != null; node = node.next) {
                if (node.hash == hash && key.equals(node.key)) {
                    V old = node.value;
                    node.value = value;
                    return old;
                }
            }
            if (stripe.buckets.length < MAX_BUCKETS
                    && stripe.count + 1 > stripe.buckets.length - (stripe.buckets.length >>> 2)) {
                grow(stripe);
                index = bucketIndex(hash, stripe.buckets.length);
            }
            stripe.buckets[index] = new Node<K, V>(hash, key, value, stripe.buckets[index]);
            stripe.count++;
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private void grow(Stripe<K, V> stripe) {
        Node<K, V>[] oldBuckets = stripe.buckets;
        Node<K, V>[] newBuckets = (Node<K, V>[]) new Node<?, ?>[oldBuckets.length * 2];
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

    public V remove(K key) {
        int hash = hash(key);
        Stripe<K, V> stripe = stripe(hash);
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

    /** Returns the number of mappings, capped at Integer.MAX_VALUE. */
    public int size() {
        return sizeLocked(0);
    }

    private int sizeLocked(int index) {
        if (index == stripes.length) {
            long total = 0;
            for (Stripe<K, V> stripe : stripes) {
                total += stripe.count;
                if (total >= Integer.MAX_VALUE) {
                    return Integer.MAX_VALUE;
                }
            }
            return (int) total;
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
            for (Stripe<K, V> stripe : stripes) {
                for (int i = 0; i < stripe.buckets.length; i++) {
                    stripe.buckets[i] = null;
                }
                stripe.count = 0;
            }
            return;
        }
        synchronized (stripes[index]) {
            clearLocked(index + 1);
        }
    }
}

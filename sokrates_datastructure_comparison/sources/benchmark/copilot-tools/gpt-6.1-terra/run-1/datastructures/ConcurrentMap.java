/**
 * A striped, thread-safe map. Null keys and values are not supported.
 * Keys must retain stable hashCode and equals behavior while in the map.
 *
 * Ordinary operations lock only one stripe. size(), isEmpty(), and clear()
 * lock all stripes in a fixed order and are atomic with respect to updates.
 */
@ConcurrentMap.ThreadSafe
public final class ConcurrentMap<K, V> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 16;
    private static final int INITIAL_CAPACITY = 16;
    private static final int MAX_CAPACITY = 1 << 30;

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
            buckets = (Node<K, V>[]) new Node<?, ?>[INITIAL_CAPACITY];
        }

        @SuppressWarnings("unchecked")
        void resize() {
            int oldCapacity = buckets.length;
            if (oldCapacity == MAX_CAPACITY) {
                return;
            }

            Node<K, V>[] newBuckets =
                    (Node<K, V>[]) new Node<?, ?>[oldCapacity << 1];

            for (int i = 0; i < oldCapacity; i++) {
                Node<K, V> node = buckets[i];
                while (node != null) {
                    Node<K, V> next = node.next;
                    int index = bucketIndex(node.hash, newBuckets.length);
                    node.next = newBuckets[index];
                    newBuckets[index] = node;
                    node = next;
                }
            }
            buckets = newBuckets;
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

    private static int bucketIndex(int hash, int capacity) {
        return (hash >>> 4) & (capacity - 1);
    }

    private Stripe<K, V> stripe(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static void requireValue(Object value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
    }

    public V get(K key) {
        int hash = hash(key);
        Stripe<K, V> stripe = stripe(hash);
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

    public boolean containsKey(K key) {
        return get(key) != null;
    }

    public V put(K key, V value) {
        return putInternal(key, value, false);
    }

    public V putIfAbsent(K key, V value) {
        return putInternal(key, value, true);
    }

    private V putInternal(K key, V value, boolean onlyIfAbsent) {
        requireValue(value);
        int hash = hash(key);
        Stripe<K, V> stripe = stripe(hash);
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

            int capacity = stripe.buckets.length;
            if (stripe.count >= capacity - (capacity >>> 2)
                    && capacity < MAX_CAPACITY) {
                stripe.resize();
                index = bucketIndex(hash, stripe.buckets.length);
            }
            stripe.buckets[index] =
                    new Node<K, V>(hash, key, value, stripe.buckets[index]);
            stripe.count++;
            return null;
        }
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

    public boolean remove(K key, V value) {
        requireValue(value);
        int hash = hash(key);
        Stripe<K, V> stripe = stripe(hash);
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
                    stripe.count--;
                    return true;
                }
                previous = node;
                node = node.next;
            }
            return false;
        }
    }

    public V replace(K key, V value) {
        requireValue(value);
        int hash = hash(key);
        Stripe<K, V> stripe = stripe(hash);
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

    public boolean replace(K key, V oldValue, V newValue) {
        requireValue(oldValue);
        requireValue(newValue);
        int hash = hash(key);
        Stripe<K, V> stripe = stripe(hash);
        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            for (Node<K, V> node = stripe.buckets[index];
                    node != null; node = node.next) {
                if (node.hash == hash && key.equals(node.key)) {
                    if (!oldValue.equals(node.value)) {
                        return false;
                    }
                    node.value = newValue;
                    return true;
                }
            }
            return false;
        }
    }

    /** Returns the number of entries, capped at Integer.MAX_VALUE. */
    public int size() {
        return sizeWithLocks(0);
    }

    private int sizeWithLocks(int index) {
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
            return sizeWithLocks(index + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        clearWithLocks(0);
    }

    private void clearWithLocks(int index) {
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
            clearWithLocks(index + 1);
        }
    }
}

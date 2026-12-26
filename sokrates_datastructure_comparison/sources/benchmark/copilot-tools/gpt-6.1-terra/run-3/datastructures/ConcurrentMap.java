/**
 * A striped, thread-safe map. Null keys and values are not supported.
 * Keys must have stable hashCode and equals implementations and must not
 * call back into this map from those implementations.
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
        Node<K, V>[] table;
        long size;

        @SuppressWarnings("unchecked")
        Stripe() {
            table = (Node<K, V>[]) new Node<?, ?>[INITIAL_CAPACITY];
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

    private static void requireValue(Object value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
    }

    private Stripe<K, V> stripe(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static int bucket(int hash, int length) {
        return (hash >>> 4) & (length - 1);
    }

    private Node<K, V> find(Stripe<K, V> stripe, int hash, Object key) {
        Node<K, V> node = stripe.table[bucket(hash, stripe.table.length)];
        while (node != null) {
            if (node.hash == hash && key.equals(node.key)) {
                return node;
            }
            node = node.next;
        }
        return null;
    }

    public V get(Object key) {
        int hash = hash(key);
        Stripe<K, V> stripe = stripe(hash);
        synchronized (stripe) {
            Node<K, V> node = find(stripe, hash, key);
            return node == null ? null : node.value;
        }
    }

    public boolean containsKey(Object key) {
        return get(key) != null;
    }

    public V put(K key, V value) {
        return putInternal(key, value, false);
    }

    public V putIfAbsent(K key, V value) {
        return putInternal(key, value, true);
    }

    private V putInternal(K key, V value, boolean onlyIfAbsent) {
        int hash = hash(key);
        requireValue(value);
        Stripe<K, V> stripe = stripe(hash);
        synchronized (stripe) {
            Node<K, V> node = find(stripe, hash, key);
            if (node != null) {
                V old = node.value;
                if (!onlyIfAbsent) {
                    node.value = value;
                }
                return old;
            }

            if (stripe.table.length < MAX_CAPACITY
                    && stripe.size >= stripe.table.length - stripe.table.length / 4) {
                resize(stripe);
            }
            int index = bucket(hash, stripe.table.length);
            stripe.table[index] = new Node<K, V>(hash, key, value, stripe.table[index]);
            stripe.size++;
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private void resize(Stripe<K, V> stripe) {
        Node<K, V>[] oldTable = stripe.table;
        Node<K, V>[] newTable =
                (Node<K, V>[]) new Node<?, ?>[oldTable.length * 2];
        for (int i = 0; i < oldTable.length; i++) {
            Node<K, V> node = oldTable[i];
            while (node != null) {
                Node<K, V> next = node.next;
                int index = bucket(node.hash, newTable.length);
                node.next = newTable[index];
                newTable[index] = node;
                node = next;
            }
        }
        stripe.table = newTable;
    }

    public V remove(Object key) {
        int hash = hash(key);
        Stripe<K, V> stripe = stripe(hash);
        synchronized (stripe) {
            int index = bucket(hash, stripe.table.length);
            Node<K, V> previous = null;
            Node<K, V> node = stripe.table[index];
            while (node != null) {
                if (node.hash == hash && key.equals(node.key)) {
                    if (previous == null) {
                        stripe.table[index] = node.next;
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

    public V replace(K key, V value) {
        int hash = hash(key);
        requireValue(value);
        Stripe<K, V> stripe = stripe(hash);
        synchronized (stripe) {
            Node<K, V> node = find(stripe, hash, key);
            if (node == null) {
                return null;
            }
            V old = node.value;
            node.value = value;
            return old;
        }
    }

    /**
     * Returns the number of entries, capped at Integer.MAX_VALUE.
     * The result represents a single instant during this call.
     */
    public int size() {
        return sizeLocked(0);
    }

    private int sizeLocked(int index) {
        synchronized (stripes[index]) {
            if (index + 1 < stripes.length) {
                return sizeLocked(index + 1);
            }
            long total = 0;
            for (int i = 0; i < stripes.length; i++) {
                total += stripes[i].size;
                if (total >= Integer.MAX_VALUE) {
                    return Integer.MAX_VALUE;
                }
            }
            return (int) total;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /** Removes all entries atomically. */
    public void clear() {
        clearLocked(0);
    }

    private void clearLocked(int index) {
        synchronized (stripes[index]) {
            if (index + 1 < stripes.length) {
                clearLocked(index + 1);
                return;
            }
            for (int i = 0; i < stripes.length; i++) {
                Stripe<K, V> stripe = stripes[i];
                for (int j = 0; j < stripe.table.length; j++) {
                    stripe.table[j] = null;
                }
                stripe.size = 0;
            }
        }
    }
}

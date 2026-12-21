@ConcurrentDictionary.ThreadSafe
@SuppressWarnings("unchecked")
public class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}


    private static final int STRIPE_COUNT = 16;
    private static final int STRIPE_MASK = STRIPE_COUNT - 1;
    private static final int INITIAL_BUCKETS_PER_STRIPE = 8;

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

    /**
     * A stripe owns a private hash table. Its intrinsic monitor (the Stripe object itself)
     * guards its table and count. Operations on different stripes never contend.
     */
    private static final class Stripe<K, V> {
        Node<K, V>[] table;
        int count;

        Stripe() {
            this.table = (Node<K, V>[]) new Node[INITIAL_BUCKETS_PER_STRIPE];
            this.count = 0;
        }
    }

    private final Stripe<K, V>[] stripes;

    /*
     * Policy for operations that cannot complete immediately:
     * The dictionary is unbounded, so insertions never have to wait for space.
     * Lookups and removals of absent keys complete immediately and return null / false.
     * The only waiting is the monitor acquisition itself, which is short and bounded
     * to one stripe (or all stripes in index order for size() and clear()).
     * No busy-waiting or sleeping is used, so no wait/notify coordination is required.
     * Null keys and null values are rejected with NullPointerException.
     */
    public ConcurrentDictionary() {
        this.stripes = (Stripe<K, V>[]) new Stripe[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe<K, V>();
        }
    }

    private static int spread(int h) {
        return h ^ (h >>> 16);
    }

    private Stripe<K, V> stripeFor(int hash) {
        return stripes[hash & STRIPE_MASK];
    }

    private static int bucketIndex(int hash, int tableLength) {
        return (hash >>> 4) & (tableLength - 1);
    }

    private static void checkKey(Object key) {
        if (key == null) {
            throw new NullPointerException("key must not be null");
        }
    }

    private static void checkValue(Object value) {
        if (value == null) {
            throw new NullPointerException("value must not be null");
        }
    }

    /** Locates a node for key within a stripe. Caller must hold the stripe's monitor. */
    private static <K, V> Node<K, V> findNode(Stripe<K, V> stripe, int hash, Object key) {
        Node<K, V> n = stripe.table[bucketIndex(hash, stripe.table.length)];
        while (n != null) {
            if (n.hash == hash && key.equals(n.key)) {
                return n;
            }
            n = n.next;
        }
        return null;
    }

    /** Doubles the table of a stripe and rehashes. Caller must hold the stripe's monitor. */
    private static <K, V> void resize(Stripe<K, V> stripe) {
        Node<K, V>[] oldTable = stripe.table;
        int newLength = oldTable.length << 1;
        Node<K, V>[] newTable = (Node<K, V>[]) new Node[newLength];
        for (int i = 0; i < oldTable.length; i++) {
            Node<K, V> n = oldTable[i];
            while (n != null) {
                Node<K, V> next = n.next;
                int idx = bucketIndex(n.hash, newLength);
                n.next = newTable[idx];
                newTable[idx] = n;
                n = next;
            }
        }
        stripe.table = newTable;
    }

    /**
     * Shared insertion logic. If onlyIfAbsent is true, an existing non-null mapping is kept.
     * Returns the previous value, or null if there was none.
     */
    private V putInternal(K key, V value, boolean onlyIfAbsent) {
        checkKey(key);
        checkValue(value);
        int hash = spread(key.hashCode());
        Stripe<K, V> stripe = stripeFor(hash);
        synchronized (stripe) {
            Node<K, V> existing = findNode(stripe, hash, key);
            if (existing != null) {
                V old = existing.value;
                if (!onlyIfAbsent) {
                    existing.value = value;
                }
                return old;
            }
            int idx = bucketIndex(hash, stripe.table.length);
            stripe.table[idx] = new Node<K, V>(hash, key, value, stripe.table[idx]);
            stripe.count++;
            if (stripe.count > stripe.table.length * 3 / 4) {
                resize(stripe);
            }
            return null;
        }
    }

    /** Associates value with key. Returns the previous value, or null if none. */
    public V put(K key, V value) {
        return putInternal(key, value, false);
    }

    /** Associates value with key only if no non-null mapping exists. Returns the existing value or null if inserted. */
    public V putIfAbsent(K key, V value) {
        return putInternal(key, value, true);
    }

    /** Returns the value mapped to key, or null if absent. */
    public V get(K key) {
        checkKey(key);
        int hash = spread(key.hashCode());
        Stripe<K, V> stripe = stripeFor(hash);
        synchronized (stripe) {
            Node<K, V> n = findNode(stripe, hash, key);
            return n == null ? null : n.value;
        }
    }

    /** Returns true if key is mapped. */
    public boolean containsKey(K key) {
        checkKey(key);
        int hash = spread(key.hashCode());
        Stripe<K, V> stripe = stripeFor(hash);
        synchronized (stripe) {
            return findNode(stripe, hash, key) != null;
        }
    }

    /** Removes the mapping for key. Returns the removed value, or null if absent. */
    public V remove(K key) {
        checkKey(key);
        int hash = spread(key.hashCode());
        Stripe<K, V> stripe = stripeFor(hash);
        synchronized (stripe) {
            int idx = bucketIndex(hash, stripe.table.length);
            Node<K, V> prev = null;
            Node<K, V> n = stripe.table[idx];
            while (n != null) {
                if (n.hash == hash && key.equals(n.key)) {
                    if (prev == null) {
                        stripe.table[idx] = n.next;
                    } else {
                        prev.next = n.next;
                    }
                    stripe.count--;
                    return n.value;
                }
                prev = n;
                n = n.next;
            }
            return null;
        }
    }

    /**
     * Returns a consistent snapshot of the number of mappings.
     * Acquires all stripe monitors in ascending index order, so it cannot deadlock
     * with single-stripe operations (which hold at most one monitor).
     */
    public int size() {
        return sizeLocked(0, 0);
    }

    private int sizeLocked(int index, int accumulated) {
        if (index == STRIPE_COUNT) {
            return accumulated;
        }
        Stripe<K, V> stripe = stripes[index];
        synchronized (stripe) {
            return sizeLocked(index + 1, accumulated + stripe.count);
        }
    }

    /** Returns true if the dictionary holds no mappings (consistent snapshot). */
    public boolean isEmpty() {
        return size() == 0;
    }

    /** Removes all mappings atomically with respect to the snapshot semantics of size(). */
    public void clear() {
        clearLocked(0);
    }

    private void clearLocked(int index) {
        if (index == STRIPE_COUNT) {
            return;
        }
        Stripe<K, V> stripe = stripes[index];
        synchronized (stripe) {
            clearLocked(index + 1);
            stripe.table = (Node<K, V>[]) new Node[INITIAL_BUCKETS_PER_STRIPE];
            stripe.count = 0;
        }
    }
}

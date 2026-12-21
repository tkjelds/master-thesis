@ThreadSafeHashMap.ThreadSafe
public final class ThreadSafeHashMap<K, V> {
    @interface ThreadSafe {}


    // Lock striping: the key space is partitioned into STRIPE_COUNT independent
    // segments. Each segment has its own monitor, bucket table, and entry count,
    // so operations on keys in different stripes proceed in parallel.
    private static final int STRIPE_SHIFT = 28;              // stripe = hash >>> 28
    private static final int STRIPE_COUNT = 1 << (32 - STRIPE_SHIFT); // 16
    private static final int INITIAL_BUCKETS_PER_STRIPE = 8; // must be a power of two

    private final Stripe<K, V>[] stripes;

    /*
     * Blocking / failure policy:
     *  - put, putIfAbsent, get, containsKey, remove never block on a condition;
     *    they only hold a single stripe monitor briefly. The map is unbounded,
     *    so puts never wait for capacity.
     *  - get on an absent key returns null immediately (it does not block).
     *  - awaitValue(key) blocks (using wait/notifyAll on the key's stripe) until
     *    the key is present, then returns its value.
     *  - Null keys and null values are rejected with NullPointerException.
     *  - size() takes all stripe monitors in ascending index order, producing a
     *    consistent snapshot; all multi-lock acquisitions use this order, so
     *    deadlock is impossible.
     */
    @SuppressWarnings("unchecked")
    public ThreadSafeHashMap() {
        stripes = (Stripe<K, V>[]) new Stripe[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe<K, V>(INITIAL_BUCKETS_PER_STRIPE);
        }
    }

    /** Associates value with key. Returns the previous value, or null if none. */
    public V put(K key, V value) {
        checkNotNull(key, "key");
        checkNotNull(value, "value");
        int hash = hash(key);
        Stripe<K, V> s = stripeFor(hash);
        synchronized (s) {
            Node<K, V> e = find(s, hash, key);
            if (e != null) {
                V old = e.value;
                e.value = value;
                return old;
            }
            insertNew(s, hash, key, value);
            s.notifyAll();
            return null;
        }
    }

    /** Associates value with key only if absent. Returns the existing value, or null if inserted. */
    public V putIfAbsent(K key, V value) {
        checkNotNull(key, "key");
        checkNotNull(value, "value");
        int hash = hash(key);
        Stripe<K, V> s = stripeFor(hash);
        synchronized (s) {
            Node<K, V> e = find(s, hash, key);
            if (e != null) {
                return e.value;
            }
            insertNew(s, hash, key, value);
            s.notifyAll();
            return null;
        }
    }

    /** Returns the value mapped to key, or null if absent. Never blocks on a condition. */
    public V get(K key) {
        checkNotNull(key, "key");
        int hash = hash(key);
        Stripe<K, V> s = stripeFor(hash);
        synchronized (s) {
            Node<K, V> e = find(s, hash, key);
            return e == null ? null : e.value;
        }
    }

    /**
     * Blocks until key is present, then returns its value.
     * Throws InterruptedException if the waiting thread is interrupted.
     */
    public V awaitValue(K key) throws InterruptedException {
        checkNotNull(key, "key");
        int hash = hash(key);
        Stripe<K, V> s = stripeFor(hash);
        synchronized (s) {
            Node<K, V> e;
            while ((e = find(s, hash, key)) == null) {
                s.wait();
            }
            return e.value;
        }
    }

    public boolean containsKey(K key) {
        checkNotNull(key, "key");
        int hash = hash(key);
        Stripe<K, V> s = stripeFor(hash);
        synchronized (s) {
            return find(s, hash, key) != null;
        }
    }

    /** Removes the mapping for key. Returns the removed value, or null if absent. */
    public V remove(K key) {
        checkNotNull(key, "key");
        int hash = hash(key);
        Stripe<K, V> s = stripeFor(hash);
        synchronized (s) {
            Node<K, V>[] table = s.table;
            int idx = hash & (table.length - 1);
            Node<K, V> prev = null;
            for (Node<K, V> n = table[idx]; n != null; prev = n, n = n.next) {
                if (n.hash == hash && (n.key == key || n.key.equals(key))) {
                    if (prev == null) {
                        table[idx] = n.next;
                    } else {
                        prev.next = n.next;
                    }
                    s.count--;
                    return n.value;
                }
            }
            return null;
        }
    }

    /** Returns a consistent snapshot of the number of mappings. */
    public int size() {
        return sizeFrom(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    // Acquires stripe monitors in ascending order (i, i+1, ...) and sums counts.
    private int sizeFrom(int i) {
        if (i == STRIPE_COUNT) {
            return 0;
        }
        Stripe<K, V> s = stripes[i];
        synchronized (s) {
            return s.count + sizeFrom(i + 1);
        }
    }

    // ---- internal helpers; callers must hold the stripe monitor ----

    private Node<K, V> find(Stripe<K, V> s, int hash, Object key) {
        Node<K, V>[] table = s.table;
        int idx = hash & (table.length - 1);
        for (Node<K, V> n = table[idx]; n != null; n = n.next) {
            if (n.hash == hash && (n.key == key || n.key.equals(key))) {
                return n;
            }
        }
        return null;
    }

    private void insertNew(Stripe<K, V> s, int hash, K key, V value) {
        Node<K, V>[] table = s.table;
        int idx = hash & (table.length - 1);
        table[idx] = new Node<K, V>(hash, key, value, table[idx]);
        s.count++;
        // Resize when load factor exceeds 0.75.
        if (s.count * 4 > table.length * 3) {
            resize(s);
        }
    }

    @SuppressWarnings("unchecked")
    private void resize(Stripe<K, V> s) {
        Node<K, V>[] old = s.table;
        int newCap = old.length << 1;
        Node<K, V>[] fresh = (Node<K, V>[]) new Node[newCap];
        for (int i = 0; i < old.length; i++) {
            Node<K, V> n = old[i];
            while (n != null) {
                Node<K, V> next = n.next;
                int idx = n.hash & (newCap - 1);
                n.next = fresh[idx];
                fresh[idx] = n;
                n = next;
            }
        }
        s.table = fresh;
    }

    private Stripe<K, V> stripeFor(int hash) {
        return stripes[hash >>> STRIPE_SHIFT];
    }

    private static int hash(Object key) {
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    private static void checkNotNull(Object o, String name) {
        if (o == null) {
            throw new NullPointerException(name + " must not be null");
        }
    }

    // ---- nested types ----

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
        int count;

        @SuppressWarnings("unchecked")
        Stripe(int capacity) {
            table = (Node<K, V>[]) new Node[capacity];
            count = 0;
        }
    }
}

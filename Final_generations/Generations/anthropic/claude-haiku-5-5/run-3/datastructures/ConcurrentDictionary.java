@ConcurrentDictionary.ThreadSafe
public final class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}


    private static final int STRIPE_COUNT = 16;      // must be a power of two
    private static final int STRIPE_MASK = STRIPE_COUNT - 1;
    private static final int INITIAL_BUCKETS = 8;    // per stripe, power of two
    private static final int BUCKET_SHIFT = 4;       // bits consumed by stripe selection

    private final Stripe<K, V>[] stripes;

    /**
     * Thread-safe dictionary using lock striping.
     *
     * Policy:
     *  - Keys and values must be non-null; otherwise NullPointerException is thrown.
     *  - put, putIfAbsent, get, containsKey, remove never block on a condition; they only
     *    contend for the monitor of a single stripe, so operations on different stripes
     *    proceed in parallel.
     *  - size() and clear() acquire all stripe monitors in ascending index order, giving
     *    a linearizable snapshot/whole-dictionary atomic operation without deadlock.
     *  - awaitKey(key) blocks (using wait/notifyAll on the stripe monitor, guarded by a
     *    while loop) until the key is present, then returns its value.
     *  - The dictionary is unbounded, so put never blocks for capacity.
     */
    @SuppressWarnings("unchecked")
    public ConcurrentDictionary() {
        stripes = (Stripe<K, V>[]) new Stripe[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe<K, V>(INITIAL_BUCKETS);
        }
    }

    /** Associates value with key. Returns the previous value, or null if none. */
    public V put(K key, V value) {
        checkNotNull(key);
        checkNotNull(value);
        int h = spread(key.hashCode());
        Stripe<K, V> s = stripeFor(h);
        synchronized (s) {
            return s.put(h, key, value, false);
        }
    }

    /** Associates value with key only if key is absent. Returns the existing value, or null if inserted. */
    public V putIfAbsent(K key, V value) {
        checkNotNull(key);
        checkNotNull(value);
        int h = spread(key.hashCode());
        Stripe<K, V> s = stripeFor(h);
        synchronized (s) {
            return s.put(h, key, value, true);
        }
    }

    /** Returns the value mapped to key, or null if absent. */
    public V get(K key) {
        checkNotNull(key);
        int h = spread(key.hashCode());
        Stripe<K, V> s = stripeFor(h);
        synchronized (s) {
            Node<K, V> n = s.find(h, key);
            return n == null ? null : n.value;
        }
    }

    /** Returns true if key is present. */
    public boolean containsKey(K key) {
        checkNotNull(key);
        int h = spread(key.hashCode());
        Stripe<K, V> s = stripeFor(h);
        synchronized (s) {
            return s.find(h, key) != null;
        }
    }

    /** Removes key. Returns the removed value, or null if absent. */
    public V remove(K key) {
        checkNotNull(key);
        int h = spread(key.hashCode());
        Stripe<K, V> s = stripeFor(h);
        synchronized (s) {
            return s.remove(h, key);
        }
    }

    /**
     * Blocks until key is present and returns its value. Waits on the stripe monitor
     * (releasing it while waiting) and is woken by notifyAll on insertions into that stripe.
     */
    public V awaitKey(K key) throws InterruptedException {
        checkNotNull(key);
        int h = spread(key.hashCode());
        Stripe<K, V> s = stripeFor(h);
        synchronized (s) {
            while (true) {
                Node<K, V> n = s.find(h, key);
                if (n != null) {
                    return n.value;
                }
                s.wait();
            }
        }
    }

    /** Returns a consistent snapshot count of all entries. */
    public int size() {
        return sizeFrom(0);
    }

    /** Returns true if the dictionary has no entries (consistent snapshot). */
    public boolean isEmpty() {
        return size() == 0;
    }

    /** Removes all entries atomically with respect to other operations. */
    public void clear() {
        clearFrom(0);
    }

    // ---------------------------------------------------------------- helpers

    private int sizeFrom(int i) {
        if (i == STRIPE_COUNT) {
            return 0;
        }
        synchronized (stripes[i]) {
            return stripes[i].count + sizeFrom(i + 1);
        }
    }

    private void clearFrom(int i) {
        if (i == STRIPE_COUNT) {
            return;
        }
        synchronized (stripes[i]) {
            stripes[i].clear();
            clearFrom(i + 1);
        }
    }

    private static int spread(int h) {
        return h ^ (h >>> 16);
    }

    private Stripe<K, V> stripeFor(int h) {
        return stripes[h & STRIPE_MASK];
    }

    private static void checkNotNull(Object o) {
        if (o == null) {
            throw new NullPointerException();
        }
    }

    // ---------------------------------------------------------------- inner types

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
     * A stripe owns a private chained hash table. All methods must be called while
     * holding the monitor of this stripe object.
     */
    private static final class Stripe<K, V> {
        private Node<K, V>[] table;
        int count;

        @SuppressWarnings("unchecked")
        Stripe(int buckets) {
            table = (Node<K, V>[]) new Node[buckets];
            count = 0;
        }

        private static int index(int h, int capacity) {
            return (h >>> BUCKET_SHIFT) & (capacity - 1);
        }

        Node<K, V> find(int h, Object key) {
            Node<K, V> n = table[index(h, table.length)];
            while (n != null) {
                if (n.hash == h && (n.key == key || n.key.equals(key))) {
                    return n;
                }
                n = n.next;
            }
            return null;
        }

        V put(int h, K key, V value, boolean onlyIfAbsent) {
            Node<K, V> existing = find(h, key);
            if (existing != null) {
                V old = existing.value;
                if (!onlyIfAbsent) {
                    existing.value = value;
                }
                return old;
            }
            int idx = index(h, table.length);
            table[idx] = new Node<K, V>(h, key, value, table[idx]);
            count++;
            if (count > table.length * 3 / 4) {
                resize();
            }
            notifyAll();   // wake awaitKey waiters on this stripe
            return null;
        }

        V remove(int h, Object key) {
            int idx = index(h, table.length);
            Node<K, V> prev = null;
            Node<K, V> n = table[idx];
            while (n != null) {
                if (n.hash == h && (n.key == key || n.key.equals(key))) {
                    if (prev == null) {
                        table[idx] = n.next;
                    } else {
                        prev.next = n.next;
                    }
                    count--;
                    return n.value;
                }
                prev = n;
                n = n.next;
            }
            return null;
        }

        void clear() {
            table = newTable(INITIAL_BUCKETS);
            count = 0;
        }

        private void resize() {
            Node<K, V>[] old = table;
            Node<K, V>[] bigger = newTable(old.length * 2);
            for (int i = 0; i < old.length; i++) {
                Node<K, V> n = old[i];
                while (n != null) {
                    Node<K, V> next = n.next;
                    int idx = index(n.hash, bigger.length);
                    n.next = bigger[idx];
                    bigger[idx] = n;
                    n = next;
                }
            }
            table = bigger;
        }

        @SuppressWarnings("unchecked")
        private static <K, V> Node<K, V>[] newTable(int capacity) {
            return (Node<K, V>[]) new Node[capacity];
        }
    }
}

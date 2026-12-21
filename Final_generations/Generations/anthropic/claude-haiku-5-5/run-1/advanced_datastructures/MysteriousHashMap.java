@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}


    /**
     * Consumer type for forEach. Declared here so the file needs no imports.
     */
    @FunctionalInterface
    public interface BiConsumer<T, U> {
        void accept(T t, U u);
    }

    private static final int STRIPE_COUNT = 16;              // power of two
    private static final int STRIPE_MASK = STRIPE_COUNT - 1;
    private static final int STRIPE_SHIFT = 4;               // bucket index uses hash bits above stripe bits
    private static final int INITIAL_BUCKETS_PER_STRIPE = 8; // power of two

    /*
     * Policy:
     *  - Null keys and null values are rejected with NullPointerException.
     *  - containsKey, get and forEach are lock-free. They read the stripe's volatile
     *    bucket-array reference once and then traverse immutable lists, so they never block.
     *  - put, remove and the per-stripe resize run under the owning stripe's monitor only.
     *    Lock acquisition is the only blocking; no operation waits on a condition, so no
     *    wait/notify is needed and no operation ever spins or sleeps.
     *  - The map is unbounded, so put never has to wait for space, and remove of an absent
     *    key returns null immediately.
     *  - size() sums the per-stripe volatile counts without locking. Like ConcurrentHashMap,
     *    the result is an estimate under concurrent updates, not an atomic snapshot.
     *  - forEach takes a per-stripe snapshot, not a map-wide one, and runs the consumer
     *    without holding any lock.
     */

    /** Immutable key-value pair that also serves as an immutable bucket-list link. */
    static final class Node<K, V> {
        final int hash;
        final K key;
        final V value;
        final Node<K, V> next;

        Node(int hash, K key, V value, Node<K, V> next) {
            this.hash = hash;
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    /**
     * A stripe owns its own bucket array. The array reference is volatile, and every
     * mutation under the lock republishes it with a volatile write so lock-free readers
     * observe completed updates.
     */
    static final class Stripe<K, V> {
        private volatile Node<K, V>[] buckets;  // read lock-free; written only under this monitor
        private volatile int size;              // written only under this monitor
        private int threshold;                  // guarded by this monitor

        Stripe(int capacity) {
            this.buckets = newTable(capacity);
            this.threshold = capacity * 3 / 4;
        }

        /** Lock-free lookup. */
        V get(K key, int hash) {
            Node<K, V>[] tab = buckets;
            Node<K, V> n = tab[indexFor(hash, tab.length)];
            for (; n != null; n = n.next) {
                if (n.hash == hash && key.equals(n.key)) {
                    return n.value;
                }
            }
            return null;
        }

        /** Locked insert or replace. Returns the previous value, or null if none. */
        V put(K key, int hash, V value) {
            synchronized (this) {
                Node<K, V>[] tab = buckets;
                int idx = indexFor(hash, tab.length);
                Node<K, V> head = tab[idx];
                Node<K, V> existing = findNode(head, hash, key);
                if (existing != null) {
                    V old = existing.value;
                    tab[idx] = replacePrefix(head, existing,
                            new Node<K, V>(hash, key, value, existing.next));
                    buckets = tab; // publish the mutation
                    return old;
                }
                tab[idx] = new Node<K, V>(hash, key, value, head);
                int newSize = size + 1;
                if (newSize > threshold) {
                    tab = grow(tab);   // builds a fully populated new array
                }
                size = newSize;
                buckets = tab;         // publish the mutation (and any new array)
                return null;
            }
        }

        /** Locked removal. Returns the removed value, or null if absent. */
        V remove(K key, int hash) {
            synchronized (this) {
                Node<K, V>[] tab = buckets;
                int idx = indexFor(hash, tab.length);
                Node<K, V> head = tab[idx];
                Node<K, V> target = findNode(head, hash, key);
                if (target == null) {
                    return null;
                }
                tab[idx] = replacePrefix(head, target, target.next);
                size = size - 1;
                buckets = tab; // publish the mutation
                return target.value;
            }
        }

        /** Returns the current stripe size. Lock-free. */
        int count() {
            return size;
        }

        /** Lock-free per-stripe snapshot traversal. */
        void forEachEntry(BiConsumer<K, V> consumer) {
            Node<K, V>[] tab = buckets;
            for (int i = 0; i < tab.length; i++) {
                for (Node<K, V> n = tab[i]; n != null; n = n.next) {
                    consumer.accept(n.key, n.value);
                }
            }
        }

        /** Reallocates this stripe's bucket array at double capacity. Caller holds the lock. */
        private Node<K, V>[] grow(Node<K, V>[] old) {
            Node<K, V>[] nt = newTable(old.length * 2);
            for (int i = 0; i < old.length; i++) {
                for (Node<K, V> n = old[i]; n != null; n = n.next) {
                    int j = indexFor(n.hash, nt.length);
                    nt[j] = new Node<K, V>(n.hash, n.key, n.value, nt[j]);
                }
            }
            threshold = nt.length * 3 / 4;
            return nt;
        }
    }

    private final Stripe<K, V>[] stripes;

    @SuppressWarnings("unchecked")
    public MysteriousHashMap() {
        Stripe<K, V>[] s = (Stripe<K, V>[]) new Stripe[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            s[i] = new Stripe<K, V>(INITIAL_BUCKETS_PER_STRIPE);
        }
        this.stripes = s;
    }

    public boolean containsKey(K k) {
        return get(k) != null;
    }

    public V get(K k) {
        if (k == null) {
            throw new NullPointerException("key");
        }
        int h = hash(k);
        return stripes[h & STRIPE_MASK].get(k, h);
    }

    public V put(K k, V v) {
        if (k == null || v == null) {
            throw new NullPointerException("key or value");
        }
        int h = hash(k);
        return stripes[h & STRIPE_MASK].put(k, h, v);
    }

    public V remove(K k) {
        if (k == null) {
            throw new NullPointerException("key");
        }
        int h = hash(k);
        return stripes[h & STRIPE_MASK].remove(k, h);
    }

    public int size() {
        int total = 0;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            total += stripes[i].count();
        }
        return total;
    }

    public void forEach(BiConsumer<K, V> consumer) {
        if (consumer == null) {
            throw new NullPointerException("consumer");
        }
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i].forEachEntry(consumer);
        }
    }

    // ---- helpers ----

    private static int hash(Object key) {
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    private static int indexFor(int hash, int length) {
        return (hash >>> STRIPE_SHIFT) & (length - 1);
    }

    private static <K, V> Node<K, V> findNode(Node<K, V> head, int hash, K key) {
        for (Node<K, V> n = head; n != null; n = n.next) {
            if (n.hash == hash && key.equals(n.key)) {
                return n;
            }
        }
        return null;
    }

    /**
     * Copies the nodes in front of target and links them to replacement, leaving the
     * original list unchanged. If target is the head, returns replacement directly.
     */
    private static <K, V> Node<K, V> replacePrefix(Node<K, V> head, Node<K, V> target,
                                                   Node<K, V> replacement) {
        if (head == target) {
            return replacement;
        }
        return new Node<K, V>(head.hash, head.key, head.value,
                replacePrefix(head.next, target, replacement));
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Node<K, V>[] newTable(int n) {
        return (Node<K, V>[]) new Node[n];
    }
}

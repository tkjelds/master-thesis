/**
 * MysteriousHashMap: a concurrent hash map with lock striping.
 *
 * Layout:
 *  - A top-level array holds references to Stripe objects, one per stripe.
 *  - Each Stripe owns its own bucket array (no bucket array is shared between stripes).
 *  - Each bucket is an immutable singly linked list of immutable Node key-value pairs.
 *    Updates never modify an existing list; they copy the affected prefix and publish
 *    a new head reference.
 *
 * Concurrency:
 *  - containsKey, get, and forEach take no locks. They read a stripe's volatile
 *    version counter, then its volatile table reference, then walk immutable lists.
 *    Every mutation writes bucket slots (or a new table) first and then performs a
 *    volatile write to the stripe's version, so a reader that observes a completed
 *    update also observes the bucket contents written before it.
 *  - put, remove, and size take only the monitor of the one stripe they touch
 *    (size visits stripes one at a time). There is no global lock.
 *
 * Blocking policy:
 *  - The map is unbounded, so no operation waits for capacity or for data.
 *    put never blocks on a full structure: a full stripe is reallocated (doubled)
 *    while its lock is held. remove on an absent key returns null immediately.
 *    Therefore no wait/notify is needed and none is used.
 *
 * Null keys and null values are rejected with NullPointerException, as in ConcurrentHashMap.
 */
@MysteriousHashMap.ThreadSafe
public final class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}


    private static final int STRIPE_BITS = 4;
    private static final int STRIPE_COUNT = 1 << STRIPE_BITS;
    private static final int STRIPE_MASK = STRIPE_COUNT - 1;
    private static final int INITIAL_BUCKETS_PER_STRIPE = 4;

    private final Stripe<K, V>[] stripes;

    /** Immutable key-value pair; the next pointer is final, so lists are immutable. */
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

    /** One stripe: owns its bucket array and its size. */
    static final class Stripe<K, V> {
        // Bucket array. Replaced (never mutated after publication) on reallocation.
        private volatile Node<K, V>[] table;
        // Incremented (volatile write) after every mutation, so lock-free readers
        // that read it before the table see the bucket writes that preceded it.
        private volatile int version;
        // Number of entries; guarded by this stripe's monitor.
        private int count;

        Stripe() {
            this.table = newTable(INITIAL_BUCKETS_PER_STRIPE);
            this.version = 0;
            this.count = 0;
        }
    }

    public MysteriousHashMap() {
        @SuppressWarnings("unchecked")
        Stripe<K, V>[] s = (Stripe<K, V>[]) new Stripe[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            s[i] = new Stripe<>();
        }
        this.stripes = s;
    }

    // ----------------------------------------------------------------- public API

    public boolean containsKey(K k) {
        checkKey(k);
        int h = spread(k.hashCode());
        return findNode(stripes[h & STRIPE_MASK], h, k) != null;
    }

    public V get(K k) {
        checkKey(k);
        int h = spread(k.hashCode());
        Node<K, V> n = findNode(stripes[h & STRIPE_MASK], h, k);
        return n == null ? null : n.value;
    }

    public V put(K k, V v) {
        checkKey(k);
        if (v == null) {
            throw new NullPointerException();
        }
        int h = spread(k.hashCode());
        Stripe<K, V> s = stripes[h & STRIPE_MASK];
        synchronized (s) {
            Node<K, V>[] t = s.table;
            int idx = bucketIndex(h, t.length);
            Node<K, V> head = t[idx];

            Node<K, V> old = null;
            for (Node<K, V> n = head; n != null; n = n.next) {
                if (n.hash == h && n.key.equals(k)) {
                    old = n;
                    break;
                }
            }

            if (old != null) {
                // Replace existing pair by copying the prefix up to it.
                Node<K, V> replacement = new Node<>(h, k, v, old.next);
                t[idx] = replacePrefix(head, old, replacement);
            } else {
                t[idx] = new Node<>(h, k, v, head);
                s.count++;
                if (s.count > t.length * 3 / 4) {
                    reallocate(s);
                }
            }
            s.version = s.version + 1; // volatile publish
            return old == null ? null : old.value;
        }
    }

    public V remove(K k) {
        checkKey(k);
        int h = spread(k.hashCode());
        Stripe<K, V> s = stripes[h & STRIPE_MASK];
        synchronized (s) {
            Node<K, V>[] t = s.table;
            int idx = bucketIndex(h, t.length);
            Node<K, V> head = t[idx];

            Node<K, V> found = null;
            for (Node<K, V> n = head; n != null; n = n.next) {
                if (n.hash == h && n.key.equals(k)) {
                    found = n;
                    break;
                }
            }
            if (found == null) {
                return null;
            }
            t[idx] = removePrefix(head, found);
            s.count--;
            s.version = s.version + 1; // volatile publish
            return found.value;
        }
    }

    public int size() {
        long total = 0;
        for (Stripe<K, V> s : stripes) {
            synchronized (s) {
                total += s.count;
            }
        }
        return total > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total;
    }

    /**
     * Lock-free, weakly consistent traversal: visits entries present in each stripe's
     * bucket array as observed at the time that stripe is read. The consumer is invoked
     * without holding any lock.
     */
    public void forEach(BiConsumer<K, V> consumer) {
        if (consumer == null) {
            throw new NullPointerException();
        }
        for (Stripe<K, V> s : stripes) {
            int ver = s.version;          // volatile read before the table
            Node<K, V>[] t = s.table;     // volatile read
            for (int i = 0; i < t.length; i++) {
                for (Node<K, V> n = t[i]; n != null; n = n.next) {
                    consumer.accept(n.key, n.value);
                }
            }
        }
    }

    // ----------------------------------------------------------------- helpers

    /** Lock-free lookup within one stripe. */
    private static <K, V> Node<K, V> findNode(Stripe<K, V> s, int h, Object k) {
        int ver = s.version;              // volatile read before the table
        Node<K, V>[] t = s.table;         // volatile read
        Node<K, V> n = t[bucketIndex(h, t.length)];
        for (; n != null; n = n.next) {
            if (n.hash == h && n.key.equals(k)) {
                return n;
            }
        }
        return null;
    }

    /** Must be called with the stripe's monitor held. Builds a new table; the old one is untouched. */
    private static <K, V> void reallocate(Stripe<K, V> s) {
        Node<K, V>[] old = s.table;
        Node<K, V>[] nt = newTable(old.length * 2);
        for (Node<K, V> bucket : old) {
            for (Node<K, V> n = bucket; n != null; n = n.next) {
                int j = bucketIndex(n.hash, nt.length);
                nt[j] = new Node<>(n.hash, n.key, n.value, nt[j]);
            }
        }
        s.table = nt; // volatile publish of fully built table
    }

    /** Returns a copy of 'head' in which 'target' is replaced by 'replacement'. */
    private static <K, V> Node<K, V> replacePrefix(Node<K, V> head, Node<K, V> target, Node<K, V> replacement) {
        if (head == target) {
            return replacement;
        }
        return new Node<>(head.hash, head.key, head.value,
                replacePrefix(head.next, target, replacement));
    }

    /** Returns a copy of 'head' with 'target' removed. */
    private static <K, V> Node<K, V> removePrefix(Node<K, V> head, Node<K, V> target) {
        if (head == target) {
            return head.next;
        }
        return new Node<>(head.hash, head.key, head.value,
                removePrefix(head.next, target));
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Node<K, V>[] newTable(int n) {
        return (Node<K, V>[]) new Node[n];
    }

    private static int spread(int h) {
        return h ^ (h >>> 16);
    }

    private static int bucketIndex(int h, int length) {
        return (h >>> STRIPE_BITS) & (length - 1);
    }

    private static void checkKey(Object k) {
        if (k == null) {
            throw new NullPointerException();
        }
    }
}

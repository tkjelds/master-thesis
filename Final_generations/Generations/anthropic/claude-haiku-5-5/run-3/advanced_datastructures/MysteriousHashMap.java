@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}


    /**
     * Minimal functional interface used by forEach. It is declared here so the
     * source file needs no imports. Lambdas and method references are compatible.
     */
    public interface BiConsumer<K, V> {
        void accept(K key, V value);
    }

    private static final int STRIPE_BITS = 4;
    private static final int STRIPE_COUNT = 1 << STRIPE_BITS;
    private static final int STRIPE_MASK = STRIPE_COUNT - 1;
    private static final int INITIAL_BUCKETS_PER_STRIPE = 4;
    private static final int MAX_BUCKETS_PER_STRIPE = 1 << 28;

    /*
     * Policy for operations that cannot complete immediately: the map is unbounded,
     * so put never has to wait for space, and get/containsKey/forEach never wait.
     * Stripe locks are held only for short bounded critical sections (bucket list
     * rebuilding or a single stripe rehash). No operation blocks indefinitely, so
     * wait/notifyAll is not needed. Null keys and values are rejected with
     * NullPointerException, as in ConcurrentHashMap.
     *
     * Reads are lock-free. Each writer finishes its array-element writes and then
     * performs a volatile write to the stripe's size field. A reader performs a
     * volatile read of that field before reading the table, so it observes the
     * writer's changes. Bucket lists and entries are immutable, so a reader always
     * sees a complete snapshot of a bucket.
     *
     * size() and forEach() are weakly consistent across stripes: each stripe is read
     * atomically, but the stripes are not read as one global snapshot. forEach
     * invokes the consumer without holding any lock.
     */

    private final Stripe<K, V>[] stripes;

    static final class Entry<K, V> {
        final K key;
        final V value;

        Entry(K key, V value) {
            this.key = key;
            this.value = value;
        }
    }

    static final class Bucket<K, V> {
        final Entry<K, V> entry;
        final Bucket<K, V> next;

        Bucket(Entry<K, V> entry, Bucket<K, V> next) {
            this.entry = entry;
            this.next = next;
        }
    }

    /**
     * Each stripe owns its own bucket array. The table and size fields are volatile
     * so readers can see updates without locks. The padding fields reduce false
     * sharing between neighboring Stripe objects.
     */
    static final class Stripe<K, V> {
        volatile Bucket<K, V>[] table;
        volatile int size;

        long pad1, pad2, pad3, pad4, pad5, pad6, pad7;

        @SuppressWarnings("unchecked")
        Stripe(int capacity) {
            table = (Bucket<K, V>[]) new Bucket[capacity];
        }
    }

    @SuppressWarnings("unchecked")
    public MysteriousHashMap() {
        stripes = (Stripe<K, V>[]) new Stripe[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe<K, V>(INITIAL_BUCKETS_PER_STRIPE);
        }
    }

    // ---------- public operations ----------

    public boolean containsKey(K key) {
        checkKey(key);
        int h = spread(key.hashCode());
        Stripe<K, V> s = stripes[h & STRIPE_MASK];
        int ignored = s.size;                 // volatile read: acquire
        Bucket<K, V>[] t = s.table;
        return findNode(t[bucketIndex(h, t.length)], key) != null;
    }

    public V get(K key) {
        checkKey(key);
        int h = spread(key.hashCode());
        Stripe<K, V> s = stripes[h & STRIPE_MASK];
        int ignored = s.size;                 // volatile read: acquire
        Bucket<K, V>[] t = s.table;
        Bucket<K, V> target = findNode(t[bucketIndex(h, t.length)], key);
        return target == null ? null : target.entry.value;
    }

    public V put(K key, V value) {
        checkKey(key);
        checkValue(value);
        int h = spread(key.hashCode());
        Stripe<K, V> s = stripes[h & STRIPE_MASK];
        synchronized (s) {
            Bucket<K, V>[] t = s.table;
            int idx = bucketIndex(h, t.length);
            Bucket<K, V> head = t[idx];
            Bucket<K, V> target = findNode(head, key);
            int count = s.size;

            if (target != null) {
                V old = target.entry.value;
                Bucket<K, V> replacement =
                        new Bucket<K, V>(new Entry<K, V>(key, value), target.next);
                t[idx] = replaceNode(head, target, replacement);
                s.size = count;               // volatile publish
                return old;
            }

            int newCount = count + 1;
            // Load factor 0.75 per stripe.
            if (newCount > (t.length / 4) * 3 && t.length < MAX_BUCKETS_PER_STRIPE) {
                Bucket<K, V>[] nt = rehash(t, t.length * 2);
                int j = bucketIndex(h, nt.length);
                nt[j] = new Bucket<K, V>(new Entry<K, V>(key, value), nt[j]);
                s.table = nt;                 // volatile publish of new array
                s.size = newCount;            // volatile publish of new count
                return null;
            }

            t[idx] = new Bucket<K, V>(new Entry<K, V>(key, value), head);
            s.size = newCount;                // volatile publish
            return null;
        }
    }

    public V remove(K key) {
        checkKey(key);
        int h = spread(key.hashCode());
        Stripe<K, V> s = stripes[h & STRIPE_MASK];
        synchronized (s) {
            Bucket<K, V>[] t = s.table;
            int idx = bucketIndex(h, t.length);
            Bucket<K, V> head = t[idx];
            Bucket<K, V> target = findNode(head, key);
            if (target == null) {
                return null;
            }
            t[idx] = replaceNode(head, target, target.next);
            int count = s.size;
            s.size = count - 1;               // volatile publish
            return target.entry.value;
        }
    }

    public int size() {
        long total = 0;
        for (Stripe<K, V> s : stripes) {
            synchronized (s) {
                total += s.size;
            }
        }
        return total > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total;
    }

    public void forEach(BiConsumer<K, V> consumer) {
        if (consumer == null) {
            throw new NullPointerException();
        }
        for (Stripe<K, V> s : stripes) {
            int ignored = s.size;             // volatile read: acquire
            Bucket<K, V>[] t = s.table;
            for (Bucket<K, V> head : t) {
                for (Bucket<K, V> b = head; b != null; b = b.next) {
                    consumer.accept(b.entry.key, b.entry.value);
                }
            }
        }
    }

    // ---------- helpers ----------

    private static void checkKey(Object key) {
        if (key == null) {
            throw new NullPointerException("null key");
        }
    }

    private static void checkValue(Object value) {
        if (value == null) {
            throw new NullPointerException("null value");
        }
    }

    private static int spread(int h) {
        return h ^ (h >>> 16);
    }

    // Stripe index uses the low STRIPE_BITS bits; bucket index uses the higher bits.
    private static int bucketIndex(int spreadHash, int length) {
        return (spreadHash >>> STRIPE_BITS) & (length - 1);
    }

    private static <K, V> Bucket<K, V> findNode(Bucket<K, V> head, Object key) {
        for (Bucket<K, V> b = head; b != null; b = b.next) {
            if (key.equals(b.entry.key)) {
                return b;
            }
        }
        return null;
    }

    /**
     * Returns a copy of the list with target replaced by replacement. The prefix
     * before target is copied, so the original (possibly visible to readers) list
     * is never mutated.
     */
    private static <K, V> Bucket<K, V> replaceNode(Bucket<K, V> head,
                                                   Bucket<K, V> target,
                                                   Bucket<K, V> replacement) {
        if (head == null) {
            return null;
        }
        if (head == target) {
            return replacement;
        }
        return new Bucket<K, V>(head.entry, replaceNode(head.next, target, replacement));
    }

    /**
     * Builds a new bucket array for a single stripe. The old array is not modified,
     * so concurrent lock-free readers keep a consistent view.
     */
    @SuppressWarnings("unchecked")
    private static <K, V> Bucket<K, V>[] rehash(Bucket<K, V>[] old, int newLength) {
        Bucket<K, V>[] nt = (Bucket<K, V>[]) new Bucket[newLength];
        for (Bucket<K, V> head : old) {
            for (Bucket<K, V> b = head; b != null; b = b.next) {
                int h = spread(b.entry.key.hashCode());
                int j = bucketIndex(h, newLength);
                nt[j] = new Bucket<K, V>(b.entry, nt[j]);
            }
        }
        return nt;
    }
}

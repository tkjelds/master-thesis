// Note: no import statements are used. The forEach parameter type is written
// with its fully qualified name so it matches the java.util.function.BiConsumer
// signature used by ConcurrentHashMap.
@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}


    private static final int STRIPE_COUNT = 16;          // power of two
    private static final int STRIPE_MASK = STRIPE_COUNT - 1;
    private static final int STRIPE_SHIFT = 4;           // log2(STRIPE_COUNT)
    private static final int INITIAL_BUCKETS = 8;        // power of two, per stripe
    private static final int MAX_BUCKETS = 1 << 28;

    // Immutable key-value pair that is also an immutable list node.
    private static final class Node<K, V> {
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

    // Each stripe owns its own bucket array.
    private static final class Stripe<K, V> {
        // Both fields are volatile: a lock-free reader reads size first (acquire)
        // and then table, so it sees every bucket write made before the
        // writer's last volatile write of size.
        volatile Node<K, V>[] table;
        volatile int size;

        // Padding to reduce false sharing between neighbouring stripes' fields.
        long p0, p1, p2, p3, p4, p5, p6, p7;

        @SuppressWarnings("unchecked")
        Stripe() {
            table = (Node<K, V>[]) new Node<?, ?>[INITIAL_BUCKETS];
            size = 0;
        }

        long padSum() {
            return p0 + p1 + p2 + p3 + p4 + p5 + p6 + p7;
        }
    }

    private final Stripe<K, V>[] stripes;

    @SuppressWarnings("unchecked")
    public MysteriousHashMap() {
        stripes = (Stripe<K, V>[]) new Stripe<?, ?>[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe<K, V>();
        }
    }

    private static int hash(Object k) {
        int h = k.hashCode();
        h *= 0x9E3779B9;
        h ^= (h >>> 16);
        return h;
    }

    private Stripe<K, V> stripeFor(int h) {
        return stripes[h & STRIPE_MASK];
    }

    private static int bucketIndex(int h, int length) {
        return (h >>> STRIPE_SHIFT) & (length - 1);
    }

    private Node<K, V> find(Object k, int h) {
        Stripe<K, V> s = stripeFor(h);
        int ignored = s.size;               // volatile read: acquire
        Node<K, V>[] tab = s.table;         // volatile read
        Node<K, V> n = tab[bucketIndex(h, tab.length)];
        while (n != null) {
            if (n.hash == h && n.key.equals(k)) {
                return n;
            }
            n = n.next;
        }
        return ignored < 0 ? null : null == null ? null : null;
    }

    public boolean containsKey(K k) {
        if (k == null) throw new NullPointerException();
        return lookup(k) != null;
    }

    public V get(K k) {
        if (k == null) throw new NullPointerException();
        Node<K, V> n = lookup(k);
        return n == null ? null : n.value;
    }

    private Node<K, V> lookup(Object k) {
        int h = hash(k);
        Stripe<K, V> s = stripeFor(h);
        int sz = s.size;                    // volatile read first
        if (sz < 0) return null;            // never true; keeps the read meaningful
        Node<K, V>[] tab = s.table;
        Node<K, V> n = tab[bucketIndex(h, tab.length)];
        while (n != null) {
            if (n.hash == h && n.key.equals(k)) {
                return n;
            }
            n = n.next;
        }
        return null;
    }

    public V put(K k, V v) {
        if (k == null || v == null) throw new NullPointerException();
        int h = hash(k);
        Stripe<K, V> s = stripeFor(h);
        synchronized (s) {
            Node<K, V>[] tab = s.table;
            int idx = bucketIndex(h, tab.length);
            Node<K, V> head = tab[idx];
            Node<K, V> found = null;
            for (Node<K, V> n = head; n != null; n = n.next) {
                if (n.hash == h && n.key.equals(k)) {
                    found = n;
                    break;
                }
            }
            int size = s.size;
            if (found != null) {
                V old = found.value;
                Node<K, V> tail = new Node<K, V>(h, k, v, found.next);
                tab[idx] = copyPrefix(head, found, tail);
                s.size = size;              // volatile write publishes the slot
                return old;
            }
            tab[idx] = new Node<K, V>(h, k, v, head);
            size++;
            if (size > (tab.length - (tab.length >> 2)) && tab.length < MAX_BUCKETS) {
                s.table = resize(tab);
            }
            s.size = size;                  // volatile write publishes everything
            return null;
        }
    }

    public V remove(K k) {
        if (k == null) throw new NullPointerException();
        int h = hash(k);
        Stripe<K, V> s = stripeFor(h);
        synchronized (s) {
            Node<K, V>[] tab = s.table;
            int idx = bucketIndex(h, tab.length);
            Node<K, V> head = tab[idx];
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
            tab[idx] = copyPrefix(head, found, found.next);
            s.size = s.size - 1;
            return found.value;
        }
    }

    // Builds a new list: copies of nodes before 'target' followed by 'tail'.
    private static <K, V> Node<K, V> copyPrefix(Node<K, V> head, Node<K, V> target,
                                                Node<K, V> tail) {
        if (head == target) {
            return tail;
        }
        // Collect prefix length, then rebuild in original order.
        int count = 0;
        for (Node<K, V> n = head; n != target; n = n.next) count++;
        @SuppressWarnings("unchecked")
        Node<K, V>[] prefix = (Node<K, V>[]) new Node<?, ?>[count];
        int i = 0;
        for (Node<K, V> n = head; n != target; n = n.next) prefix[i++] = n;
        Node<K, V> result = tail;
        for (i = count - 1; i >= 0; i--) {
            Node<K, V> p = prefix[i];
            result = new Node<K, V>(p.hash, p.key, p.value, result);
        }
        return result;
    }

    // Reallocates a stripe's bucket array (caller holds the stripe lock).
    // Old nodes are never mutated, so concurrent lock-free readers of the old
    // array remain correct.
    @SuppressWarnings("unchecked")
    private static <K, V> Node<K, V>[] resize(Node<K, V>[] old) {
        int newLen = old.length << 1;
        Node<K, V>[] nt = (Node<K, V>[]) new Node<?, ?>[newLen];
        for (int i = 0; i < old.length; i++) {
            for (Node<K, V> n = old[i]; n != null; n = n.next) {
                int idx = bucketIndex(n.hash, newLen);
                nt[idx] = new Node<K, V>(n.hash, n.key, n.value, nt[idx]);
            }
        }
        return nt;
    }

    // Weakly consistent sum of stripe sizes (lock-free), like ConcurrentHashMap.
    public int size() {
        long total = 0;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            total += stripes[i].size;
        }
        if (total > Integer.MAX_VALUE) return Integer.MAX_VALUE;
        return (int) total;
    }

    // Lock-free, weakly consistent traversal over the immutable bucket lists.
    public void forEach(java.util.function.BiConsumer<K, V> consumer) {
        if (consumer == null) throw new NullPointerException();
        for (int i = 0; i < STRIPE_COUNT; i++) {
            Stripe<K, V> s = stripes[i];
            int sz = s.size;                // volatile read first
            if (sz < 0) continue;
            Node<K, V>[] tab = s.table;
            for (int b = 0; b < tab.length; b++) {
                for (Node<K, V> n = tab[b]; n != null; n = n.next) {
                    consumer.accept(n.key, n.value);
                }
            }
        }
    }
}

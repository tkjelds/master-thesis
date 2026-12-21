interface BiConsumer<K, V> {
    void accept(K k, V v);
}

@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}

    private static final int STRIPES = 32;
    private static final int STRIPE_MASK = STRIPES - 1;
    private static final int STRIPE_BITS = 5;
    private static final int INITIAL_BUCKETS = 8;

    // Immutable key-value pair that is also an immutable list cell.
    private static final class Node<K, V> {
        final K key;
        final V value;
        final Node<K, V> next;

        Node(K key, V value, Node<K, V> next) {
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    // Each stripe owns its own bucket array.
    private static final class Stripe<K, V> {
        // Volatile reference: readers read it before reading elements; writers
        // re-assign it after modifying elements (publishes the element writes).
        volatile Node<K, V>[] buckets;
        // Guarded by this stripe's monitor.
        int size;

        @SuppressWarnings("unchecked")
        Stripe() {
            buckets = (Node<K, V>[]) new Node[INITIAL_BUCKETS];
            size = 0;
        }
    }

    private final Stripe<K, V>[] stripes;

    @SuppressWarnings("unchecked")
    public MysteriousHashMap() {
        stripes = (Stripe<K, V>[]) new Stripe[STRIPES];
        for (int i = 0; i < STRIPES; i++) {
            stripes[i] = new Stripe<K, V>();
        }
    }

    private static int hash(Object k) {
        int h = k.hashCode();
        return h ^ (h >>> 16);
    }

    private static int stripeIndex(int h) {
        return h & STRIPE_MASK;
    }

    private static int bucketIndex(int h, int length) {
        return (h >>> STRIPE_BITS) & (length - 1);
    }

    private static <K, V> Node<K, V> find(Node<K, V> list, Object k) {
        while (list != null) {
            if (list.key.equals(k)) {
                return list;
            }
            list = list.next;
        }
        return null;
    }

    // Returns a copy of the list without the node holding key k (list unchanged).
    private static <K, V> Node<K, V> without(Node<K, V> list, Object k) {
        if (list == null) {
            return null;
        }
        if (list.key.equals(k)) {
            return list.next;
        }
        Node<K, V> rest = without(list.next, k);
        if (rest == list.next) {
            return list;
        }
        return new Node<K, V>(list.key, list.value, rest);
    }

    public boolean containsKey(K k) {
        if (k == null) throw new NullPointerException();
        int h = hash(k);
        Stripe<K, V> s = stripes[stripeIndex(h)];
        Node<K, V>[] table = s.buckets;
        return find(table[bucketIndex(h, table.length)], k) != null;
    }

    public V get(K k) {
        if (k == null) throw new NullPointerException();
        int h = hash(k);
        Stripe<K, V> s = stripes[stripeIndex(h)];
        Node<K, V>[] table = s.buckets;
        Node<K, V> n = find(table[bucketIndex(h, table.length)], k);
        return n == null ? null : n.value;
    }

    public V put(K k, V v) {
        if (k == null || v == null) throw new NullPointerException();
        int h = hash(k);
        Stripe<K, V> s = stripes[stripeIndex(h)];
        synchronized (s) {
            Node<K, V>[] table = s.buckets;
            int b = bucketIndex(h, table.length);
            Node<K, V> list = table[b];
            Node<K, V> existing = find(list, k);
            V old = null;
            if (existing != null) {
                old = existing.value;
                list = without(list, k);
            } else {
                s.size++;
            }
            table[b] = new Node<K, V>(k, v, list);
            if (existing == null && s.size > table.length * 3 / 4) {
                table = resize(s, table);
            }
            s.buckets = table; // volatile write publishes element updates
            return old;
        }
    }

    // Called with the stripe lock held; reallocates only this stripe's array.
    @SuppressWarnings("unchecked")
    private Node<K, V>[] resize(Stripe<K, V> s, Node<K, V>[] old) {
        Node<K, V>[] fresh = (Node<K, V>[]) new Node[old.length * 2];
        for (int i = 0; i < old.length; i++) {
            for (Node<K, V> n = old[i]; n != null; n = n.next) {
                int b = bucketIndex(hash(n.key), fresh.length);
                fresh[b] = new Node<K, V>(n.key, n.value, fresh[b]);
            }
        }
        return fresh;
    }

    public V remove(K k) {
        if (k == null) throw new NullPointerException();
        int h = hash(k);
        Stripe<K, V> s = stripes[stripeIndex(h)];
        synchronized (s) {
            Node<K, V>[] table = s.buckets;
            int b = bucketIndex(h, table.length);
            Node<K, V> list = table[b];
            Node<K, V> existing = find(list, k);
            if (existing == null) {
                return null;
            }
            table[b] = without(list, k);
            s.size--;
            s.buckets = table; // publish
            return existing.value;
        }
    }

    public int size() {
        int total = 0;
        for (int i = 0; i < STRIPES; i++) {
            Stripe<K, V> s = stripes[i];
            synchronized (s) {
                total += s.size;
            }
        }
        return total;
    }

    public void forEach(BiConsumer<K, V> consumer) {
        for (int i = 0; i < STRIPES; i++) {
            Node<K, V>[] table = stripes[i].buckets;
            for (int j = 0; j < table.length; j++) {
                for (Node<K, V> n = table[j]; n != null; n = n.next) {
                    consumer.accept(n.key, n.value);
                }
            }
        }
    }
}

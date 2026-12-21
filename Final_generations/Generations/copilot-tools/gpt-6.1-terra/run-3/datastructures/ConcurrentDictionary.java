/**
 * A striped, thread-safe dictionary. Keys and values must be non-null.
 * get, put and remove return null when no previous mapping exists.
 * Storage grows as needed.
 */
@ConcurrentDictionary.ThreadSafe
public final class ConcurrentDictionary<K, V> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 16;
    private static final int INITIAL_BUCKETS = 16;
    private static final int MAX_BUCKETS = 1 << 30;

    private static final class Node {
        final int hash;
        final Object key;
        Object value;
        Node next;

        Node(int hash, Object key, Object value, Node next) {
            this.hash = hash;
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    private static final class Stripe {
        Node[] buckets = new Node[INITIAL_BUCKETS];
        long size;
    }

    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    public ConcurrentDictionary() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    private static int hash(Object key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    private Stripe stripe(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static int bucket(int hash, int length) {
        return (hash >>> 4) & (length - 1);
    }

    private static Node find(Stripe stripe, int hash, Object key) {
        Node node = stripe.buckets[bucket(hash, stripe.buckets.length)];
        while (node != null) {
            if (node.hash == hash && (node.key == key || key.equals(node.key))) {
                return node;
            }
            node = node.next;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private V value(Object value) {
        return (V) value;
    }

    public V get(K key) {
        int hash = hash(key);
        Stripe stripe = stripe(hash);
        synchronized (stripe) {
            Node node = find(stripe, hash, key);
            return node == null ? null : value(node.value);
        }
    }

    public boolean containsKey(K key) {
        int hash = hash(key);
        Stripe stripe = stripe(hash);
        synchronized (stripe) {
            return find(stripe, hash, key) != null;
        }
    }

    public V put(K key, V value) {
        int hash = hash(key);
        if (value == null) {
            throw new NullPointerException("value");
        }
        Stripe stripe = stripe(hash);
        synchronized (stripe) {
            Node node = find(stripe, hash, key);
            if (node != null) {
                V previous = value(node.value);
                node.value = value;
                return previous;
            }
            if (stripe.buckets.length < MAX_BUCKETS
                    && stripe.size + 1 > (long) stripe.buckets.length * 3 / 4) {
                grow(stripe);
            }
            int index = bucket(hash, stripe.buckets.length);
            stripe.buckets[index] = new Node(hash, key, value, stripe.buckets[index]);
            stripe.size++;
            return null;
        }
    }

    private static void grow(Stripe stripe) {
        Node[] expanded = new Node[stripe.buckets.length * 2];
        for (int i = 0; i < stripe.buckets.length; i++) {
            Node node = stripe.buckets[i];
            while (node != null) {
                Node next = node.next;
                int index = bucket(node.hash, expanded.length);
                node.next = expanded[index];
                expanded[index] = node;
                node = next;
            }
        }
        stripe.buckets = expanded;
    }

    public V remove(K key) {
        int hash = hash(key);
        Stripe stripe = stripe(hash);
        synchronized (stripe) {
            int index = bucket(hash, stripe.buckets.length);
            Node previous = null;
            Node node = stripe.buckets[index];
            while (node != null) {
                if (node.hash == hash && (node.key == key || key.equals(node.key))) {
                    if (previous == null) {
                        stripe.buckets[index] = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    stripe.size--;
                    return value(node.value);
                }
                previous = node;
                node = node.next;
            }
            return null;
        }
    }

    /** Returns the exact number of mappings at one instant. */
    public long size() {
        return allStripes(0, false);
    }

    /** Atomically removes all mappings. */
    public void clear() {
        allStripes(0, true);
    }

    private long allStripes(int index, boolean clear) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return allStripes(index + 1, clear);
            }
        }
        long total = 0;
        for (int i = 0; i < stripes.length; i++) {
            Stripe stripe = stripes[i];
            total += stripe.size;
            if (clear) {
                for (int j = 0; j < stripe.buckets.length; j++) {
                    stripe.buckets[j] = null;
                }
                stripe.size = 0;
            }
        }
        return total;
    }
}

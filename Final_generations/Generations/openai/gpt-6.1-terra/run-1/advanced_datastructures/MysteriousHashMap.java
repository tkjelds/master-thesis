@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 16;
    private static final int STRIPE_BITS = 4;
    private static final int INITIAL_BUCKET_COUNT = 16;
    private static final int MAX_BUCKET_COUNT = 1 << 28;

    private static final class Node<K, V> {
        final K key;
        final V value;
        final int hash;
        final Node<K, V> next;

        Node(K key, V value, int hash, Node<K, V> next) {
            this.key = key;
            this.value = value;
            this.hash = hash;
            this.next = next;
        }
    }

    private static final class Bucket<K, V> {
        volatile Node<K, V> head;
    }

    private static final class Stripe<K, V> {
        volatile Bucket<K, V>[] buckets;
        long size;

        Stripe() {
            buckets = newBuckets(INITIAL_BUCKET_COUNT);
        }
    }

    private final Stripe<K, V>[] stripes;

    @SuppressWarnings("unchecked")
    public MysteriousHashMap() {
        stripes = (Stripe<K, V>[]) new Stripe<?, ?>[STRIPE_COUNT];
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe<K, V>();
        }
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Bucket<K, V>[] newBuckets(int length) {
        Bucket<K, V>[] buckets = (Bucket<K, V>[]) new Bucket<?, ?>[length];
        for (int i = 0; i < length; i++) {
            buckets[i] = new Bucket<K, V>();
        }
        return buckets;
    }

    private static int hash(Object key) {
        if (key == null) {
            throw new NullPointerException();
        }
        int h = key.hashCode();
        h ^= h >>> 16;
        h *= 0x7feb352d;
        h ^= h >>> 15;
        h *= 0x846ca68b;
        return h ^ (h >>> 16);
    }

    private Stripe<K, V> stripeFor(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static int bucketIndex(int hash, int length) {
        return (hash >>> STRIPE_BITS) & (length - 1);
    }

    private static boolean matches(Object key, int hash, Node<?, ?> node) {
        return node.hash == hash && (key == node.key || key.equals(node.key));
    }

    public boolean containsKey(K k) {
        return get(k) != null;
    }

    public V get(K k) {
        int h = hash(k);
        Stripe<K, V> stripe = stripeFor(h);
        Bucket<K, V>[] buckets = stripe.buckets;
        Node<K, V> node = buckets[bucketIndex(h, buckets.length)].head;
        while (node != null) {
            if (matches(k, h, node)) {
                return node.value;
            }
            node = node.next;
        }
        return null;
    }

    public V put(K k, V v) {
        int h = hash(k);
        if (v == null) {
            throw new NullPointerException();
        }

        Stripe<K, V> stripe = stripeFor(h);
        synchronized (stripe) {
            Bucket<K, V>[] buckets = stripe.buckets;
            int index = bucketIndex(h, buckets.length);
            Node<K, V> head = buckets[index].head;
            Node<K, V> found = head;

            while (found != null && !matches(k, h, found)) {
                found = found.next;
            }

            if (found != null) {
                Node<K, V> replacement = null;
                for (Node<K, V> node = head; node != null; node = node.next) {
                    V value = node == found ? v : node.value;
                    replacement = new Node<K, V>(
                            node.key, value, node.hash, replacement);
                }
                buckets[index].head = replacement;
                return found.value;
            }

            if (buckets.length < MAX_BUCKET_COUNT
                    && stripe.size + 1 > (long) buckets.length * 3 / 4) {
                Bucket<K, V>[] expanded = newBuckets(buckets.length * 2);
                for (int i = 0; i < buckets.length; i++) {
                    for (Node<K, V> node = buckets[i].head;
                            node != null; node = node.next) {
                        int newIndex = bucketIndex(node.hash, expanded.length);
                        expanded[newIndex].head = new Node<K, V>(
                                node.key, node.value, node.hash,
                                expanded[newIndex].head);
                    }
                }
                int newIndex = bucketIndex(h, expanded.length);
                expanded[newIndex].head = new Node<K, V>(
                        k, v, h, expanded[newIndex].head);
                stripe.buckets = expanded;
            } else {
                buckets[index].head = new Node<K, V>(k, v, h, head);
            }
            stripe.size++;
            return null;
        }
    }

    public V remove(K k) {
        int h = hash(k);
        Stripe<K, V> stripe = stripeFor(h);

        synchronized (stripe) {
            Bucket<K, V>[] buckets = stripe.buckets;
            int index = bucketIndex(h, buckets.length);
            Node<K, V> head = buckets[index].head;
            Node<K, V> found = head;

            while (found != null && !matches(k, h, found)) {
                found = found.next;
            }
            if (found == null) {
                return null;
            }

            Node<K, V> replacement = null;
            for (Node<K, V> node = head; node != null; node = node.next) {
                if (node != found) {
                    replacement = new Node<K, V>(
                            node.key, node.value, node.hash, replacement);
                }
            }
            buckets[index].head = replacement;
            stripe.size--;
            return found.value;
        }
    }

    public int size() {
        long total = sizeWithLocks(0);
        return total >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total;
    }

    private long sizeWithLocks(int index) {
        if (index == stripes.length) {
            long total = 0;
            for (int i = 0; i < stripes.length; i++) {
                total += stripes[i].size;
                if (total >= Integer.MAX_VALUE) {
                    return Integer.MAX_VALUE;
                }
            }
            return total;
        }
        synchronized (stripes[index]) {
            return sizeWithLocks(index + 1);
        }
    }

    public void forEach(BiConsumer<K, V> consumer) {
        if (consumer == null) {
            throw new NullPointerException();
        }
        for (int i = 0; i < stripes.length; i++) {
            Bucket<K, V>[] buckets = stripes[i].buckets;
            for (int j = 0; j < buckets.length; j++) {
                Node<K, V> node = buckets[j].head;
                while (node != null) {
                    consumer.accept(node.key, node.value);
                    node = node.next;
                }
            }
        }
    }
}

interface BiConsumer<K, V> {
    void accept(K key, V value);
}

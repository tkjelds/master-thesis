@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}

    @FunctionalInterface
    public interface BiConsumer<K, V> {
        void accept(K key, V value);
    }

    private static final int STRIPE_BITS = 4;
    private static final int STRIPE_COUNT = 1 << STRIPE_BITS;
    private static final int INITIAL_BUCKETS = 16;
    private static final int MAX_BUCKETS = 1 << 30;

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

    private static final class Bucket<K, V> {
        volatile Node<K, V> head;
    }

    private static final class Stripe<K, V> {
        volatile Bucket<K, V>[] buckets = newBuckets(INITIAL_BUCKETS);
        long size;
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
    private static <K, V> Bucket<K, V>[] newBuckets(int capacity) {
        Bucket<K, V>[] buckets =
                (Bucket<K, V>[]) new Bucket<?, ?>[capacity];
        for (int i = 0; i < capacity; i++) {
            buckets[i] = new Bucket<K, V>();
        }
        return buckets;
    }

    private static int hash(Object key) {
        if (key == null) {
            throw new NullPointerException();
        }
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    private Stripe<K, V> stripe(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static int bucketIndex(int hash, int length) {
        return (hash >>> STRIPE_BITS) & (length - 1);
    }

    private static <K, V> Node<K, V> find(
            Node<K, V> node, int hash, K key) {
        while (node != null) {
            if (node.hash == hash
                    && (node.key == key || key.equals(node.key))) {
                return node;
            }
            node = node.next;
        }
        return null;
    }

    public boolean containsKey(K key) {
        return get(key) != null;
    }

    public V get(K key) {
        int hash = hash(key);
        Bucket<K, V>[] buckets = stripe(hash).buckets;
        Node<K, V> node = find(
                buckets[bucketIndex(hash, buckets.length)].head, hash, key);
        return node == null ? null : node.value;
    }

    public V put(K key, V value) {
        int hash = hash(key);
        if (value == null) {
            throw new NullPointerException();
        }

        Stripe<K, V> stripe = stripe(hash);
        synchronized (stripe) {
            Bucket<K, V>[] buckets = stripe.buckets;
            Bucket<K, V> bucket = buckets[bucketIndex(hash, buckets.length)];
            Node<K, V> head = bucket.head;
            Node<K, V> existing = find(head, hash, key);

            if (existing != null) {
                Node<K, V> replacement = new Node<K, V>(
                        existing.hash, existing.key, value, existing.next);
                bucket.head = copyPrefix(head, existing, replacement);
                return existing.value;
            }

            if (buckets.length < MAX_BUCKETS
                    && stripe.size + 1 > buckets.length - buckets.length / 4) {
                buckets = resize(stripe, buckets);
                bucket = buckets[bucketIndex(hash, buckets.length)];
                head = bucket.head;
            }

            bucket.head = new Node<K, V>(hash, key, value, head);
            stripe.size++;
            return null;
        }
    }

    public V remove(K key) {
        int hash = hash(key);
        Stripe<K, V> stripe = stripe(hash);
        synchronized (stripe) {
            Bucket<K, V>[] buckets = stripe.buckets;
            Bucket<K, V> bucket = buckets[bucketIndex(hash, buckets.length)];
            Node<K, V> head = bucket.head;
            Node<K, V> existing = find(head, hash, key);
            if (existing == null) {
                return null;
            }

            bucket.head = copyPrefix(head, existing, existing.next);
            stripe.size--;
            return existing.value;
        }
    }

    private static <K, V> Node<K, V> copyPrefix(
            Node<K, V> head, Node<K, V> end, Node<K, V> tail) {
        Node<K, V> reversed = null;
        for (Node<K, V> node = head; node != end; node = node.next) {
            reversed = new Node<K, V>(
                    node.hash, node.key, node.value, reversed);
        }
        while (reversed != null) {
            tail = new Node<K, V>(
                    reversed.hash, reversed.key, reversed.value, tail);
            reversed = reversed.next;
        }
        return tail;
    }

    private static <K, V> Bucket<K, V>[] resize(
            Stripe<K, V> stripe, Bucket<K, V>[] oldBuckets) {
        Bucket<K, V>[] newBuckets = newBuckets(oldBuckets.length * 2);
        for (Bucket<K, V> oldBucket : oldBuckets) {
            for (Node<K, V> node = oldBucket.head;
                    node != null; node = node.next) {
                Bucket<K, V> bucket =
                        newBuckets[bucketIndex(node.hash, newBuckets.length)];
                bucket.head = new Node<K, V>(
                        node.hash, node.key, node.value, bucket.head);
            }
        }
        stripe.buckets = newBuckets;
        return newBuckets;
    }

    public int size() {
        long count = sizeWithLocks(0);
        return count >= 2147483647L ? 2147483647 : (int) count;
    }

    private long sizeWithLocks(int index) {
        if (index == stripes.length) {
            return 0;
        }
        Stripe<K, V> stripe = stripes[index];
        synchronized (stripe) {
            return stripe.size + sizeWithLocks(index + 1);
        }
    }

    public void forEach(BiConsumer<K, V> consumer) {
        if (consumer == null) {
            throw new NullPointerException();
        }
        for (Stripe<K, V> stripe : stripes) {
            Bucket<K, V>[] buckets = stripe.buckets;
            for (Bucket<K, V> bucket : buckets) {
                for (Node<K, V> node = bucket.head;
                        node != null; node = node.next) {
                    consumer.accept(node.key, node.value);
                }
            }
        }
    }
}

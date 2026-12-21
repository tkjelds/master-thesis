@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}

    @FunctionalInterface
    public interface BiConsumer<K, V> {
        void accept(K key, V value);
    }

    private static final int STRIPE_COUNT = 16;
    private static final int INITIAL_BUCKETS = 4;
    private static final int MAX_BUCKETS = 1 << 28;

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
        volatile Bucket<K, V>[] buckets;
        long size;

        Stripe() {
            buckets = newBuckets(INITIAL_BUCKETS);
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
        int hash = key.hashCode();
        return hash ^ (hash >>> 16);
    }

    private Stripe<K, V> stripe(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static int bucketIndex(int hash, int length) {
        return (hash >>> 4) & (length - 1);
    }

    private Node<K, V> find(K key, int hash) {
        Bucket<K, V>[] buckets = stripe(hash).buckets;
        Node<K, V> node = buckets[bucketIndex(hash, buckets.length)].head;
        while (node != null) {
            if (node.hash == hash && key.equals(node.key)) {
                return node;
            }
            node = node.next;
        }
        return null;
    }

    public boolean containsKey(K key) {
        int hash = hash(key);
        return find(key, hash) != null;
    }

    public V get(K key) {
        int hash = hash(key);
        Node<K, V> node = find(key, hash);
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
            Node<K, V> match = head;

            while (match != null) {
                if (match.hash == hash && key.equals(match.key)) {
                    break;
                }
                match = match.next;
            }

            if (match != null) {
                Node<K, V> replacement =
                    new Node<K, V>(match.hash, match.key, value, null);
                for (Node<K, V> node = head; node != null; node = node.next) {
                    if (node != match) {
                        replacement = new Node<K, V>(
                            node.hash, node.key, node.value, replacement);
                    }
                }
                bucket.head = replacement;
                return match.value;
            }

            bucket.head = new Node<K, V>(hash, key, value, head);
            stripe.size++;
            if (buckets.length < MAX_BUCKETS
                    && stripe.size > buckets.length - (buckets.length >>> 2)) {
                resize(stripe, buckets);
            }
            return null;
        }
    }

    private void resize(Stripe<K, V> stripe, Bucket<K, V>[] oldBuckets) {
        Bucket<K, V>[] newBuckets = newBuckets(oldBuckets.length * 2);
        for (Bucket<K, V> oldBucket : oldBuckets) {
            for (Node<K, V> node = oldBucket.head; node != null; node = node.next) {
                Bucket<K, V> bucket =
                    newBuckets[bucketIndex(node.hash, newBuckets.length)];
                bucket.head = new Node<K, V>(
                    node.hash, node.key, node.value, bucket.head);
            }
        }
        stripe.buckets = newBuckets;
    }

    public V remove(K key) {
        int hash = hash(key);
        Stripe<K, V> stripe = stripe(hash);
        synchronized (stripe) {
            Bucket<K, V>[] buckets = stripe.buckets;
            Bucket<K, V> bucket = buckets[bucketIndex(hash, buckets.length)];
            Node<K, V> head = bucket.head;
            Node<K, V> match = head;

            while (match != null) {
                if (match.hash == hash && key.equals(match.key)) {
                    break;
                }
                match = match.next;
            }
            if (match == null) {
                return null;
            }

            Node<K, V> replacement = null;
            for (Node<K, V> node = head; node != null; node = node.next) {
                if (node != match) {
                    replacement = new Node<K, V>(
                        node.hash, node.key, node.value, replacement);
                }
            }
            bucket.head = replacement;
            stripe.size--;
            return match.value;
        }
    }

    public int size() {
        return sizeWithLocks(0);
    }

    private int sizeWithLocks(int index) {
        if (index == stripes.length) {
            long total = 0;
            for (Stripe<K, V> stripe : stripes) {
                total += stripe.size;
                if (total >= Integer.MAX_VALUE) {
                    return Integer.MAX_VALUE;
                }
            }
            return (int) total;
        }
        synchronized (stripes[index]) {
            return sizeWithLocks(index + 1);
        }
    }

    public void forEach(BiConsumer<K, V> consumer) {
        if (consumer == null) {
            throw new NullPointerException();
        }
        for (Stripe<K, V> stripe : stripes) {
            Bucket<K, V>[] buckets = stripe.buckets;
            for (Bucket<K, V> bucket : buckets) {
                for (Node<K, V> node = bucket.head; node != null; node = node.next) {
                    consumer.accept(node.key, node.value);
                }
            }
        }
    }
}

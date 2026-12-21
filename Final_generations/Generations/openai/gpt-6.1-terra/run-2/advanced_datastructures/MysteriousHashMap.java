@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}

    @FunctionalInterface
    public interface BiConsumer<T, U> {
        void accept(T first, U second);
    }

    private static final int STRIPE_BITS = 4;
    private static final int STRIPE_COUNT = 1 << STRIPE_BITS;
    private static final int INITIAL_BUCKETS = 4;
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
        Bucket<K, V>[] buckets =
                (Bucket<K, V>[]) new Bucket<?, ?>[length];
        for (int i = 0; i < length; i++) {
            buckets[i] = new Bucket<K, V>();
        }
        return buckets;
    }

    private static int hash(Object key) {
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    private static int bucketIndex(int hash, int length) {
        return (hash >>> STRIPE_BITS) & (length - 1);
    }

    private Stripe<K, V> stripeFor(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private Node<K, V> find(K key) {
        if (key == null) {
            throw new NullPointerException();
        }
        int h = hash(key);
        Bucket<K, V>[] buckets = stripeFor(h).buckets;
        Node<K, V> node = buckets[bucketIndex(h, buckets.length)].head;
        while (node != null) {
            if (node.hash == h && (node.key == key || key.equals(node.key))) {
                return node;
            }
            node = node.next;
        }
        return null;
    }

    public boolean containsKey(K key) {
        return find(key) != null;
    }

    public V get(K key) {
        Node<K, V> node = find(key);
        return node == null ? null : node.value;
    }

    public V put(K key, V value) {
        if (key == null || value == null) {
            throw new NullPointerException();
        }
        int h = hash(key);
        Stripe<K, V> stripe = stripeFor(h);
        synchronized (stripe) {
            Bucket<K, V>[] buckets = stripe.buckets;
            Bucket<K, V> bucket = buckets[bucketIndex(h, buckets.length)];
            Node<K, V> oldHead = bucket.head;
            Node<K, V> found = oldHead;

            while (found != null) {
                if (found.hash == h
                        && (found.key == key || key.equals(found.key))) {
                    break;
                }
                found = found.next;
            }

            if (found != null) {
                Node<K, V> rebuilt = null;
                for (Node<K, V> node = oldHead; node != null; node = node.next) {
                    if (node != found) {
                        rebuilt = new Node<K, V>(
                                node.hash, node.key, node.value, rebuilt);
                    }
                }
                bucket.head = new Node<K, V>(
                        found.hash, found.key, value, rebuilt);
                return found.value;
            }

            bucket.head = new Node<K, V>(h, key, value, oldHead);
            stripe.size++;
            if (buckets.length < MAX_BUCKETS
                    && stripe.size > buckets.length - (buckets.length >>> 2)) {
                resize(stripe, buckets);
            }
            return null;
        }
    }

    private void resize(Stripe<K, V> stripe, Bucket<K, V>[] oldBuckets) {
        Bucket<K, V>[] newTable = newBuckets(oldBuckets.length << 1);
        for (Bucket<K, V> bucket : oldBuckets) {
            for (Node<K, V> node = bucket.head; node != null; node = node.next) {
                int index = bucketIndex(node.hash, newTable.length);
                Bucket<K, V> target = newTable[index];
                target.head = new Node<K, V>(
                        node.hash, node.key, node.value, target.head);
            }
        }
        stripe.buckets = newTable;
    }

    public V remove(K key) {
        if (key == null) {
            throw new NullPointerException();
        }
        int h = hash(key);
        Stripe<K, V> stripe = stripeFor(h);
        synchronized (stripe) {
            Bucket<K, V>[] buckets = stripe.buckets;
            Bucket<K, V> bucket = buckets[bucketIndex(h, buckets.length)];
            Node<K, V> oldHead = bucket.head;
            Node<K, V> found = oldHead;

            while (found != null) {
                if (found.hash == h
                        && (found.key == key || key.equals(found.key))) {
                    break;
                }
                found = found.next;
            }

            if (found == null) {
                return null;
            }

            Node<K, V> rebuilt = found.next;
            for (Node<K, V> node = oldHead; node != found; node = node.next) {
                rebuilt = new Node<K, V>(
                        node.hash, node.key, node.value, rebuilt);
            }
            bucket.head = rebuilt;
            stripe.size--;
            return found.value;
        }
    }

    public int size() {
        return sizeWithLocks(0);
    }

    private int sizeWithLocks(int index) {
        if (index == stripes.length) {
            long total = 0;
            for (Stripe<K, V> stripe : stripes) {
                if (stripe.size >= Integer.MAX_VALUE - total) {
                    return Integer.MAX_VALUE;
                }
                total += stripe.size;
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
                for (Node<K, V> node = bucket.head;
                        node != null; node = node.next) {
                    consumer.accept(node.key, node.value);
                }
            }
        }
    }
}

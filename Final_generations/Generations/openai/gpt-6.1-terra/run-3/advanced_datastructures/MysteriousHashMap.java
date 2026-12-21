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
    private static final int MAX_BUCKETS = 1 << (32 - STRIPE_BITS);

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

    private static final class Table<K, V> {
        final Bucket<K, V>[] buckets;

        @SuppressWarnings("unchecked")
        Table(int capacity) {
            buckets = (Bucket<K, V>[]) new Bucket<?, ?>[capacity];
            for (int i = 0; i < capacity; i++) {
                buckets[i] = new Bucket<K, V>();
            }
        }
    }

    private static final class Stripe<K, V> {
        volatile Table<K, V> table = new Table<K, V>(INITIAL_BUCKETS);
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

    private static int spread(int hash) {
        return hash ^ (hash >>> 16);
    }

    private static int bucketIndex(int hash, int capacity) {
        return (hash >>> STRIPE_BITS) & (capacity - 1);
    }

    private Stripe<K, V> stripeFor(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static <K, V> Node<K, V> find(
            Node<K, V> head, int hash, K key) {
        for (Node<K, V> node = head; node != null; node = node.next) {
            if (node.hash == hash
                    && (node.key == key || key.equals(node.key))) {
                return node;
            }
        }
        return null;
    }

    public boolean containsKey(K k) {
        return get(k) != null;
    }

    public V get(K k) {
        if (k == null) {
            throw new NullPointerException();
        }
        int hash = spread(k.hashCode());
        Stripe<K, V> stripe = stripeFor(hash);
        Table<K, V> table = stripe.table;
        Bucket<K, V> bucket =
                table.buckets[bucketIndex(hash, table.buckets.length)];
        Node<K, V> node = find(bucket.head, hash, k);
        return node == null ? null : node.value;
    }

    public V put(K k, V v) {
        if (k == null || v == null) {
            throw new NullPointerException();
        }
        int hash = spread(k.hashCode());
        Stripe<K, V> stripe = stripeFor(hash);

        synchronized (stripe) {
            Table<K, V> table = stripe.table;
            int index = bucketIndex(hash, table.buckets.length);
            Bucket<K, V> bucket = table.buckets[index];
            Node<K, V> head = bucket.head;
            Node<K, V> existing = find(head, hash, k);

            if (existing != null) {
                Node<K, V> replacement = null;
                for (Node<K, V> node = head; node != null; node = node.next) {
                    replacement = new Node<K, V>(
                            node.hash, node.key,
                            node == existing ? v : node.value,
                            replacement);
                }
                bucket.head = replacement;
                return existing.value;
            }

            int capacity = table.buckets.length;
            if (capacity < MAX_BUCKETS
                    && stripe.size + 1 > capacity - capacity / 4) {
                Table<K, V> expanded = new Table<K, V>(capacity * 2);
                for (Bucket<K, V> oldBucket : table.buckets) {
                    for (Node<K, V> node = oldBucket.head;
                            node != null; node = node.next) {
                        int newIndex =
                                bucketIndex(node.hash, expanded.buckets.length);
                        Bucket<K, V> newBucket = expanded.buckets[newIndex];
                        newBucket.head = new Node<K, V>(
                                node.hash, node.key, node.value, newBucket.head);
                    }
                }
                int newIndex = bucketIndex(hash, expanded.buckets.length);
                Bucket<K, V> newBucket = expanded.buckets[newIndex];
                newBucket.head =
                        new Node<K, V>(hash, k, v, newBucket.head);
                stripe.table = expanded;
            } else {
                bucket.head = new Node<K, V>(hash, k, v, head);
            }
            stripe.size++;
            return null;
        }
    }

    public V remove(K k) {
        if (k == null) {
            throw new NullPointerException();
        }
        int hash = spread(k.hashCode());
        Stripe<K, V> stripe = stripeFor(hash);

        synchronized (stripe) {
            Table<K, V> table = stripe.table;
            Bucket<K, V> bucket =
                    table.buckets[bucketIndex(hash, table.buckets.length)];
            Node<K, V> head = bucket.head;
            Node<K, V> existing = find(head, hash, k);
            if (existing == null) {
                return null;
            }

            Node<K, V> replacement = null;
            for (Node<K, V> node = head; node != null; node = node.next) {
                if (node != existing) {
                    replacement = new Node<K, V>(
                            node.hash, node.key, node.value, replacement);
                }
            }
            bucket.head = replacement;
            stripe.size--;
            return existing.value;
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
            Table<K, V> table = stripe.table;
            for (Bucket<K, V> bucket : table.buckets) {
                for (Node<K, V> node = bucket.head;
                        node != null; node = node.next) {
                    consumer.accept(node.key, node.value);
                }
            }
        }
    }
}

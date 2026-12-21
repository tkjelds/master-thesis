@MysteriousHashMap.ThreadSafe
public final class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 16;
    private static final int STRIPE_BITS = 4;
    private static final int INITIAL_CAPACITY = 8;

    @FunctionalInterface
    public interface BiConsumer<K, V> {
        void accept(K key, V value);
    }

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

    private static final class Stripe<K, V> {
        volatile Object[] buckets = new Object[INITIAL_CAPACITY];
        volatile int size;
    }

    private final Stripe<K, V>[] stripes;

    @SuppressWarnings("unchecked")
    public MysteriousHashMap() {
        stripes = (Stripe<K, V>[]) new Stripe<?, ?>[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe<>();
        }
    }

    public boolean containsKey(K key) {
        int hash = hashKey(key);
        Stripe<K, V> stripe = stripes[hash & (STRIPE_COUNT - 1)];
        Object[] buckets = stripe.buckets;
        Node<K, V> node = bucket(buckets, bucketIndex(hash, buckets.length));
        while (node != null) {
            if (node.hash == hash && key.equals(node.key)) {
                return true;
            }
            node = node.next;
        }
        return false;
    }

    public V get(K key) {
        int hash = hashKey(key);
        Stripe<K, V> stripe = stripes[hash & (STRIPE_COUNT - 1)];
        Object[] buckets = stripe.buckets;
        Node<K, V> node = bucket(buckets, bucketIndex(hash, buckets.length));
        while (node != null) {
            if (node.hash == hash && key.equals(node.key)) {
                return node.value;
            }
            node = node.next;
        }
        return null;
    }

    public V put(K key, V value) {
        int hash = hashKey(key);
        if (value == null) {
            throw new NullPointerException();
        }

        Stripe<K, V> stripe = stripes[hash & (STRIPE_COUNT - 1)];
        synchronized (stripe) {
            Object[] oldBuckets = stripe.buckets;
            int index = bucketIndex(hash, oldBuckets.length);
            Node<K, V> head = bucket(oldBuckets, index);
            Node<K, V> node = head;

            while (node != null) {
                if (node.hash == hash && key.equals(node.key)) {
                    Object[] newBuckets = copyBuckets(oldBuckets);
                    newBuckets[index] = replaceEntry(head, node, key, value);
                    stripe.buckets = newBuckets;
                    return node.value;
                }
                node = node.next;
            }

            Object[] newBuckets = copyBuckets(oldBuckets);
            newBuckets[index] = new Node<>(hash, key, value, head);
            int newSize = stripe.size + 1;

            if (newSize > oldBuckets.length - (oldBuckets.length >>> 2)
                    && oldBuckets.length < (1 << 30)) {
                newBuckets = resize(newBuckets, oldBuckets.length << 1);
            }

            stripe.buckets = newBuckets;
            stripe.size = newSize;
            return null;
        }
    }

    public V remove(K key) {
        int hash = hashKey(key);
        Stripe<K, V> stripe = stripes[hash & (STRIPE_COUNT - 1)];
        synchronized (stripe) {
            Object[] oldBuckets = stripe.buckets;
            int index = bucketIndex(hash, oldBuckets.length);
            Node<K, V> head = bucket(oldBuckets, index);
            Node<K, V> node = head;

            while (node != null) {
                if (node.hash == hash && key.equals(node.key)) {
                    Object[] newBuckets = copyBuckets(oldBuckets);
                    newBuckets[index] = removeEntry(head, node);
                    stripe.buckets = newBuckets;
                    stripe.size = stripe.size - 1;
                    return node.value;
                }
                node = node.next;
            }
            return null;
        }
    }

    public int size() {
        long count = countWithLocks(0);
        return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
    }

    public void forEach(BiConsumer<K, V> consumer) {
        if (consumer == null) {
            throw new NullPointerException();
        }

        for (Stripe<K, V> stripe : stripes) {
            Object[] buckets = stripe.buckets;
            for (int i = 0; i < buckets.length; i++) {
                Node<K, V> node = bucket(buckets, i);
                while (node != null) {
                    consumer.accept(node.key, node.value);
                    node = node.next;
                }
            }
        }
    }

    private long countWithLocks(int index) {
        if (index == stripes.length) {
            long count = 0;
            for (Stripe<K, V> stripe : stripes) {
                count += stripe.size;
            }
            return count;
        }

        synchronized (stripes[index]) {
            return countWithLocks(index + 1);
        }
    }

    private static int hashKey(Object key) {
        if (key == null) {
            throw new NullPointerException();
        }
        int hash = key.hashCode();
        return hash ^ (hash >>> 16);
    }

    private static int bucketIndex(int hash, int capacity) {
        return (hash >>> STRIPE_BITS) & (capacity - 1);
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Node<K, V> bucket(Object[] buckets, int index) {
        return (Node<K, V>) buckets[index];
    }

    private static Object[] copyBuckets(Object[] buckets) {
        Object[] copy = new Object[buckets.length];
        for (int i = 0; i < buckets.length; i++) {
            copy[i] = buckets[i];
        }
        return copy;
    }

    private static <K, V> Node<K, V> replaceEntry(
            Node<K, V> head, Node<K, V> target, K key, V value) {
        Node<K, V> reversedPrefix = null;
        Node<K, V> node = head;

        while (node != target) {
            reversedPrefix = new Node<>(node.hash, node.key, node.value, reversedPrefix);
            node = node.next;
        }

        Node<K, V> result = new Node<>(target.hash, key, value, target.next);
        while (reversedPrefix != null) {
            result = new Node<>(reversedPrefix.hash, reversedPrefix.key,
                    reversedPrefix.value, result);
            reversedPrefix = reversedPrefix.next;
        }
        return result;
    }

    private static <K, V> Node<K, V> removeEntry(
            Node<K, V> head, Node<K, V> target) {
        Node<K, V> reversedPrefix = null;
        Node<K, V> node = head;

        while (node != target) {
            reversedPrefix = new Node<>(node.hash, node.key, node.value, reversedPrefix);
            node = node.next;
        }

        Node<K, V> result = target.next;
        while (reversedPrefix != null) {
            result = new Node<>(reversedPrefix.hash, reversedPrefix.key,
                    reversedPrefix.value, result);
            reversedPrefix = reversedPrefix.next;
        }
        return result;
    }

    private static Object[] resize(Object[] buckets, int newCapacity) {
        Object[] resized = new Object[newCapacity];
        for (int i = 0; i < buckets.length; i++) {
            Node<?, ?> node = bucket(buckets, i);
            while (node != null) {
                int index = bucketIndex(node.hash, newCapacity);
                resized[index] = new Node<>(node.hash, node.key, node.value,
                        bucket(resized, index));
                node = node.next;
            }
        }
        return resized;
    }
}

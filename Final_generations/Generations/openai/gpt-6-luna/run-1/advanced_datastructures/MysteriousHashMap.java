@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}

    private static final int DEFAULT_STRIPE_COUNT = 16;
    private static final int DEFAULT_BUCKET_COUNT = 4;

    private final Stripe<K, V>[] stripes;

    public MysteriousHashMap() {
        this(DEFAULT_STRIPE_COUNT, DEFAULT_BUCKET_COUNT);
    }

    public MysteriousHashMap(int stripeCount, int bucketsPerStripe) {
        if (stripeCount <= 0 || bucketsPerStripe <= 0) {
            throw new IllegalArgumentException("Stripe and bucket counts must be positive");
        }

        @SuppressWarnings("unchecked")
        Stripe<K, V>[] created = (Stripe<K, V>[]) new Stripe[stripeCount];
        for (int i = 0; i < stripeCount; i++) {
            created[i] = new Stripe<K, V>(bucketsPerStripe);
        }
        this.stripes = created;
    }

    public boolean containsKey(K k) {
        requireNonNull(k);
        int hash = spread(k.hashCode());
        Stripe<K, V> stripe = stripes[stripeIndex(hash)];
        Slot<K, V>[] buckets = stripe.buckets;
        Node<K, V> node = buckets[bucketIndex(hash, buckets.length)].head;

        while (node != null) {
            if (node.hash == hash && keysEqual(k, node.key)) {
                return true;
            }
            node = node.next;
        }
        return false;
    }

    public V get(K k) {
        requireNonNull(k);
        int hash = spread(k.hashCode());
        Stripe<K, V> stripe = stripes[stripeIndex(hash)];
        Slot<K, V>[] buckets = stripe.buckets;
        Node<K, V> node = buckets[bucketIndex(hash, buckets.length)].head;

        while (node != null) {
            if (node.hash == hash && keysEqual(k, node.key)) {
                return node.value;
            }
            node = node.next;
        }
        return null;
    }

    public V put(K k, V v) {
        requireNonNull(k);
        requireNonNull(v);

        int hash = spread(k.hashCode());
        Stripe<K, V> stripe = stripes[stripeIndex(hash)];

        synchronized (stripe.lock) {
            Slot<K, V>[] buckets = stripe.buckets;
            int index = bucketIndex(hash, buckets.length);
            Node<K, V> head = buckets[index].head;

            for (Node<K, V> node = head; node != null; node = node.next) {
                if (node.hash == hash && keysEqual(k, node.key)) {
                    buckets[index].head = replaceValue(head, node, v);
                    return node.value;
                }
            }

            buckets[index].head = new Node<K, V>(hash, k, v, head);
            stripe.size++;
            if (stripe.size > stripe.threshold && buckets.length < (1 << 30)) {
                resize(stripe);
            }
            return null;
        }
    }

    public V remove(K k) {
        requireNonNull(k);

        int hash = spread(k.hashCode());
        Stripe<K, V> stripe = stripes[stripeIndex(hash)];

        synchronized (stripe.lock) {
            Slot<K, V>[] buckets = stripe.buckets;
            int index = bucketIndex(hash, buckets.length);
            Node<K, V> head = buckets[index].head;

            for (Node<K, V> node = head; node != null; node = node.next) {
                if (node.hash == hash && keysEqual(k, node.key)) {
                    buckets[index].head = removeNode(head, node);
                    stripe.size--;
                    return node.value;
                }
            }
            return null;
        }
    }

    public int size() {
        return sizeWithAllLocks(0);
    }

    public void forEach(BiConsumer<K, V> consumer) {
        requireNonNull(consumer);

        for (Stripe<K, V> stripe : stripes) {
            Slot<K, V>[] buckets = stripe.buckets;
            for (Slot<K, V> bucket : buckets) {
                Node<K, V> node = bucket.head;
                while (node != null) {
                    consumer.accept(node.key, node.value);
                    node = node.next;
                }
            }
        }
    }

    private int sizeWithAllLocks(int stripeIndex) {
        if (stripeIndex == stripes.length) {
            long total = 0;
            for (Stripe<K, V> stripe : stripes) {
                total += stripe.size;
            }
            return total > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total;
        }

        synchronized (stripes[stripeIndex].lock) {
            return sizeWithAllLocks(stripeIndex + 1);
        }
    }

    private void resize(Stripe<K, V> stripe) {
        Slot<K, V>[] oldBuckets = stripe.buckets;
        int newCapacity = oldBuckets.length << 1;
        if (newCapacity <= 0) {
            return;
        }

        Slot<K, V>[] newBuckets = newSlots(newCapacity);
        for (Slot<K, V> oldBucket : oldBuckets) {
            for (Node<K, V> node = oldBucket.head; node != null; node = node.next) {
                int index = bucketIndex(node.hash, newCapacity);
                newBuckets[index].head = new Node<K, V>(
                    node.hash, node.key, node.value, newBuckets[index].head);
            }
        }

        stripe.buckets = newBuckets;
        stripe.threshold = thresholdFor(newCapacity);
    }

    private Node<K, V> replaceValue(Node<K, V> head, Node<K, V> target, V value) {
        int prefixLength = 0;
        for (Node<K, V> node = head; node != target; node = node.next) {
            prefixLength++;
        }

        @SuppressWarnings("unchecked")
        Node<K, V>[] prefix = (Node<K, V>[]) new Node[prefixLength];
        Node<K, V> node = head;
        for (int i = 0; i < prefixLength; i++) {
            prefix[i] = node;
            node = node.next;
        }

        Node<K, V> result = new Node<K, V>(
            target.hash, target.key, value, target.next);
        for (int i = prefixLength - 1; i >= 0; i--) {
            result = new Node<K, V>(
                prefix[i].hash, prefix[i].key, prefix[i].value, result);
        }
        return result;
    }

    private Node<K, V> removeNode(Node<K, V> head, Node<K, V> target) {
        int prefixLength = 0;
        for (Node<K, V> node = head; node != target; node = node.next) {
            prefixLength++;
        }

        @SuppressWarnings("unchecked")
        Node<K, V>[] prefix = (Node<K, V>[]) new Node[prefixLength];
        Node<K, V> node = head;
        for (int i = 0; i < prefixLength; i++) {
            prefix[i] = node;
            node = node.next;
        }

        Node<K, V> result = target.next;
        for (int i = prefixLength - 1; i >= 0; i--) {
            result = new Node<K, V>(
                prefix[i].hash, prefix[i].key, prefix[i].value, result);
        }
        return result;
    }

    private int stripeIndex(int hash) {
        return hash % stripes.length;
    }

    private static int bucketIndex(int hash, int capacity) {
        return hash % capacity;
    }

    private static int spread(int hash) {
        return (hash ^ (hash >>> 16)) & 0x7fffffff;
    }

    private static int thresholdFor(int capacity) {
        long threshold = ((long) capacity * 3L) / 4L;
        return threshold < 1L ? 1 : (int) threshold;
    }

    private static boolean keysEqual(Object first, Object second) {
        return first == second || first.equals(second);
    }

    private static void requireNonNull(Object value) {
        if (value == null) {
            throw new NullPointerException();
        }
    }

    private static <K, V> Slot<K, V>[] newSlots(int capacity) {
        @SuppressWarnings("unchecked")
        Slot<K, V>[] slots = (Slot<K, V>[]) new Slot[capacity];
        for (int i = 0; i < capacity; i++) {
            slots[i] = new Slot<K, V>();
        }
        return slots;
    }

    private static final class Stripe<K, V> {
        final Object lock = new Object();
        volatile Slot<K, V>[] buckets;
        int size;
        int threshold;

        Stripe(int capacity) {
            this.buckets = newSlots(capacity);
            this.threshold = thresholdFor(capacity);
        }
    }

    private static final class Slot<K, V> {
        volatile Node<K, V> head;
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
}

interface BiConsumer<K, V> {
    void accept(K key, V value);
}

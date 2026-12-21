interface BiConsumer<K, V> {
    void accept(K key, V value);
}

@MysteriousHashMap.ThreadSafe
public class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 16;
    private static final int STRIPE_MASK = STRIPE_COUNT - 1;
    private static final int STRIPE_BITS = 4;
    private static final int INITIAL_BUCKET_COUNT = 16;
    private static final int MAX_BUCKET_COUNT = 1 << 30;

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

    private static final class Stripe {
        // Published arrays are never modified after publication.
        volatile Node[] buckets;
        int size;

        Stripe(int initialBucketCount) {
            buckets = new Node[initialBucketCount];
        }
    }

    private final Stripe[] stripes;

    public MysteriousHashMap() {
        stripes = new Stripe[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe(INITIAL_BUCKET_COUNT);
        }
    }

    public boolean containsKey(K key) {
        int hash = hashOf(key);
        Stripe stripe = stripes[hash & STRIPE_MASK];
        Node[] buckets = stripe.buckets;
        int index = bucketIndex(hash, buckets.length);

        for (Node<K, V> node = nodeAt(buckets, index);
             node != null;
             node = node.next) {
            if (node.hash == hash && key.equals(node.key)) {
                return true;
            }
        }
        return false;
    }

    public V get(K key) {
        int hash = hashOf(key);
        Stripe stripe = stripes[hash & STRIPE_MASK];
        Node[] buckets = stripe.buckets;
        int index = bucketIndex(hash, buckets.length);

        for (Node<K, V> node = nodeAt(buckets, index);
             node != null;
             node = node.next) {
            if (node.hash == hash && key.equals(node.key)) {
                return node.value;
            }
        }
        return null;
    }

    public V put(K key, V value) {
        int hash = hashOf(key);
        if (value == null) {
            throw new NullPointerException();
        }

        Stripe stripe = stripes[hash & STRIPE_MASK];
        synchronized (stripe) {
            Node[] oldBuckets = stripe.buckets;
            int index = bucketIndex(hash, oldBuckets.length);
            Node<K, V> head = nodeAt(oldBuckets, index);

            for (Node<K, V> node = head; node != null; node = node.next) {
                if (node.hash == hash && key.equals(node.key)) {
                    Node<K, V> replacement = null;
                    for (Node<K, V> current = head;
                         current != null;
                         current = current.next) {
                        V currentValue = current == node ? value : current.value;
                        replacement = new Node<K, V>(
                                current.key, currentValue, current.hash, replacement);
                    }

                    Node[] newBuckets = copyBuckets(oldBuckets);
                    newBuckets[index] = replacement;
                    stripe.buckets = newBuckets;
                    return node.value;
                }
            }

            if (stripe.size + 1 > oldBuckets.length - (oldBuckets.length >>> 2)
                    && oldBuckets.length < MAX_BUCKET_COUNT) {
                int newLength = oldBuckets.length << 1;
                Node[] newBuckets = new Node[newLength];

                for (int i = 0; i < oldBuckets.length; i++) {
                    for (Node<K, V> node = nodeAt(oldBuckets, i);
                         node != null;
                         node = node.next) {
                        int newIndex = bucketIndex(node.hash, newLength);
                        newBuckets[newIndex] = new Node<K, V>(
                                node.key, node.value, node.hash,
                                nodeAt(newBuckets, newIndex));
                    }
                }

                int newIndex = bucketIndex(hash, newLength);
                newBuckets[newIndex] = new Node<K, V>(
                        key, value, hash, nodeAt(newBuckets, newIndex));
                stripe.buckets = newBuckets;
            } else {
                Node[] newBuckets = copyBuckets(oldBuckets);
                newBuckets[index] = new Node<K, V>(key, value, hash, head);
                stripe.buckets = newBuckets;
            }

            stripe.size++;
            return null;
        }
    }

    public V remove(K key) {
        int hash = hashOf(key);
        Stripe stripe = stripes[hash & STRIPE_MASK];

        synchronized (stripe) {
            Node[] oldBuckets = stripe.buckets;
            int index = bucketIndex(hash, oldBuckets.length);
            Node<K, V> head = nodeAt(oldBuckets, index);
            Node<K, V> found = null;

            for (Node<K, V> node = head; node != null; node = node.next) {
                if (node.hash == hash && key.equals(node.key)) {
                    found = node;
                    break;
                }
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

            Node[] newBuckets = copyBuckets(oldBuckets);
            newBuckets[index] = replacement;
            stripe.buckets = newBuckets;
            stripe.size--;
            return found.value;
        }
    }

    public int size() {
        return sizeWithLocks(0);
    }

    private int sizeWithLocks(int stripeIndex) {
        if (stripeIndex == STRIPE_COUNT) {
            int total = 0;
            for (int i = 0; i < STRIPE_COUNT; i++) {
                total += stripes[i].size;
            }
            return total;
        }

        synchronized (stripes[stripeIndex]) {
            return sizeWithLocks(stripeIndex + 1);
        }
    }

    public void forEach(BiConsumer<K, V> consumer) {
        if (consumer == null) {
            throw new NullPointerException();
        }

        for (int i = 0; i < STRIPE_COUNT; i++) {
            Node[] buckets = stripes[i].buckets;
            for (int j = 0; j < buckets.length; j++) {
                for (Node<K, V> node = nodeAt(buckets, j);
                     node != null;
                     node = node.next) {
                    consumer.accept(node.key, node.value);
                }
            }
        }
    }

    private int hashOf(K key) {
        if (key == null) {
            throw new NullPointerException();
        }
        int hash = key.hashCode();
        return hash ^ (hash >>> 16);
    }

    private int bucketIndex(int hash, int bucketCount) {
        return (hash >>> STRIPE_BITS) & (bucketCount - 1);
    }

    @SuppressWarnings("unchecked")
    private Node<K, V> nodeAt(Node[] buckets, int index) {
        return (Node<K, V>) buckets[index];
    }

    private Node[] copyBuckets(Node[] buckets) {
        Node[] copy = new Node[buckets.length];
        for (int i = 0; i < buckets.length; i++) {
            copy[i] = buckets[i];
        }
        return copy;
    }
}

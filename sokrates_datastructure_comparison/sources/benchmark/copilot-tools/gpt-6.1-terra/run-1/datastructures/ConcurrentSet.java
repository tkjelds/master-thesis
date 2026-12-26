/**
 * A striped, unbounded concurrent set. Null elements are supported.
 * Keys must retain stable hashCode and equals behavior while in the set.
 * Key methods must not call back into this set.
 *
 * Operations may block while acquiring intrinsic monitors; no fairness
 * guarantee is made. Ordinary operations lock only one stripe.
 */
@ConcurrentSet.ThreadSafe
public final class ConcurrentSet<E> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;
    private static final int INITIAL_CAPACITY = 16;
    private static final int MAX_CAPACITY = 1 << 30;

    private static final class Node {
        final Object value;
        final int hash;
        Node next;

        Node(Object value, int hash, Node next) {
            this.value = value;
            this.hash = hash;
            this.next = next;
        }
    }

    private static final class Stripe {
        Node[] buckets = new Node[INITIAL_CAPACITY];
        long count;
    }

    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    public ConcurrentSet() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    private static int hash(Object value) {
        int h = value == null ? 0 : value.hashCode();
        return h ^ (h >>> 16);
    }

    private static int bucketIndex(int hash, int capacity) {
        return (hash >>> 5) & (capacity - 1);
    }

    private static boolean matches(Object value, int hash, Node node) {
        return node.hash == hash
                && (value == node.value || (value != null && value.equals(node.value)));
    }

    public boolean add(E value) {
        int hash = hash(value);
        Stripe stripe = stripes[hash & (STRIPE_COUNT - 1)];

        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            for (Node node = stripe.buckets[index]; node != null; node = node.next) {
                if (matches(value, hash, node)) {
                    return false;
                }
            }

            if (stripe.buckets.length < MAX_CAPACITY
                    && stripe.count >= stripe.buckets.length - (stripe.buckets.length >>> 2)) {
                resize(stripe);
                index = bucketIndex(hash, stripe.buckets.length);
            }

            stripe.buckets[index] = new Node(value, hash, stripe.buckets[index]);
            stripe.count++;
            return true;
        }
    }

    public boolean contains(Object value) {
        int hash = hash(value);
        Stripe stripe = stripes[hash & (STRIPE_COUNT - 1)];

        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            for (Node node = stripe.buckets[index]; node != null; node = node.next) {
                if (matches(value, hash, node)) {
                    return true;
                }
            }
            return false;
        }
    }

    public boolean remove(Object value) {
        int hash = hash(value);
        Stripe stripe = stripes[hash & (STRIPE_COUNT - 1)];

        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            Node previous = null;
            Node node = stripe.buckets[index];

            while (node != null) {
                if (matches(value, hash, node)) {
                    if (previous == null) {
                        stripe.buckets[index] = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    stripe.count--;
                    return true;
                }
                previous = node;
                node = node.next;
            }
            return false;
        }
    }

    private static void resize(Stripe stripe) {
        Node[] oldBuckets = stripe.buckets;
        Node[] newBuckets = new Node[oldBuckets.length * 2];

        for (int i = 0; i < oldBuckets.length; i++) {
            Node node = oldBuckets[i];
            while (node != null) {
                Node next = node.next;
                int index = bucketIndex(node.hash, newBuckets.length);
                node.next = newBuckets[index];
                newBuckets[index] = node;
                node = next;
            }
        }
        stripe.buckets = newBuckets;
    }

    /**
     * Returns the number of elements, capped at Integer.MAX_VALUE.
     */
    public int size() {
        long count = lockAll(0, false);
        return count >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        lockAll(0, true);
    }

    private long lockAll(int index, boolean clear) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return lockAll(index + 1, clear);
            }
        }

        long count = 0;
        for (int i = 0; i < stripes.length; i++) {
            Stripe stripe = stripes[i];
            if (clear) {
                for (int j = 0; j < stripe.buckets.length; j++) {
                    stripe.buckets[j] = null;
                }
                stripe.count = 0;
            } else {
                count += stripe.count;
            }
        }
        return count;
    }
}

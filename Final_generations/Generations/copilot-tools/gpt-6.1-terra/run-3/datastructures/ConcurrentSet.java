@ConcurrentSet.ThreadSafe
public final class ConcurrentSet<E> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 64;
    private static final int INITIAL_CAPACITY = 16;
    private static final int MAX_CAPACITY = 1 << 26;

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
        long size;
    }

    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    public ConcurrentSet() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    private static int hash(Object value) {
        if (value == null) {
            throw new NullPointerException();
        }
        int hash = value.hashCode();
        return hash ^ (hash >>> 16);
    }

    private static int bucketIndex(int hash, int capacity) {
        return (hash >>> 6) & (capacity - 1);
    }

    public boolean add(E value) {
        int hash = hash(value);
        Stripe stripe = stripes[hash & (STRIPE_COUNT - 1)];

        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            for (Node node = stripe.buckets[index]; node != null; node = node.next) {
                if (node.hash == hash && value.equals(node.value)) {
                    return false;
                }
            }

            if (stripe.size >= stripe.buckets.length - stripe.buckets.length / 4
                    && stripe.buckets.length < MAX_CAPACITY) {
                grow(stripe);
                index = bucketIndex(hash, stripe.buckets.length);
            }

            stripe.buckets[index] = new Node(value, hash, stripe.buckets[index]);
            stripe.size++;
            return true;
        }
    }

    public boolean contains(Object value) {
        int hash = hash(value);
        Stripe stripe = stripes[hash & (STRIPE_COUNT - 1)];

        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            for (Node node = stripe.buckets[index]; node != null; node = node.next) {
                if (node.hash == hash && value.equals(node.value)) {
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
                if (node.hash == hash && value.equals(node.value)) {
                    if (previous == null) {
                        stripe.buckets[index] = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    stripe.size--;
                    return true;
                }
                previous = node;
                node = node.next;
            }
            return false;
        }
    }

    public int size() {
        long count = sizeLocked(0);
        return count >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
    }

    public boolean isEmpty() {
        return sizeLocked(0) == 0;
    }

    public void clear() {
        clearLocked(0);
    }

    private long sizeLocked(int index) {
        if (index == stripes.length) {
            long count = 0;
            for (Stripe stripe : stripes) {
                count += stripe.size;
            }
            return count;
        }

        synchronized (stripes[index]) {
            return sizeLocked(index + 1);
        }
    }

    private void clearLocked(int index) {
        if (index == stripes.length) {
            for (Stripe stripe : stripes) {
                for (int i = 0; i < stripe.buckets.length; i++) {
                    stripe.buckets[i] = null;
                }
                stripe.size = 0;
            }
            return;
        }

        synchronized (stripes[index]) {
            clearLocked(index + 1);
        }
    }

    private static void grow(Stripe stripe) {
        Node[] newBuckets = new Node[stripe.buckets.length * 2];

        for (Node head : stripe.buckets) {
            Node node = head;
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
}

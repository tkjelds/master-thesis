@ConcurrentSet.ThreadSafe
public final class ConcurrentSet<E> {
    @interface ThreadSafe {}

    private static final int STRIPE_BITS = 5;
    private static final int STRIPE_COUNT = 1 << STRIPE_BITS;
    private static final int INITIAL_BUCKETS = 16;
    private static final int MAX_BUCKETS = 1 << 27;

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
        Node[] buckets = new Node[INITIAL_BUCKETS];
        long size;
    }

    private interface LockedAction<T> {
        T run();
    }

    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    public ConcurrentSet() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    private static int hash(Object value) {
        if (value == null) {
            throw new NullPointerException("Null elements are not supported");
        }
        int h = value.hashCode();
        return h ^ (h >>> 16);
    }

    private static int bucketIndex(int hash, int bucketCount) {
        return (hash >>> STRIPE_BITS) & (bucketCount - 1);
    }

    private static void grow(Stripe stripe) {
        Node[] oldBuckets = stripe.buckets;
        if (oldBuckets.length == MAX_BUCKETS) {
            return;
        }

        Node[] newBuckets = new Node[oldBuckets.length << 1];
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

    public boolean add(E value) {
        int h = hash(value);
        Stripe stripe = stripes[h & (STRIPE_COUNT - 1)];

        synchronized (stripe) {
            int index = bucketIndex(h, stripe.buckets.length);
            for (Node node = stripe.buckets[index]; node != null; node = node.next) {
                if (node.hash == h && value.equals(node.value)) {
                    return false;
                }
            }

            Node added = new Node(value, h, null);
            int length = stripe.buckets.length;
            if (length < MAX_BUCKETS &&
                    stripe.size + 1 > length - (length >>> 2)) {
                grow(stripe);
                index = bucketIndex(h, stripe.buckets.length);
            }

            added.next = stripe.buckets[index];
            stripe.buckets[index] = added;
            stripe.size++;
            return true;
        }
    }

    public boolean contains(Object value) {
        int h = hash(value);
        Stripe stripe = stripes[h & (STRIPE_COUNT - 1)];

        synchronized (stripe) {
            int index = bucketIndex(h, stripe.buckets.length);
            for (Node node = stripe.buckets[index]; node != null; node = node.next) {
                if (node.hash == h && value.equals(node.value)) {
                    return true;
                }
            }
            return false;
        }
    }

    public boolean remove(Object value) {
        int h = hash(value);
        Stripe stripe = stripes[h & (STRIPE_COUNT - 1)];

        synchronized (stripe) {
            int index = bucketIndex(h, stripe.buckets.length);
            Node previous = null;
            Node node = stripe.buckets[index];

            while (node != null) {
                if (node.hash == h && value.equals(node.value)) {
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

    private <T> T withAllStripes(int index, LockedAction<T> action) {
        if (index == stripes.length) {
            return action.run();
        }
        synchronized (stripes[index]) {
            return withAllStripes(index + 1, action);
        }
    }

    private long countLocked() {
        long count = 0;
        for (int i = 0; i < stripes.length; i++) {
            count += stripes[i].size;
        }
        return count;
    }

    public long longSize() {
        return withAllStripes(0, new LockedAction<Long>() {
            public Long run() {
                return countLocked();
            }
        });
    }

    public int size() {
        long count = longSize();
        return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
    }

    public boolean isEmpty() {
        return withAllStripes(0, new LockedAction<Boolean>() {
            public Boolean run() {
                for (int i = 0; i < stripes.length; i++) {
                    if (stripes[i].size != 0) {
                        return false;
                    }
                }
                return true;
            }
        });
    }

    public void clear() {
        withAllStripes(0, new LockedAction<Object>() {
            public Object run() {
                for (int i = 0; i < stripes.length; i++) {
                    Stripe stripe = stripes[i];
                    for (int j = 0; j < stripe.buckets.length; j++) {
                        stripe.buckets[j] = null;
                    }
                    stripe.size = 0;
                }
                return null;
            }
        });
    }

    public Object[] toArray() {
        return withAllStripes(0, new LockedAction<Object[]>() {
            public Object[] run() {
                long count = countLocked();
                if (count > Integer.MAX_VALUE) {
                    throw new IllegalStateException("Set is too large for an array");
                }

                Object[] result = new Object[(int) count];
                int index = 0;
                for (int i = 0; i < stripes.length; i++) {
                    Node[] buckets = stripes[i].buckets;
                    for (int j = 0; j < buckets.length; j++) {
                        for (Node node = buckets[j]; node != null; node = node.next) {
                            result[index++] = node.value;
                        }
                    }
                }
                return result;
            }
        });
    }
}

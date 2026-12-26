@ConcurrentSet.ThreadSafe
public class ConcurrentSet<E> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;
    private static final int INITIAL_BUCKET_COUNT = 16;
    private static final int MAX_BUCKET_COUNT = 1 << 27;

    private static final class Node {
        final Object element;
        final int hash;
        Node next;

        Node(Object element, int hash, Node next) {
            this.element = element;
            this.hash = hash;
            this.next = next;
        }
    }

    private static final class Stripe {
        Node[] buckets = new Node[INITIAL_BUCKET_COUNT];
        long count;
    }

    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    public ConcurrentSet() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    private static int hash(Object element) {
        int h = element == null ? 0 : element.hashCode();
        return h ^ (h >>> 16);
    }

    private static boolean equal(Object a, Object b) {
        return a == b || (a != null && a.equals(b));
    }

    private Stripe stripeFor(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static int bucketFor(int hash, int bucketCount) {
        return (hash >>> 5) & (bucketCount - 1);
    }

    public boolean add(E element) {
        int hash = hash(element);
        Stripe stripe = stripeFor(hash);

        synchronized (stripe) {
            int index = bucketFor(hash, stripe.buckets.length);
            for (Node node = stripe.buckets[index]; node != null; node = node.next) {
                if (node.hash == hash && equal(element, node.element)) {
                    return false;
                }
            }

            Node newNode = new Node(element, hash, null);
            int length = stripe.buckets.length;
            if (length < MAX_BUCKET_COUNT
                    && stripe.count >= length - (length >>> 2)) {
                resize(stripe);
                index = bucketFor(hash, stripe.buckets.length);
            }

            newNode.next = stripe.buckets[index];
            stripe.buckets[index] = newNode;
            stripe.count++;
            return true;
        }
    }

    private static void resize(Stripe stripe) {
        Node[] oldBuckets = stripe.buckets;
        Node[] newBuckets = new Node[oldBuckets.length * 2];

        for (int i = 0; i < oldBuckets.length; i++) {
            Node node = oldBuckets[i];
            while (node != null) {
                Node next = node.next;
                int index = bucketFor(node.hash, newBuckets.length);
                node.next = newBuckets[index];
                newBuckets[index] = node;
                node = next;
            }
        }
        stripe.buckets = newBuckets;
    }

    public boolean remove(Object element) {
        int hash = hash(element);
        Stripe stripe = stripeFor(hash);

        synchronized (stripe) {
            int index = bucketFor(hash, stripe.buckets.length);
            Node previous = null;
            Node node = stripe.buckets[index];

            while (node != null) {
                if (node.hash == hash && equal(element, node.element)) {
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

    public boolean contains(Object element) {
        int hash = hash(element);
        Stripe stripe = stripeFor(hash);

        synchronized (stripe) {
            int index = bucketFor(hash, stripe.buckets.length);
            for (Node node = stripe.buckets[index]; node != null; node = node.next) {
                if (node.hash == hash && equal(element, node.element)) {
                    return true;
                }
            }
            return false;
        }
    }

    public int size() {
        return sizeWithLocks(0);
    }

    private int sizeWithLocks(int index) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return sizeWithLocks(index + 1);
            }
        }

        long total = 0;
        for (int i = 0; i < stripes.length; i++) {
            total += stripes[i].count;
            if (total >= Integer.MAX_VALUE) {
                return Integer.MAX_VALUE;
            }
        }
        return (int) total;
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        clearWithLocks(0);
    }

    private void clearWithLocks(int index) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                clearWithLocks(index + 1);
            }
            return;
        }

        for (int i = 0; i < stripes.length; i++) {
            Stripe stripe = stripes[i];
            for (int j = 0; j < stripe.buckets.length; j++) {
                stripe.buckets[j] = null;
            }
            stripe.count = 0;
        }
    }

    public Object[] toArray() {
        return arrayWithLocks(0);
    }

    private Object[] arrayWithLocks(int index) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return arrayWithLocks(index + 1);
            }
        }

        long total = 0;
        for (int i = 0; i < stripes.length; i++) {
            total += stripes[i].count;
            if (total > Integer.MAX_VALUE) {
                throw new OutOfMemoryError("Set is too large for an array");
            }
        }

        Object[] result = new Object[(int) total];
        int position = 0;
        for (int i = 0; i < stripes.length; i++) {
            Node[] buckets = stripes[i].buckets;
            for (int j = 0; j < buckets.length; j++) {
                for (Node node = buckets[j]; node != null; node = node.next) {
                    result[position++] = node.element;
                }
            }
        }
        return result;
    }
}

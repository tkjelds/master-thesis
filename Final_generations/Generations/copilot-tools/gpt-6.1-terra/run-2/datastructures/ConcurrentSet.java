// Unbounded and accepts null. Operations wait only for monitors, not for
// elements or capacity; allocation failures propagate. Keys must retain stable
// equality and hash codes while present. size() saturates at Integer.MAX_VALUE.
@ConcurrentSet.ThreadSafe
public final class ConcurrentSet<E> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;
    private static final int INITIAL_CAPACITY = 16;
    private static final int MAX_CAPACITY = 1 << 27;

    private static final class Node {
        final int hash;
        final Object value;
        Node next;

        Node(int hash, Object value, Node next) {
            this.hash = hash;
            this.value = value;
            this.next = next;
        }
    }

    private static final class Stripe {
        Node[] buckets = new Node[INITIAL_CAPACITY];
        long count;
    }

    private static final class WholeSetOperation {
        static final int SIZE = 0;
        static final int CLEAR = 1;
        static final int SNAPSHOT = 2;

        final int type;
        int size;
        Object[] snapshot;

        WholeSetOperation(int type) {
            this.type = type;
        }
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

    private static boolean matches(Node node, int hash, Object value) {
        return node.hash == hash
                && (value == node.value || (value != null && value.equals(node.value)));
    }

    private static int bucketIndex(int hash, int length) {
        return (hash >>> 5) & (length - 1);
    }

    public boolean add(E value) {
        int hash = hash(value);
        Stripe stripe = stripes[hash & (STRIPE_COUNT - 1)];
        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            for (Node node = stripe.buckets[index]; node != null; node = node.next) {
                if (matches(node, hash, value)) {
                    return false;
                }
            }
            if (stripe.buckets.length < MAX_CAPACITY
                    && stripe.count + 1 > stripe.buckets.length - (stripe.buckets.length >>> 2)) {
                grow(stripe);
                index = bucketIndex(hash, stripe.buckets.length);
            }
            stripe.buckets[index] = new Node(hash, value, stripe.buckets[index]);
            stripe.count++;
            return true;
        }
    }

    private static void grow(Stripe stripe) {
        Node[] buckets = new Node[stripe.buckets.length * 2];
        for (int i = 0; i < stripe.buckets.length; i++) {
            Node node = stripe.buckets[i];
            while (node != null) {
                Node next = node.next;
                int index = bucketIndex(node.hash, buckets.length);
                node.next = buckets[index];
                buckets[index] = node;
                node = next;
            }
        }
        stripe.buckets = buckets;
    }

    public boolean contains(Object value) {
        int hash = hash(value);
        Stripe stripe = stripes[hash & (STRIPE_COUNT - 1)];
        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            for (Node node = stripe.buckets[index]; node != null; node = node.next) {
                if (matches(node, hash, value)) {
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
            for (Node node = stripe.buckets[index]; node != null; node = node.next) {
                if (matches(node, hash, value)) {
                    if (previous == null) {
                        stripe.buckets[index] = node.next;
                    } else {
                        previous.next = node.next;
                    }
                    stripe.count--;
                    return true;
                }
                previous = node;
            }
            return false;
        }
    }

    public int size() {
        WholeSetOperation operation = new WholeSetOperation(WholeSetOperation.SIZE);
        withAllStripes(0, operation);
        return operation.size;
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        withAllStripes(0, new WholeSetOperation(WholeSetOperation.CLEAR));
    }

    public Object[] toArray() {
        WholeSetOperation operation = new WholeSetOperation(WholeSetOperation.SNAPSHOT);
        withAllStripes(0, operation);
        return operation.snapshot;
    }

    private void withAllStripes(int index, WholeSetOperation operation) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                withAllStripes(index + 1, operation);
            }
            return;
        }

        if (operation.type == WholeSetOperation.CLEAR) {
            for (int i = 0; i < stripes.length; i++) {
                Stripe stripe = stripes[i];
                for (int j = 0; j < stripe.buckets.length; j++) {
                    stripe.buckets[j] = null;
                }
                stripe.count = 0;
            }
            return;
        }

        long count = 0;
        for (int i = 0; i < stripes.length; i++) {
            count += stripes[i].count;
        }
        operation.size = count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
        if (operation.type == WholeSetOperation.SNAPSHOT) {
            if (count > Integer.MAX_VALUE) {
                throw new IllegalStateException("Set is too large to fit in an array");
            }
            Object[] result = new Object[(int) count];
            int position = 0;
            for (int i = 0; i < stripes.length; i++) {
                Node[] buckets = stripes[i].buckets;
                for (int j = 0; j < buckets.length; j++) {
                    for (Node node = buckets[j]; node != null; node = node.next) {
                        result[position++] = node.value;
                    }
                }
            }
            operation.snapshot = result;
        }
    }
}

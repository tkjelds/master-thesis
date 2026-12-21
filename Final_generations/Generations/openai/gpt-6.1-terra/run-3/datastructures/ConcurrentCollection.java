/**
 * A thread-safe, unbounded set-like collection.
 *
 * Elements must have stable hash codes and equality while stored. Their
 * hashCode and equals methods must not reenter this collection.
 *
 * add returns false for an existing element; remove returns false for an
 * absent element. Null is supported. Operations do not wait for capacity or
 * for an element to become available.
 *
 * Individual element operations lock only one stripe. size, isEmpty, clear,
 * and snapshot lock all stripes in a fixed order and are atomic. snapshot
 * returns an independent array in unspecified order.
 */
@ConcurrentCollection.ThreadSafe
public final class ConcurrentCollection<E> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;
    private static final int INITIAL_CAPACITY = 16;
    private static final int MAX_CAPACITY = 1 << 27;

    private static final int MEASURE = 0;
    private static final int SNAPSHOT = 1;
    private static final int CLEAR = 2;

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
        Node[] table = new Node[INITIAL_CAPACITY];
        long count;
    }

    private static final class Result {
        final int action;
        long count;
        Object[] values;

        Result(int action) {
            this.action = action;
        }
    }

    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    public ConcurrentCollection() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    private static int hash(Object value) {
        int h = value == null ? 0 : value.hashCode();
        return h ^ (h >>> 16);
    }

    private static boolean equal(Object requested, Object stored) {
        return requested == stored
                || (requested != null && requested.equals(stored));
    }

    private static int bucketIndex(int hash, int capacity) {
        return (hash >>> 5) & (capacity - 1);
    }

    private static void grow(Stripe stripe) {
        Node[] oldTable = stripe.table;
        if (oldTable.length >= MAX_CAPACITY) {
            return;
        }

        Node[] newTable = new Node[oldTable.length * 2];
        for (int i = 0; i < oldTable.length; i++) {
            Node node = oldTable[i];
            while (node != null) {
                Node next = node.next;
                int index = bucketIndex(node.hash, newTable.length);
                node.next = newTable[index];
                newTable[index] = node;
                node = next;
            }
        }
        stripe.table = newTable;
    }

    public boolean add(E value) {
        int h = hash(value);
        Stripe stripe = stripes[h & (STRIPE_COUNT - 1)];

        synchronized (stripe) {
            int index = bucketIndex(h, stripe.table.length);
            for (Node node = stripe.table[index]; node != null; node = node.next) {
                if (node.hash == h && equal(value, node.value)) {
                    return false;
                }
            }

            if (stripe.count >= (long) stripe.table.length * 3 / 4) {
                grow(stripe);
                index = bucketIndex(h, stripe.table.length);
            }

            stripe.table[index] = new Node(value, h, stripe.table[index]);
            stripe.count++;
            return true;
        }
    }

    public boolean contains(Object value) {
        int h = hash(value);
        Stripe stripe = stripes[h & (STRIPE_COUNT - 1)];

        synchronized (stripe) {
            int index = bucketIndex(h, stripe.table.length);
            for (Node node = stripe.table[index]; node != null; node = node.next) {
                if (node.hash == h && equal(value, node.value)) {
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
            int index = bucketIndex(h, stripe.table.length);
            Node previous = null;
            Node node = stripe.table[index];

            while (node != null) {
                if (node.hash == h && equal(value, node.value)) {
                    if (previous == null) {
                        stripe.table[index] = node.next;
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

    /**
     * Returns the number of elements, capped at Integer.MAX_VALUE.
     */
    public int size() {
        Result result = new Result(MEASURE);
        lockAll(0, result);
        return result.count >= Integer.MAX_VALUE
                ? Integer.MAX_VALUE : (int) result.count;
    }

    public boolean isEmpty() {
        Result result = new Result(MEASURE);
        lockAll(0, result);
        return result.count == 0;
    }

    public void clear() {
        lockAll(0, new Result(CLEAR));
    }

    /**
     * Returns an atomic snapshot. Throws IllegalStateException if the
     * collection has more elements than an array can represent.
     */
    public Object[] snapshot() {
        Result result = new Result(SNAPSHOT);
        lockAll(0, result);
        return result.values;
    }

    private void lockAll(int index, Result result) {
        if (index == stripes.length) {
            performAllLocked(result);
            return;
        }

        synchronized (stripes[index]) {
            lockAll(index + 1, result);
        }
    }

    private void performAllLocked(Result result) {
        if (result.action == CLEAR) {
            for (int i = 0; i < stripes.length; i++) {
                Stripe stripe = stripes[i];
                for (int j = 0; j < stripe.table.length; j++) {
                    stripe.table[j] = null;
                }
                stripe.count = 0;
            }
            return;
        }

        long total = 0;
        for (int i = 0; i < stripes.length; i++) {
            total += stripes[i].count;
        }
        result.count = total;

        if (result.action == SNAPSHOT) {
            if (total > Integer.MAX_VALUE) {
                throw new IllegalStateException("Snapshot is too large");
            }

            Object[] values = new Object[(int) total];
            int position = 0;
            for (int i = 0; i < stripes.length; i++) {
                Node[] table = stripes[i].table;
                for (int j = 0; j < table.length; j++) {
                    for (Node node = table[j]; node != null; node = node.next) {
                        values[position++] = node.value;
                    }
                }
            }
            result.values = values;
        }
    }
}

/**
 * A concurrent, naturally ordered set.
 *
 * Keys must remain immutable while stored. Keys that compare as equal must
 * have the same hash code. Comparisons and hash codes must not mutate this set.
 * The set is unbounded; operations wait only for monitor contention.
 */
@ConcurrentSkipListSet.ThreadSafe
public final class ConcurrentSkipListSet<E extends Comparable<? super E>> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;
    private static final int MAX_LEVEL = 32;

    private static final class Node<T> {
        final T key;
        final Node<T>[] next;

        @SuppressWarnings("unchecked")
        Node(T key, int height) {
            this.key = key;
            this.next = (Node<T>[]) new Node<?>[height];
        }
    }

    private static final class Stripe<T> {
        final Node<T> head = new Node<T>(null, MAX_LEVEL);
        long size;
        int randomState;

        Stripe(int seed) {
            randomState = seed;
        }

        int nextHeight() {
            int x = randomState;
            x ^= x << 13;
            x ^= x >>> 17;
            x ^= x << 5;
            randomState = x;

            int height = 1;
            while (height < MAX_LEVEL && (x & 1) != 0) {
                height++;
                x >>>= 1;
            }
            return height;
        }
    }

    private final Stripe<E>[] stripes;

    @SuppressWarnings("unchecked")
    public ConcurrentSkipListSet() {
        stripes = (Stripe<E>[]) new Stripe<?>[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe<E>(0x9e3779b9 * (i + 1));
        }
    }

    private Stripe<E> stripeFor(E key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    public boolean contains(E key) {
        Stripe<E> stripe = stripeFor(key);
        synchronized (stripe) {
            Node<E> current = stripe.head;
            for (int level = MAX_LEVEL - 1; level >= 0; level--) {
                while (current.next[level] != null
                        && current.next[level].key.compareTo(key) < 0) {
                    current = current.next[level];
                }
            }
            current = current.next[0];
            return current != null && current.key.compareTo(key) == 0;
        }
    }

    public boolean add(E key) {
        Stripe<E> stripe = stripeFor(key);
        synchronized (stripe) {
            @SuppressWarnings("unchecked")
            Node<E>[] predecessors = (Node<E>[]) new Node<?>[MAX_LEVEL];

            Node<E> current = stripe.head;
            for (int level = MAX_LEVEL - 1; level >= 0; level--) {
                while (current.next[level] != null
                        && current.next[level].key.compareTo(key) < 0) {
                    current = current.next[level];
                }
                predecessors[level] = current;
            }

            current = current.next[0];
            if (current != null && current.key.compareTo(key) == 0) {
                return false;
            }

            int height = stripe.nextHeight();
            Node<E> node = new Node<E>(key, height);
            for (int level = 0; level < height; level++) {
                node.next[level] = predecessors[level].next[level];
                predecessors[level].next[level] = node;
            }
            stripe.size++;
            return true;
        }
    }

    public boolean remove(E key) {
        Stripe<E> stripe = stripeFor(key);
        synchronized (stripe) {
            @SuppressWarnings("unchecked")
            Node<E>[] predecessors = (Node<E>[]) new Node<?>[MAX_LEVEL];

            Node<E> current = stripe.head;
            for (int level = MAX_LEVEL - 1; level >= 0; level--) {
                while (current.next[level] != null
                        && current.next[level].key.compareTo(key) < 0) {
                    current = current.next[level];
                }
                predecessors[level] = current;
            }

            Node<E> target = current.next[0];
            if (target == null || target.key.compareTo(key) != 0) {
                return false;
            }

            for (int level = 0; level < target.next.length; level++) {
                predecessors[level].next[level] = target.next[level];
            }
            stripe.size--;
            return true;
        }
    }

    /** Returns the number of elements, saturated at Integer.MAX_VALUE. */
    public int size() {
        long count = sizeLocked(0);
        return count > 2147483647L ? 2147483647 : (int) count;
    }

    private long sizeLocked(int index) {
        if (index == STRIPE_COUNT) {
            long count = 0;
            for (int i = 0; i < STRIPE_COUNT; i++) {
                count += stripes[i].size;
            }
            return count;
        }
        synchronized (stripes[index]) {
            return sizeLocked(index + 1);
        }
    }

    public boolean isEmpty() {
        return sizeLocked(0) == 0;
    }

    public void clear() {
        clearLocked(0);
    }

    private void clearLocked(int index) {
        if (index == STRIPE_COUNT) {
            for (int i = 0; i < STRIPE_COUNT; i++) {
                Stripe<E> stripe = stripes[i];
                for (int level = 0; level < MAX_LEVEL; level++) {
                    stripe.head.next[level] = null;
                }
                stripe.size = 0;
            }
            return;
        }
        synchronized (stripes[index]) {
            clearLocked(index + 1);
        }
    }

    /** Returns a linearizable snapshot in natural order. */
    public Object[] toArray() {
        return snapshotLocked(0);
    }

    private Object[] snapshotLocked(int index) {
        if (index == STRIPE_COUNT) {
            long count = 0;
            for (int i = 0; i < STRIPE_COUNT; i++) {
                count += stripes[i].size;
            }
            if (count > 2147483647L) {
                throw new IllegalStateException("Set is too large for an array");
            }

            Object[] result = new Object[(int) count];
            @SuppressWarnings("unchecked")
            Node<E>[] cursors = (Node<E>[]) new Node<?>[STRIPE_COUNT];
            for (int i = 0; i < STRIPE_COUNT; i++) {
                cursors[i] = stripes[i].head.next[0];
            }

            for (int position = 0; position < result.length; position++) {
                int smallest = -1;
                for (int i = 0; i < STRIPE_COUNT; i++) {
                    if (cursors[i] != null
                            && (smallest < 0
                            || cursors[i].key.compareTo(cursors[smallest].key) < 0)) {
                        smallest = i;
                    }
                }
                result[position] = cursors[smallest].key;
                cursors[smallest] = cursors[smallest].next[0];
            }
            return result;
        }
        synchronized (stripes[index]) {
            return snapshotLocked(index + 1);
        }
    }
}

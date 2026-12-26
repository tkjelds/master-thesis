@ConcurrentSet.ThreadSafe
public final class ConcurrentSet<T> {
    @interface ThreadSafe {}


    private static final int STRIPE_COUNT = 16;
    private static final int INITIAL_BUCKETS_PER_STRIPE = 8;
    private static final int MAX_LOAD_NUMERATOR = 3;
    private static final int MAX_LOAD_DENOMINATOR = 4;

    private final Stripe<T>[] stripes;

    public ConcurrentSet() {
        @SuppressWarnings("unchecked")
        Stripe<T>[] arr = (Stripe<T>[]) new Stripe[STRIPE_COUNT];
        this.stripes = arr;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe<T>(INITIAL_BUCKETS_PER_STRIPE);
        }
    }

    /**
     * Adds the element if it is not already present.
     * Returns true if the set changed, false if the element was already present.
     * Never blocks waiting for capacity: the set is unbounded.
     * Throws NullPointerException for null elements.
     */
    public boolean add(T element) {
        checkNotNull(element);
        int h = spread(element);
        Stripe<T> s = stripes[h & (STRIPE_COUNT - 1)];
        synchronized (s.lock) {
            int idx = bucketIndex(h, s.table.length);
            for (Node<T> n = s.table[idx]; n != null; n = n.next) {
                if (n.hash == h && n.key.equals(element)) {
                    return false;
                }
            }
            s.table[idx] = new Node<T>(h, element, s.table[idx]);
            s.count++;
            if (s.count * MAX_LOAD_DENOMINATOR > s.table.length * MAX_LOAD_NUMERATOR * 1) {
                if (s.count * MAX_LOAD_DENOMINATOR > s.table.length * MAX_LOAD_NUMERATOR) {
                    s.resize();
                }
            }
            return true;
        }
    }

    /**
     * Removes the element if present.
     * Returns true if the set changed, false otherwise.
     * Throws NullPointerException for null elements.
     */
    public boolean remove(T element) {
        checkNotNull(element);
        int h = spread(element);
        Stripe<T> s = stripes[h & (STRIPE_COUNT - 1)];
        synchronized (s.lock) {
            int idx = bucketIndex(h, s.table.length);
            Node<T> prev = null;
            for (Node<T> n = s.table[idx]; n != null; prev = n, n = n.next) {
                if (n.hash == h && n.key.equals(element)) {
                    if (prev == null) {
                        s.table[idx] = n.next;
                    } else {
                        prev.next = n.next;
                    }
                    s.count--;
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Returns true if the element is present.
     * Throws NullPointerException for null elements.
     */
    public boolean contains(T element) {
        checkNotNull(element);
        int h = spread(element);
        Stripe<T> s = stripes[h & (STRIPE_COUNT - 1)];
        synchronized (s.lock) {
            int idx = bucketIndex(h, s.table.length);
            for (Node<T> n = s.table[idx]; n != null; n = n.next) {
                if (n.hash == h && n.key.equals(element)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Returns the number of elements. This is an atomic snapshot: all stripe
     * locks are held (acquired in ascending order) while the counts are read.
     */
    public int size() {
        return sumLocked(0, 0);
    }

    /** Returns true if the set has no elements (atomic snapshot, like size()). */
    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Removes all elements. Atomic with respect to other operations: all stripe
     * locks are held (acquired in ascending order) during the clear.
     */
    public void clear() {
        clearLocked(0);
    }

    // ---------- internal helpers ----------

    private int sumLocked(int i, int acc) {
        if (i == STRIPE_COUNT) {
            return acc;
        }
        Stripe<T> s = stripes[i];
        synchronized (s.lock) {
            return sumLocked(i + 1, acc + s.count);
        }
    }

    private void clearLocked(int i) {
        if (i == STRIPE_COUNT) {
            return;
        }
        Stripe<T> s = stripes[i];
        synchronized (s.lock) {
            s.reset();
            clearLocked(i + 1);
        }
    }

    private static void checkNotNull(Object o) {
        if (o == null) {
            throw new NullPointerException("null elements are not permitted");
        }
    }

    // Mixes high bits into low bits so both stripe and bucket selection are well distributed.
    private static int spread(Object key) {
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    // Bucket index uses bits above the stripe-selection bits (which are the low 4 bits).
    private static int bucketIndex(int hash, int tableLength) {
        return (hash >>> 4) & (tableLength - 1);
    }

    // ---------- nested types ----------

    private static final class Node<T> {
        final int hash;
        final T key;
        Node<T> next;

        Node(int hash, T key, Node<T> next) {
            this.hash = hash;
            this.key = key;
            this.next = next;
        }
    }

    /**
     * A stripe guards its own bucket table and element count with its own monitor.
     * Operations on different stripes proceed in parallel.
     */
    private static final class Stripe<T> {
        final Object lock = new Object();
        Node<T>[] table;
        int count;

        @SuppressWarnings("unchecked")
        Stripe(int buckets) {
            this.table = (Node<T>[]) new Node[buckets];
            this.count = 0;
        }

        // Must be called while holding lock.
        @SuppressWarnings("unchecked")
        void resize() {
            Node<T>[] newTable = (Node<T>[]) new Node[table.length * 2];
            for (int i = 0; i < table.length; i++) {
                Node<T> n = table[i];
                while (n != null) {
                    Node<T> next = n.next;
                    int idx = bucketIndex(n.hash, newTable.length);
                    n.next = newTable[idx];
                    newTable[idx] = n;
                    n = next;
                }
            }
            table = newTable;
        }

        // Must be called while holding lock.
        @SuppressWarnings("unchecked")
        void reset() {
            table = (Node<T>[]) new Node[INITIAL_BUCKETS_PER_STRIPE];
            count = 0;
        }
    }
}

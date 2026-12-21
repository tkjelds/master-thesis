import java.util.Objects;

@ConcurrentBag.ThreadSafe
Wait, that import is not allowed. Here is the corrected source without any imports:

public class ConcurrentBag {
    @interface ThreadSafe {}


    private static final int DEFAULT_STRIPES = 16;
    private static final int INITIAL_STRIPE_CAPACITY = 8;

    /** One independently locked segment of the bag. */
    private static final class Stripe {
        final Object lock = new Object();
        // All fields below are guarded by 'lock'.
        Object[] items = new Object[INITIAL_STRIPE_CAPACITY];
        int size;

        void push(Object item) {
            if (size == items.length) {
                Object[] bigger = new Object[items.length * 2];
                for (int i = 0; i < size; i++) {
                    bigger[i] = items[i];
                }
                items = bigger;
            }
            items[size++] = item;
        }

        Object pop() {
            Object item = items[--size];
            items[size] = null;
            return item;
        }

        /** Removes the element at index i by moving the last element into its slot. */
        void removeAt(int i) {
            items[i] = items[--size];
            items[size] = null;
        }
    }

    private final Stripe[] stripes;

    // Blocking coordination for remove(). Guarded by waitLock.
    private final Object waitLock = new Object();
    // Number of threads blocked (or about to block) in remove().
    // Written only under waitLock; read without the lock as a fast-path hint in add().
    private volatile int waiters;

    /** Creates a bag with the default number of stripes. */
    public ConcurrentBag() {
        this(DEFAULT_STRIPES);
    }

    /**
     * Creates a bag with the given number of independently locked stripes.
     *
     * @param stripeCount number of stripes, must be at least 1
     */
    public ConcurrentBag(int stripeCount) {
        if (stripeCount < 1) {
            throw new IllegalArgumentException("stripeCount must be >= 1");
        }
        stripes = new Stripe[stripeCount];
        for (int i = 0; i < stripeCount; i++) {
            stripes[i] = new Stripe();
        }
    }

    /**
     * Adds an element to the bag. Never blocks beyond the short stripe lock.
     *
     * @throws NullPointerException if item is null
     */
    public void add(Object item) {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Stripe s = stripes[stripeIndexForCurrentThread()];
        synchronized (s.lock) {
            s.push(item);
        }
        // Dekker-style handshake: the element is published (stripe lock released)
        // before reading 'waiters'; a remover increments 'waiters' before scanning.
        if (waiters > 0) {
            synchronized (waitLock) {
                waitLock.notifyAll();
            }
        }
    }

    /**
     * Removes and returns an arbitrary element, blocking while the bag is empty.
     * Policy: the caller waits until an element becomes available.
     *
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public Object remove() throws InterruptedException {
        Object item = tryRemove();
        if (item != null) {
            return item;
        }
        synchronized (waitLock) {
            waiters++;
            try {
                while (true) {
                    // Re-check under waitLock: any add that completed before this
                    // scan is visible; any later add will observe waiters > 0 and notify.
                    item = tryRemove();
                    if (item != null) {
                        return item;
                    }
                    waitLock.wait();
                }
            } finally {
                waiters--;
            }
        }
    }

    /**
     * Non-blocking removal of an arbitrary element.
     *
     * @return an element, or null if the bag was empty at the time of the scan
     */
    public Object tryRemove() {
        int start = stripeIndexForCurrentThread();
        for (int k = 0; k < stripes.length; k++) {
            Stripe s = stripes[(start + k) % stripes.length];
            synchronized (s.lock) {
                if (s.size > 0) {
                    return s.pop();
                }
            }
        }
        return null;
    }

    /**
     * Non-blocking removal of one occurrence equal to item.
     *
     * @return true if an occurrence was removed, false otherwise
     * @throws NullPointerException if item is null
     */
    public boolean removeItem(Object item) {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        for (int idx = 0; idx < stripes.length; idx++) {
            Stripe s = stripes[idx];
            synchronized (s.lock) {
                for (int i = 0; i < s.size; i++) {
                    if (equalsNonNull(item, s.items[i])) {
                        s.removeAt(i);
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Returns true if the bag contains at least one element equal to item.
     * This is a linearizable snapshot: all stripes are locked (in ascending
     * index order) while scanning.
     *
     * @throws NullPointerException if item is null
     */
    public boolean contains(Object item) {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        return countWithAllLocks(0, item, false) > 0;
    }

    /**
     * Returns the number of elements in the bag. This is a linearizable
     * snapshot taken while all stripes are locked in ascending index order.
     */
    public int size() {
        return countWithAllLocks(0, null, true);
    }

    /** Returns true if the bag currently holds no elements (snapshot). */
    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Recursively acquires the locks of stripes idx..end in ascending order and,
     * while holding all of them, counts either all elements (countAll == true)
     * or occurrences equal to target.
     */
    private int countWithAllLocks(int idx, Object target, boolean countAll) {
        if (idx == stripes.length) {
            return 0;
        }
        Stripe s = stripes[idx];
        synchronized (s.lock) {
            int count = 0;
            if (countAll) {
                count = s.size;
            } else {
                for (int i = 0; i < s.size; i++) {
                    if (equalsNonNull(target, s.items[i])) {
                        count++;
                    }
                }
            }
            return count + countWithAllLocks(idx + 1, target, countAll);
        }
    }

    private int stripeIndexForCurrentThread() {
        int h = System.identityHashCode(Thread.currentThread()) & 0x7fffffff;
        return h % stripes.length;
    }

    private static boolean equalsNonNull(Object a, Object b) {
        return a == b || (b != null && a.equals(b));
    }
}

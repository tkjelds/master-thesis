@ConcurrentBag.ThreadSafe
public final class ConcurrentBag<T> {
    @interface ThreadSafe {}


    private static final int STRIPES = 16;

    private static final class Node<T> {
        final T item;
        Node<T> next;

        Node(T item, Node<T> next) {
            this.item = item;
            this.next = next;
        }
    }

    private static final class Stripe<T> {
        Node<T> head;
        int count;
    }

    private final Stripe<T>[] stripes;

    // Coordination for blocking take(). Guarded by 'monitor'.
    private final Object monitor = new Object();
    private long generation;          // incremented on every signal, guarded by monitor
    private volatile int waiters;     // number of threads registered as waiting in take()

    @SuppressWarnings("unchecked")
    public ConcurrentBag() {
        stripes = (Stripe<T>[]) new Stripe[STRIPES];
        for (int i = 0; i < STRIPES; i++) {
            stripes[i] = new Stripe<T>();
        }
    }

    /**
     * Adds an element to the bag. Duplicates are allowed. Null elements are rejected.
     * Never blocks beyond the short per-stripe critical section.
     */
    public void add(T item) {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        int i = stripeIndex();
        synchronized (stripes[i]) {
            Stripe<T> s = stripes[i];
            s.head = new Node<T>(item, s.head);
            s.count++;
        }
        // Dekker-style check: waiters is written under monitor and read after the
        // stripe update, so a waiter that registered before our scan is always seen.
        if (waiters > 0) {
            signalWaiters();
        }
    }

    /**
     * Removes one occurrence of the given element if present.
     * Non-blocking. Returns true if an element was removed.
     */
    public boolean remove(Object o) {
        if (o == null) {
            return false;
        }
        for (int i = 0; i < STRIPES; i++) {
            synchronized (stripes[i]) {
                Stripe<T> s = stripes[i];
                Node<T> prev = null;
                Node<T> cur = s.head;
                while (cur != null) {
                    if (o.equals(cur.item)) {
                        if (prev == null) {
                            s.head = cur.next;
                        } else {
                            prev.next = cur.next;
                        }
                        s.count--;
                        return true;
                    }
                    prev = cur;
                    cur = cur.next;
                }
            }
        }
        return false;
    }

    /**
     * Returns true if the bag contains at least one occurrence of the element.
     * Non-blocking. Checks stripes one at a time, so it is not a global snapshot.
     */
    public boolean contains(Object o) {
        if (o == null) {
            return false;
        }
        for (int i = 0; i < STRIPES; i++) {
            synchronized (stripes[i]) {
                for (Node<T> cur = stripes[i].head; cur != null; cur = cur.next) {
                    if (o.equals(cur.item)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Removes and returns an arbitrary element, or null if the bag is empty.
     * Non-blocking.
     */
    public T tryRemoveAny() {
        int start = stripeIndex();
        for (int k = 0; k < STRIPES; k++) {
            int i = (start + k) % STRIPES;
            synchronized (stripes[i]) {
                Stripe<T> s = stripes[i];
                if (s.count > 0) {
                    T x = s.head.item;
                    s.head = s.head.next;
                    s.count--;
                    return x;
                }
            }
        }
        return null;
    }

    /**
     * Removes and returns an arbitrary element, blocking while the bag is empty.
     * Policy: the caller waits until an element is added or the thread is interrupted
     * (in which case InterruptedException is thrown).
     */
    public T take() throws InterruptedException {
        while (true) {
            T x = tryRemoveAny();
            if (x != null) {
                return x;
            }

            long g;
            synchronized (monitor) {
                g = generation;
                waiters++;
            }
            try {
                // Re-check after registering as a waiter to avoid lost wakeups.
                x = tryRemoveAny();
                if (x != null) {
                    return x;
                }
                synchronized (monitor) {
                    while (generation == g) {
                        monitor.wait();
                    }
                }
            } finally {
                synchronized (monitor) {
                    waiters--;
                }
            }
        }
    }

    /**
     * Returns the number of elements. The value is an atomic snapshot: all stripes
     * are locked in a fixed ascending order while counting.
     */
    public int size() {
        return sumLocked(0);
    }

    /** Returns true if the bag is empty (atomic snapshot, see size()). */
    public boolean isEmpty() {
        return size() == 0;
    }

    private int sumLocked(int idx) {
        if (idx == STRIPES) {
            return 0;
        }
        synchronized (stripes[idx]) {
            return stripes[idx].count + sumLocked(idx + 1);
        }
    }

    private void signalWaiters() {
        synchronized (monitor) {
            generation++;
            monitor.notifyAll();
        }
    }

    private static int stripeIndex() {
        int h = System.identityHashCode(Thread.currentThread()) & 0x7fffffff;
        return h % STRIPES;
    }
}

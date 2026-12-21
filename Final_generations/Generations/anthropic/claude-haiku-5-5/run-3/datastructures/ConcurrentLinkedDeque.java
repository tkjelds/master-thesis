@ConcurrentLinkedDeque.ThreadSafe
public final class ConcurrentLinkedDeque<E> {
    @interface ThreadSafe {}


    private static final int INITIAL_CAPACITY = 8;

    // Lock order: frontLock is always acquired before backLock when both are needed.
    // Fast paths acquire only one lock, so no lock-order cycle can form.
    private final Object frontLock = new Object();
    private final Object backLock = new Object();

    // Front stack: frontArr[frontSize - 1] is the deque's first element.
    // frontArr[0] is the element nearest the middle of the deque.
    private Object[] frontArr = new Object[INITIAL_CAPACITY];
    private int frontSize;

    // Back stack: backArr[backSize - 1] is the deque's last element.
    // backArr[0] is the element nearest the middle of the deque.
    private Object[] backArr = new Object[INITIAL_CAPACITY];
    private int backSize;

    // Policy:
    //  - The deque is unbounded, so addFirst/addLast never block.
    //  - pollFirst/pollLast/peekFirst/peekLast return null when the deque is empty.
    //  - removeFirst/removeLast throw IllegalStateException when the deque is empty
    //    (they never block, so no wait/notify is required).
    //  - null elements are rejected with NullPointerException.
    //
    // Concurrency: each end has its own monitor. Operations on one end only contend
    // with each other, and operations on opposite ends run in parallel whenever
    // the deque has elements on both sides. The two monitors are acquired together
    // only when one side must be rebalanced from the other, or for whole-deque
    // snapshots (size, isEmpty, clear), always in the order front then back.

    public ConcurrentLinkedDeque() {
    }

    public void addFirst(E e) {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (frontLock) {
            frontArr = ensureCapacity(frontArr, frontSize + 1);
            frontArr[frontSize++] = e;
        }
    }

    public void addLast(E e) {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (backLock) {
            backArr = ensureCapacity(backArr, backSize + 1);
            backArr[backSize++] = e;
        }
    }

    public E pollFirst() {
        // Fast path: front side has elements.
        synchronized (frontLock) {
            if (frontSize > 0) {
                return popFront();
            }
        }
        // Slow path: front may be empty; take both locks in canonical order.
        synchronized (frontLock) {
            synchronized (backLock) {
                if (frontSize == 0) {
                    if (backSize == 0) {
                        return null;
                    }
                    refillFront();
                }
                return popFront();
            }
        }
    }

    public E pollLast() {
        // Fast path: back side has elements.
        synchronized (backLock) {
            if (backSize > 0) {
                return popBack();
            }
        }
        // Slow path: back may be empty; take both locks in canonical order.
        synchronized (frontLock) {
            synchronized (backLock) {
                if (backSize == 0) {
                    if (frontSize == 0) {
                        return null;
                    }
                    refillBack();
                }
                return popBack();
            }
        }
    }

    public E removeFirst() {
        E e = pollFirst();
        if (e == null) {
            throw new IllegalStateException("deque is empty");
        }
        return e;
    }

    public E removeLast() {
        E e = pollLast();
        if (e == null) {
            throw new IllegalStateException("deque is empty");
        }
        return e;
    }

    public E peekFirst() {
        synchronized (frontLock) {
            if (frontSize > 0) {
                return topFront();
            }
        }
        synchronized (frontLock) {
            synchronized (backLock) {
                if (frontSize > 0) {
                    return topFront();
                }
                if (backSize > 0) {
                    return bottomBack();
                }
                return null;
            }
        }
    }

    public E peekLast() {
        synchronized (backLock) {
            if (backSize > 0) {
                return topBack();
            }
        }
        synchronized (frontLock) {
            synchronized (backLock) {
                if (backSize > 0) {
                    return topBack();
                }
                if (frontSize > 0) {
                    return bottomFront();
                }
                return null;
            }
        }
    }

    public int size() {
        synchronized (frontLock) {
            synchronized (backLock) {
                return frontSize + backSize;
            }
        }
    }

    public boolean isEmpty() {
        synchronized (frontLock) {
            synchronized (backLock) {
                return frontSize + backSize == 0;
            }
        }
    }

    public void clear() {
        synchronized (frontLock) {
            synchronized (backLock) {
                for (int i = 0; i < frontSize; i++) {
                    frontArr[i] = null;
                }
                for (int i = 0; i < backSize; i++) {
                    backArr[i] = null;
                }
                frontSize = 0;
                backSize = 0;
            }
        }
    }

    // ---- Helpers. Callers must hold the appropriate monitor(s). ----

    @SuppressWarnings("unchecked")
    private E popFront() {
        Object e = frontArr[--frontSize];
        frontArr[frontSize] = null;
        return (E) e;
    }

    @SuppressWarnings("unchecked")
    private E popBack() {
        Object e = backArr[--backSize];
        backArr[backSize] = null;
        return (E) e;
    }

    @SuppressWarnings("unchecked")
    private E topFront() {
        return (E) frontArr[frontSize - 1];
    }

    @SuppressWarnings("unchecked")
    private E topBack() {
        return (E) backArr[backSize - 1];
    }

    @SuppressWarnings("unchecked")
    private E bottomFront() {
        return (E) frontArr[0];
    }

    @SuppressWarnings("unchecked")
    private E bottomBack() {
        return (E) backArr[0];
    }

    /**
     * Precondition: both locks held, frontSize == 0, backSize > 0.
     * Moves the first ceil(k/2) elements of the deque (taken from the back stack's
     * middle end) onto the front stack, so the front stack's top is the deque's first element.
     */
    private void refillFront() {
        int k = backSize;
        int m = (k + 1) / 2;
        frontArr = ensureCapacity(frontArr, frontSize + m);
        for (int i = m - 1; i >= 0; i--) {
            frontArr[frontSize++] = backArr[i];
        }
        System.arraycopy(backArr, m, backArr, 0, k - m);
        for (int i = k - m; i < k; i++) {
            backArr[i] = null;
        }
        backSize = k - m;
    }

    /**
     * Precondition: both locks held, backSize == 0, frontSize > 0.
     * Moves the last ceil(k/2) elements of the deque (taken from the front stack's
     * middle end) onto the back stack, so the back stack's top is the deque's last element.
     */
    private void refillBack() {
        int k = frontSize;
        int m = (k + 1) / 2;
        backArr = ensureCapacity(backArr, backSize + m);
        for (int i = m - 1; i >= 0; i--) {
            backArr[backSize++] = frontArr[i];
        }
        System.arraycopy(frontArr, m, frontArr, 0, k - m);
        for (int i = k - m; i < k; i++) {
            frontArr[i] = null;
        }
        frontSize = k - m;
    }

    private static Object[] ensureCapacity(Object[] arr, int needed) {
        if (needed <= arr.length) {
            return arr;
        }
        int newCap = Math.max(needed, arr.length * 2);
        Object[] bigger = new Object[newCap];
        for (int i = 0; i < arr.length; i++) {
            bigger[i] = arr[i];
        }
        return bigger;
    }
}

@ConcurrentLinkedDeque.ThreadSafe
public final class ConcurrentLinkedDeque {
    @interface ThreadSafe {}


    private static final class Node {
        final Object value;
        Node next;

        Node(Object value, Node next) {
            this.value = value;
            this.next = next;
        }
    }

    // Lock order (must always be respected to avoid deadlock):
    //   stateLock -> frontLock -> backLock
    // No thread ever requests a lock that is earlier in this order while
    // holding a later one. Ordinary single-end operations hold only one
    // end lock at a time; only the rare rebalancing path holds both end locks.
    //
    // The deque is represented as two linked stacks:
    //   front stack: top is the logical first element.
    //   back stack:  top is the logical last element.
    // Logical order = front stack (top..bottom) followed by back stack (bottom..top).
    private final Object frontLock = new Object();
    private final Object backLock = new Object();
    private final Object stateLock = new Object();

    // Guarded by frontLock
    private Node frontTop;
    private int frontCount;

    // Guarded by backLock
    private Node backTop;
    private int backCount;

    // Guarded by stateLock
    private int waiters;

    public ConcurrentLinkedDeque() {
    }

    // ---------------------------------------------------------------------
    // Insertion
    // ---------------------------------------------------------------------

    public void addFirst(Object value) {
        if (value == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (frontLock) {
            frontTop = new Node(value, frontTop);
            frontCount++;
        }
        signalNotEmpty();
    }

    public void addLast(Object value) {
        if (value == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (backLock) {
            backTop = new Node(value, backTop);
            backCount++;
        }
        signalNotEmpty();
    }

    // ---------------------------------------------------------------------
    // Non-blocking removal: returns null if the deque is empty
    // ---------------------------------------------------------------------

    public Object pollFirst() {
        synchronized (frontLock) {
            if (frontTop != null) {
                return popFrontLocked();
            }
        }
        // Slow path: front side is empty, may need to take from back side.
        synchronized (frontLock) {
            synchronized (backLock) {
                if (frontTop == null) {
                    if (backCount == 0) {
                        return null;
                    }
                    rebalanceLocked(true);
                }
                return popFrontLocked();
            }
        }
    }

    public Object pollLast() {
        synchronized (backLock) {
            if (backTop != null) {
                return popBackLocked();
            }
        }
        // Slow path: back side is empty, may need to take from front side.
        synchronized (frontLock) {
            synchronized (backLock) {
                if (backTop == null) {
                    if (frontCount == 0) {
                        return null;
                    }
                    rebalanceLocked(false);
                }
                return popBackLocked();
            }
        }
    }

    // ---------------------------------------------------------------------
    // Non-blocking inspection: returns null if the deque is empty
    // ---------------------------------------------------------------------

    public Object peekFirst() {
        synchronized (frontLock) {
            if (frontTop != null) {
                return frontTop.value;
            }
        }
        synchronized (frontLock) {
            synchronized (backLock) {
                if (frontTop == null) {
                    if (backCount == 0) {
                        return null;
                    }
                    rebalanceLocked(true);
                }
                return frontTop.value;
            }
        }
    }

    public Object peekLast() {
        synchronized (backLock) {
            if (backTop != null) {
                return backTop.value;
            }
        }
        synchronized (frontLock) {
            synchronized (backLock) {
                if (backTop == null) {
                    if (frontCount == 0) {
                        return null;
                    }
                    rebalanceLocked(false);
                }
                return backTop.value;
            }
        }
    }

    // ---------------------------------------------------------------------
    // Blocking removal: waits while the deque is empty
    // ---------------------------------------------------------------------

    public Object takeFirst() throws InterruptedException {
        synchronized (stateLock) {
            waiters++;
            try {
                while (true) {
                    Object v = pollFirst();
                    if (v != null) {
                        return v;
                    }
                    stateLock.wait();
                }
            } finally {
                waiters--;
            }
        }
    }

    public Object takeLast() throws InterruptedException {
        synchronized (stateLock) {
            waiters++;
            try {
                while (true) {
                    Object v = pollLast();
                    if (v != null) {
                        return v;
                    }
                    stateLock.wait();
                }
            } finally {
                waiters--;
            }
        }
    }

    // ---------------------------------------------------------------------
    // Snapshot-style queries and bulk operations
    // ---------------------------------------------------------------------

    public int size() {
        synchronized (frontLock) {
            synchronized (backLock) {
                return frontCount + backCount;
            }
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        synchronized (frontLock) {
            synchronized (backLock) {
                frontTop = null;
                frontCount = 0;
                backTop = null;
                backCount = 0;
            }
        }
    }

    // ---------------------------------------------------------------------
    // Internal helpers
    // ---------------------------------------------------------------------

    // Caller must hold frontLock and the deque must have a non-empty front stack.
    private Object popFrontLocked() {
        Node n = frontTop;
        frontTop = n.next;
        frontCount--;
        return n.value;
    }

    // Caller must hold backLock and the deque must have a non-empty back stack.
    private Object popBackLocked() {
        Node n = backTop;
        backTop = n.next;
        backCount--;
        return n.value;
    }

    // Caller must hold both frontLock and backLock.
    // Redistributes all elements so that the front side and back side are
    // rebalanced. If forFirst is true, the front side receives at least one
    // element (requires total size >= 1). If forFirst is false, the back side
    // receives at least one element (requires total size >= 1).
    // Each rebalance is O(n) but leaves about n/2 elements on each side,
    // so the cost is amortized over subsequent single-end operations.
    private void rebalanceLocked(boolean forFirst) {
        int n = frontCount + backCount;
        if (n == 0) {
            return;
        }
        Object[] arr = new Object[n];

        // Front stack: top is logical first element -> fill from index 0 upward.
        int idx = 0;
        for (Node node = frontTop; node != null; node = node.next) {
            arr[idx++] = node.value;
        }
        // Back stack: top is logical last element -> fill from index n-1 downward.
        int pos = n - 1;
        for (Node node = backTop; node != null; node = node.next) {
            arr[pos--] = node.value;
        }

        int f = forFirst ? (n + 1) / 2 : n / 2;

        frontTop = null;
        frontCount = f;
        for (int i = f - 1; i >= 0; i--) {
            frontTop = new Node(arr[i], frontTop);
        }

        backTop = null;
        backCount = n - f;
        for (int i = f; i < n; i++) {
            backTop = new Node(arr[i], backTop);
        }
    }

    private void signalNotEmpty() {
        synchronized (stateLock) {
            if (waiters > 0) {
                stateLock.notifyAll();
            }
        }
    }
}

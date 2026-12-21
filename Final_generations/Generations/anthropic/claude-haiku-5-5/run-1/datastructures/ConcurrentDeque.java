@ConcurrentDeque.ThreadSafe
public final class ConcurrentDeque<E> {
    @interface ThreadSafe {}


    // Deques with at least SMALL elements allow front and back operations to proceed
    // concurrently, each holding only its own end lock. Smaller deques fall back to
    // acquiring both end locks (always in the order frontLock, then backLock).
    private static final int SMALL = 4;

    private static final class Node<T> {
        T item;
        Node<T> prev;
        Node<T> next;

        Node(T item) {
            this.item = item;
        }
    }

    private final Node<E> head = new Node<>(null);
    private final Node<E> tail = new Node<>(null);

    private final Object frontLock = new Object();
    private final Object backLock = new Object();
    private final Object stateLock = new Object();

    // Guarded by stateLock.
    private final int capacity;
    private int size;
    private int waiting;

    /** Creates an unbounded deque. */
    public ConcurrentDeque() {
        this(Integer.MAX_VALUE);
    }

    /**
     * Creates a deque bounded by the given capacity.
     * Non-blocking offers fail when full; blocking puts wait until space is available.
     */
    public ConcurrentDeque(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        head.next = tail;
        tail.prev = head;
    }

    // ------------------------------------------------------------------
    // Non-blocking front operations
    // ------------------------------------------------------------------

    /** Inserts at the front; returns false if the deque is full. */
    public boolean offerFirst(E e) {
        requireNonNull(e);
        synchronized (frontLock) {
            if (isLarge()) {
                if (isFull()) {
                    return false;
                }
                linkFirst(e);
                addCount();
                return true;
            }
        }
        synchronized (frontLock) {
            synchronized (backLock) {
                if (isFull()) {
                    return false;
                }
                linkFirst(e);
                addCount();
                return true;
            }
        }
    }

    /** Removes from the front; returns null if the deque is empty. */
    public E pollFirst() {
        synchronized (frontLock) {
            if (isLarge()) {
                E x = unlinkFirst();
                subCount();
                return x;
            }
        }
        synchronized (frontLock) {
            synchronized (backLock) {
                if (isEmpty()) {
                    return null;
                }
                E x = unlinkFirst();
                subCount();
                return x;
            }
        }
    }

    // ------------------------------------------------------------------
    // Non-blocking back operations
    // ------------------------------------------------------------------

    /** Inserts at the back; returns false if the deque is full. */
    public boolean offerLast(E e) {
        requireNonNull(e);
        synchronized (backLock) {
            if (isLarge()) {
                if (isFull()) {
                    return false;
                }
                linkLast(e);
                addCount();
                return true;
            }
        }
        synchronized (frontLock) {
            synchronized (backLock) {
                if (isFull()) {
                    return false;
                }
                linkLast(e);
                addCount();
                return true;
            }
        }
    }

    /** Removes from the back; returns null if the deque is empty. */
    public E pollLast() {
        synchronized (backLock) {
            if (isLarge()) {
                E x = unlinkLast();
                subCount();
                return x;
            }
        }
        synchronized (frontLock) {
            synchronized (backLock) {
                if (isEmpty()) {
                    return null;
                }
                E x = unlinkLast();
                subCount();
                return x;
            }
        }
    }

    // ------------------------------------------------------------------
    // Blocking operations (policy: block while full / empty; interruptible)
    // ------------------------------------------------------------------

    /** Inserts at the front, blocking while the deque is full. */
    public void putFirst(E e) throws InterruptedException {
        requireNonNull(e);
        while (true) {
            awaitNotFull();
            if (offerFirst(e)) {
                return;
            }
        }
    }

    /** Inserts at the back, blocking while the deque is full. */
    public void putLast(E e) throws InterruptedException {
        requireNonNull(e);
        while (true) {
            awaitNotFull();
            if (offerLast(e)) {
                return;
            }
        }
    }

    /** Removes from the front, blocking while the deque is empty. */
    public E takeFirst() throws InterruptedException {
        while (true) {
            awaitNotEmpty();
            E x = pollFirst();
            if (x != null) {
                return x;
            }
        }
    }

    /** Removes from the back, blocking while the deque is empty. */
    public E takeLast() throws InterruptedException {
        while (true) {
            awaitNotEmpty();
            E x = pollLast();
            if (x != null) {
                return x;
            }
        }
    }

    // ------------------------------------------------------------------
    // Queries
    // ------------------------------------------------------------------

    /** Returns the number of elements at the linearization point of this call. */
    public int size() {
        synchronized (stateLock) {
            return size;
        }
    }

    /** Returns true if the deque was empty at the linearization point of this call. */
    public boolean isEmpty() {
        synchronized (stateLock) {
            return size == 0;
        }
    }

    // ------------------------------------------------------------------
    // Internal helpers
    // ------------------------------------------------------------------

    private static void requireNonNull(Object o) {
        if (o == null) {
            throw new NullPointerException("null elements are not permitted");
        }
    }

    /** True if the deque is large enough for end-local operations. */
    private boolean isLarge() {
        synchronized (stateLock) {
            return size >= SMALL;
        }
    }

    private boolean isFull() {
        synchronized (stateLock) {
            return size >= capacity;
        }
    }

    private void addCount() {
        synchronized (stateLock) {
            size++;
            if (waiting > 0) {
                stateLock.notifyAll();
            }
        }
    }

    private void subCount() {
        synchronized (stateLock) {
            size--;
            if (waiting > 0) {
                stateLock.notifyAll();
            }
        }
    }

    /** Caller must hold stateLock. */
    private void waitOnState() throws InterruptedException {
        waiting++;
        try {
            stateLock.wait();
        } finally {
            waiting--;
        }
    }

    private void awaitNotEmpty() throws InterruptedException {
        synchronized (stateLock) {
            while (size == 0) {
                waitOnState();
            }
        }
    }

    private void awaitNotFull() throws InterruptedException {
        synchronized (stateLock) {
            while (size >= capacity) {
                waitOnState();
            }
        }
    }

    /** Caller must hold frontLock (and backLock if the deque may be small). */
    private void linkFirst(E e) {
        Node<E> n = new Node<>(e);
        Node<E> f = head.next;
        n.prev = head;
        n.next = f;
        f.prev = n;
        head.next = n;
    }

    /** Caller must hold frontLock (and backLock if the deque may be small); deque non-empty. */
    private E unlinkFirst() {
        Node<E> n = head.next;
        Node<E> nx = n.next;
        head.next = nx;
        nx.prev = head;
        E item = n.item;
        n.item = null;
        n.next = null;
        n.prev = null;
        return item;
    }

    /** Caller must hold backLock (and frontLock if the deque may be small). */
    private void linkLast(E e) {
        Node<E> n = new Node<>(e);
        Node<E> p = tail.prev;
        n.next = tail;
        n.prev = p;
        p.next = n;
        tail.prev = n;
    }

    /** Caller must hold backLock (and frontLock if the deque may be small); deque non-empty. */
    private E unlinkLast() {
        Node<E> n = tail.prev;
        Node<E> p = n.prev;
        tail.prev = p;
        p.next = tail;
        E item = n.item;
        n.item = null;
        n.next = null;
        n.prev = null;
        return item;
    }
}

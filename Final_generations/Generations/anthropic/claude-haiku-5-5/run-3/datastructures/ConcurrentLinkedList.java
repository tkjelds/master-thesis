@ConcurrentLinkedList.ThreadSafe
public final class ConcurrentLinkedList<E> {
    @interface ThreadSafe {}


    /*
     * Design overview
     * ---------------
     * - The list is a singly linked list with a permanent sentinel head node.
     * - Each node carries its own lock (a small mutex built from the intrinsic
     *   monitor of the node, using synchronized blocks, wait and notifyAll).
     * - Traversals use hand-over-hand (lock-coupling) locking: a thread holds at
     *   most two node locks at a time, always acquired in list order, so
     *   operations on different parts of the list proceed in parallel and
     *   deadlock is impossible (locks are always taken head -> tail).
     * - A separate state monitor (stateLock) guards the element count and the
     *   number of insertions in progress (reserved). It is never held while a
     *   node lock is acquired, so the only nesting that occurs is
     *   node lock -> stateLock, which cannot form a cycle.
     *
     * Capacity and blocking policy
     * ----------------------------
     * - The list has a capacity (default: unbounded, Integer.MAX_VALUE).
     * - put(e) blocks while the list is full; offer(e) returns false if full.
     * - take() blocks while the list is empty; poll() returns null if empty.
     * - Blocking waits happen only on stateLock, are guarded by while loops,
     *   and are signalled with notifyAll whenever the count changes.
     * - If a blocked thread is interrupted, the blocking method throws
     *   InterruptedException and no state change is made.
     * - Null elements are rejected with NullPointerException.
     * - remove(Object), contains(Object), get(int) and size() are non-blocking.
     *
     * Linearization
     * -------------
     * - Insertions linearize when the node is linked (under the predecessor lock).
     * - Removals of the first element linearize when the count is decremented.
     * - remove(Object) linearizes while it holds the locks of the unlinked node
     *   and its predecessor.
     * - contains/get traverse with lock coupling; they observe a consistent
     *   state of every node they pass through.
     */

    private static final class Node<E> {
        E item;
        Node<E> next;
        private boolean locked;

        Node(E item) {
            this.item = item;
        }

        void lock() {
            boolean interrupted = false;
            synchronized (this) {
                while (locked) {
                    try {
                        wait();
                    } catch (InterruptedException ie) {
                        interrupted = true;
                    }
                }
                locked = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void unlock() {
            synchronized (this) {
                locked = false;
                notifyAll();
            }
        }
    }

    private final Node<E> head = new Node<>(null);
    private final int capacity;
    private final Object stateLock = new Object();
    private int size;      // committed elements (guarded by stateLock)
    private int reserved;  // slots reserved by insertions in progress (guarded by stateLock)

    public ConcurrentLinkedList() {
        this(Integer.MAX_VALUE);
    }

    public ConcurrentLinkedList(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
        this.capacity = capacity;
    }

    /* ----------------------------- insertion ----------------------------- */

    /** Appends e, blocking while the list is full. */
    public void put(E e) throws InterruptedException {
        insert(e, true);
    }

    /** Appends e if there is room; returns false immediately if the list is full. */
    public boolean offer(E e) throws InterruptedException {
        return insert(e, false);
    }

    private boolean insert(E e, boolean blocking) throws InterruptedException {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        if (!reserve(blocking)) {
            return false;
        }

        Node<E> node = new Node<>(e);
        Node<E> prev = head;
        prev.lock();
        Node<E> cur = prev.next;
        while (cur != null) {
            cur.lock();
            prev.unlock();
            prev = cur;
            cur = cur.next;
        }
        prev.next = node;
        prev.unlock();

        synchronized (stateLock) {
            reserved--;
            size++;
            stateLock.notifyAll();
        }
        return true;
    }

    private boolean reserve(boolean blocking) throws InterruptedException {
        synchronized (stateLock) {
            while (size + reserved >= capacity) {
                if (!blocking) {
                    return false;
                }
                stateLock.wait();
            }
            reserved++;
            return true;
        }
    }

    /* ----------------------------- removal ------------------------------- */

    /** Removes and returns the first element, blocking while the list is empty. */
    public E take() throws InterruptedException {
        return removeFirstInternal(true);
    }

    /** Removes and returns the first element, or null if the list is empty. */
    public E poll() throws InterruptedException {
        return removeFirstInternal(false);
    }

    private E removeFirstInternal(boolean blocking) throws InterruptedException {
        synchronized (stateLock) {
            while (size == 0) {
                if (!blocking) {
                    return null;
                }
                stateLock.wait();
            }
            size--;
            stateLock.notifyAll(); // a slot has been freed for blocked producers
        }

        // A claimed element is guaranteed to be linked (size counts only linked
        // elements, and every claimed-but-unlinked element is accounted for),
        // so head.next is non-null here.
        head.lock();
        Node<E> first = head.next;
        if (first == null) {
            head.unlock();
            throw new IllegalStateException("internal invariant violated: no linked element");
        }
        first.lock();
        E item = first.item;
        head.next = first.next;
        first.next = null;
        first.unlock();
        head.unlock();
        return item;
    }

    /** Removes the first occurrence of o (by equals). Returns true if removed. */
    public boolean remove(Object o) {
        if (o == null) {
            return false;
        }
        Node<E> prev = head;
        prev.lock();
        Node<E> cur = prev.next;
        while (cur != null) {
            cur.lock();
            if (o.equals(cur.item)) {
                synchronized (stateLock) {
                    size--;
                    stateLock.notifyAll();
                }
                prev.next = cur.next;
                cur.next = null;
                cur.unlock();
                prev.unlock();
                return true;
            }
            prev.unlock();
            prev = cur;
            cur = cur.next;
        }
        prev.unlock();
        return false;
    }

    /* ----------------------------- queries ------------------------------- */

    /** Returns true if the list contains an element equal to o. */
    public boolean contains(Object o) {
        if (o == null) {
            return false;
        }
        Node<E> prev = head;
        prev.lock();
        Node<E> cur = prev.next;
        while (cur != null) {
            cur.lock();
            boolean found = o.equals(cur.item);
            prev.unlock();
            if (found) {
                cur.unlock();
                return true;
            }
            prev = cur;
            cur = cur.next;
        }
        prev.unlock();
        return false;
    }

    /** Returns the element at the given index. */
    public E get(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("index: " + index);
        }
        Node<E> prev = head;
        prev.lock();
        Node<E> cur = prev.next;
        int i = 0;
        while (cur != null) {
            cur.lock();
            prev.unlock();
            if (i == index) {
                E item = cur.item;
                cur.unlock();
                return item;
            }
            prev = cur;
            cur = cur.next;
            i++;
        }
        prev.unlock();
        throw new IndexOutOfBoundsException("index: " + index);
    }

    /** Returns the number of elements currently in the list. */
    public int size() {
        synchronized (stateLock) {
            return size;
        }
    }

    /** Returns true if the list currently has no elements. */
    public boolean isEmpty() {
        return size() == 0;
    }

    /** Returns the configured capacity. */
    public int capacity() {
        return capacity;
    }
}

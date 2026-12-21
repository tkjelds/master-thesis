/**
 * ConcurrentBoundedList: a thread-safe, bounded, FIFO-capable list built only on
 * intrinsic monitors (synchronized blocks, wait, notifyAll).
 *
 * Concurrency model:
 *  - A single state monitor ('lock') guards only the permission state
 *    (writer flag and reader count). It is held for very short critical
 *    sections and is never held while list data is being read or modified.
 *  - Readers (size, get, contains, toArray) run concurrently with each other.
 *  - Writers (addLast, removeFirst, pollFirst, tryAddLast, remove) are exclusive
 *    with respect to readers and to other writers.
 *  - Each operation checks its precondition and acquires permission atomically
 *    inside a while loop guarded by wait(), so no spurious wakeups or lost
 *    notifications can violate invariants.
 *
 * Blocking / non-blocking policy:
 *  - addLast blocks while the list is full and removeFirst blocks while empty.
 *  - tryAddLast and pollFirst never wait for capacity/emptiness; they return
 *    false / null immediately if the state prevents progress. They still wait
 *    for the brief exclusive-access permission, which is not a capacity wait.
 *  - remove(Object) never waits for capacity/emptiness; it returns false if the
 *    list is empty or the element is absent.
 *  - Null elements are rejected with NullPointerException.
 *
 * Invariants:
 *  - 0 <= count <= capacity.
 *  - The logical list is items[(head + i) % items.length] for 0 <= i < count.
 *  - Elements are never null.
 */
@ConcurrentBoundedList.ThreadSafe
public class ConcurrentBoundedList {
    @interface ThreadSafe {}


    private static final int INITIAL_CAPACITY_LIMIT = 16;

    // Monitor guarding permission state only (writer, readers).
    private final Object lock = new Object();

    private final int capacity;

    // Data fields: mutated only while holding exclusive write permission;
    // read only while holding read or write permission. Access to permission
    // state through 'lock' establishes happens-before ordering for these fields.
    private Object[] items;
    private int head;
    private int count;

    // Permission state, guarded by 'lock'.
    private int readers;
    private boolean writer;

    public ConcurrentBoundedList(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.items = new Object[Math.min(capacity, INITIAL_CAPACITY_LIMIT)];
        this.head = 0;
        this.count = 0;
        this.readers = 0;
        this.writer = false;
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    /**
     * Appends an element at the end, blocking while the list is full.
     */
    public void addLast(Object e) throws InterruptedException {
        checkNotNull(e);
        acquireWrite(true, true);
        try {
            appendUnchecked(e);
        } finally {
            releaseWrite();
        }
    }

    /**
     * Appends an element at the end if there is room; never waits for capacity.
     *
     * @return true if added, false if the list is full.
     */
    public boolean tryAddLast(Object e) {
        checkNotNull(e);
        if (!acquireWriteNonBlocking(true)) {
            return false;
        }
        try {
            appendUnchecked(e);
            return true;
        } finally {
            releaseWrite();
        }
    }

    /**
     * Removes and returns the first element, blocking while the list is empty.
     */
    public Object removeFirst() throws InterruptedException {
        acquireWrite(false, true);
        try {
            return popFirstUnchecked();
        } finally {
            releaseWrite();
        }
    }

    /**
     * Removes and returns the first element, or null if the list is empty.
     * Never waits for elements to become available.
     */
    public Object pollFirst() {
        if (!acquireWriteNonBlocking(false)) {
            return null;
        }
        try {
            return popFirstUnchecked();
        } finally {
            releaseWrite();
        }
    }

    /**
     * Removes the first occurrence of the given element (by equals).
     * Never waits for elements; returns false if absent or list empty.
     */
    public boolean remove(Object o) {
        if (o == null) {
            return false;
        }
        if (!acquireWriteNonBlocking(false)) {
            return false;
        }
        try {
            int idx = indexOfUnchecked(o);
            if (idx < 0) {
                return false;
            }
            removeAtUnchecked(idx);
            return true;
        } finally {
            releaseWrite();
        }
    }

    /**
     * Returns the number of elements at a consistent point in time.
     */
    public int size() {
        acquireRead();
        try {
            return count;
        } finally {
            releaseRead();
        }
    }

    /**
     * Returns the element at the given index.
     *
     * @throws IndexOutOfBoundsException if index is not in [0, size).
     */
    public Object get(int index) {
        acquireRead();
        try {
            if (index < 0 || index >= count) {
                throw new IndexOutOfBoundsException("index: " + index + ", size: " + count);
            }
            return items[(head + index) % items.length];
        } finally {
            releaseRead();
        }
    }

    /**
     * Returns true if the list contains an element equal to o.
     */
    public boolean contains(Object o) {
        if (o == null) {
            return false;
        }
        acquireRead();
        try {
            return indexOfUnchecked(o) >= 0;
        } finally {
            releaseRead();
        }
    }

    /**
     * Returns an atomic snapshot of the current elements in list order.
     */
    public Object[] toArray() {
        acquireRead();
        try {
            Object[] snapshot = new Object[count];
            for (int i = 0; i < count; i++) {
                snapshot[i] = items[(head + i) % items.length];
            }
            return snapshot;
        } finally {
            releaseRead();
        }
    }

    // ------------------------------------------------------------------
    // Permission protocol
    // ------------------------------------------------------------------

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (lock) {
            while (writer) {
                try {
                    lock.wait();
                } catch (InterruptedException ie) {
                    interrupted = true;
                }
            }
            readers++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseRead() {
        synchronized (lock) {
            readers--;
            if (readers == 0) {
                lock.notifyAll();
            }
        }
    }

    /**
     * Acquires exclusive write permission.
     *
     * @param add           true if the operation is an add (blocked when full),
     *                      false if it is a removal (blocked when empty).
     * @param waitCondition true to wait until the capacity/emptiness condition
     *                      allows progress; false to return false instead.
     * @return true if write permission was acquired; false only when
     *         waitCondition is false and the state prevents the operation.
     */
    private boolean acquireWrite(boolean add, boolean waitCondition) throws InterruptedException {
        synchronized (lock) {
            while (true) {
                if (writer || readers > 0) {
                    lock.wait();
                    continue;
                }
                boolean blocked = add ? (count == capacity) : (count == 0);
                if (blocked) {
                    if (waitCondition) {
                        lock.wait();
                        continue;
                    }
                    return false;
                }
                writer = true;
                return true;
            }
        }
    }

    private boolean acquireWriteNonBlocking(boolean add) {
        try {
            return acquireWrite(add, false);
        } catch (InterruptedException ie) {
            // Non-blocking operations report failure and keep the interrupt status.
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void releaseWrite() {
        synchronized (lock) {
            writer = false;
            lock.notifyAll();
        }
    }

    // ------------------------------------------------------------------
    // Internal data operations (caller must hold appropriate permission)
    // ------------------------------------------------------------------

    private void ensureRoom() {
        if (count < items.length || items.length >= capacity) {
            return;
        }
        int newLength = Math.min(capacity, items.length * 2);
        Object[] grown = new Object[newLength];
        for (int i = 0; i < count; i++) {
            grown[i] = items[(head + i) % items.length];
        }
        items = grown;
        head = 0;
    }

    private void appendUnchecked(Object e) {
        ensureRoom();
        items[(head + count) % items.length] = e;
        count++;
    }

    private Object popFirstUnchecked() {
        Object value = items[head];
        items[head] = null;
        head = (head + 1) % items.length;
        count--;
        return value;
    }

    private int indexOfUnchecked(Object o) {
        for (int i = 0; i < count; i++) {
            if (o.equals(items[(head + i) % items.length])) {
                return i;
            }
        }
        return -1;
    }

    private void removeAtUnchecked(int index) {
        int len = items.length;
        for (int j = index; j < count - 1; j++) {
            items[(head + j) % len] = items[(head + j + 1) % len];
        }
        items[(head + count - 1) % len] = null;
        count--;
    }

    private static void checkNotNull(Object e) {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
    }
}

/**
 * A bounded, thread-safe, double-ended queue (deque).
 *
 * Policy:
 *  - Capacity is fixed at construction. Capacity must be positive.
 *  - putFirst/putLast block while the deque is full.
 *  - takeFirst/takeLast block while the deque is empty.
 *  - offerFirst/offerLast never block: they return false if the deque is full.
 *  - pollFirst/pollLast never block: they return null if the deque is empty.
 *  - null elements are rejected with NullPointerException.
 *  - Blocking methods throw InterruptedException if interrupted while waiting
 *    for space or an element; no element is lost or duplicated in that case.
 *
 * Concurrency design:
 *  - frontLock guards the head index and all front-end slot transfers.
 *  - backLock guards the tail index and all back-end slot transfers.
 *  - stateLock guards the reservation counters (free, available), the
 *    per-slot ready flags, and is used for all wait/notifyAll signalling.
 *  - Lock ordering is always end-lock before stateLock, and no thread waits
 *    on stateLock while holding stateLock nested inside another end lock
 *    other than its own end lock, which keeps the lock graph acyclic.
 *  - Front and back operations on a non-trivial deque proceed in parallel.
 */
@ConcurrentDeque.ThreadSafe
public final class ConcurrentDeque<E> {
    @interface ThreadSafe {}


    private final int capacity;
    private final Object[] items;
    private final boolean[] ready;

    private final Object frontLock = new Object();
    private final Object backLock = new Object();
    private final Object stateLock = new Object();

    // Guarded by frontLock: index of the first element slot.
    private int head;
    // Guarded by backLock: index one past the last element slot.
    private int tail;
    // Guarded by stateLock: number of slots not reserved by any insertion.
    private int free;
    // Guarded by stateLock: number of published elements not yet claimed by a removal.
    private int available;

    public ConcurrentDeque(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.items = new Object[capacity];
        this.ready = new boolean[capacity];
        this.head = 0;
        this.tail = 0;
        this.free = capacity;
        this.available = 0;
    }

    // ---------------------------------------------------------------- inserts

    public void putFirst(E e) throws InterruptedException {
        insert(e, true, true);
    }

    public void putLast(E e) throws InterruptedException {
        insert(e, false, true);
    }

    public boolean offerFirst(E e) {
        return insertNonBlocking(e, true);
    }

    public boolean offerLast(E e) {
        return insertNonBlocking(e, false);
    }

    // ---------------------------------------------------------------- removes

    public E takeFirst() throws InterruptedException {
        return remove(true, true);
    }

    public E takeLast() throws InterruptedException {
        return remove(false, true);
    }

    public E pollFirst() {
        return removeNonBlocking(true);
    }

    public E pollLast() {
        return removeNonBlocking(false);
    }

    // ---------------------------------------------------------------- queries

    public int size() {
        synchronized (stateLock) {
            return available;
        }
    }

    public boolean isEmpty() {
        synchronized (stateLock) {
            return available == 0;
        }
    }

    public int capacity() {
        return capacity;
    }

    // ---------------------------------------------------------------- internals

    private boolean insertNonBlocking(E e, boolean front) {
        try {
            return insert(e, front, false);
        } catch (InterruptedException ie) {
            // Unreachable in non-blocking mode (no wait is performed); restore flag defensively.
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private E removeNonBlocking(boolean front) {
        try {
            return remove(front, false);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /**
     * Reserves a slot, places the element at the appropriate end, and publishes it.
     * Returns false only when block is false and the deque is full.
     */
    private boolean insert(E e, boolean front, boolean block) throws InterruptedException {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }

        // Phase 1: reserve capacity.
        synchronized (stateLock) {
            while (free == 0) {
                if (!block) {
                    return false;
                }
                stateLock.wait();
            }
            free--;
        }

        // Phase 2: allocate a slot at the chosen end and publish the element.
        if (front) {
            synchronized (frontLock) {
                head = (head - 1 + capacity) % capacity;
                int idx = head;
                synchronized (stateLock) {
                    items[idx] = e;
                    ready[idx] = true;
                    available++;
                    stateLock.notifyAll();
                }
            }
        } else {
            synchronized (backLock) {
                int idx = tail;
                tail = (tail + 1) % capacity;
                synchronized (stateLock) {
                    items[idx] = e;
                    ready[idx] = true;
                    available++;
                    stateLock.notifyAll();
                }
            }
        }
        return true;
    }

    /**
     * Claims an element, then removes the element at the requested end once its
     * publication is complete. Returns null only when block is false and the deque is empty.
     */
    private E remove(boolean front, boolean block) throws InterruptedException {
        // Phase 1: claim an available element (blocking here is interruptible,
        // and nothing has been modified yet if we are interrupted).
        synchronized (stateLock) {
            while (available == 0) {
                if (!block) {
                    return null;
                }
                stateLock.wait();
            }
            available--;
        }

        // Phase 2: remove the element at the end. The end lock is held until the
        // slot is cleared and the index is moved, so no push can reuse the slot early.
        boolean interrupted = false;
        E result;
        if (front) {
            synchronized (frontLock) {
                int idx = head;
                result = takeSlot(idx, true);
                // takeSlot waits for publication; track interruption via field-free protocol below.
                head = (idx + 1) % capacity;
                synchronized (stateLock) {
                    free++;
                    stateLock.notifyAll();
                }
            }
        } else {
            synchronized (backLock) {
                int idx = (tail - 1 + capacity) % capacity;
                result = takeSlot(idx, true);
                tail = idx;
                synchronized (stateLock) {
                    free++;
                    stateLock.notifyAll();
                }
            }
        }
        if (Thread.interrupted()) {
            interrupted = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        return result;
    }

    /**
     * Waits (uninterruptibly, since the element has already been claimed) until the
     * slot at idx is published, then reads and clears it.
     */
    private E takeSlot(int idx, boolean unused) {
        boolean wasInterrupted = false;
        E value;
        synchronized (stateLock) {
            while (!ready[idx]) {
                try {
                    stateLock.wait();
                } catch (InterruptedException ie) {
                    wasInterrupted = true;
                }
            }
            value = unchecked(items[idx]);
            items[idx] = null;
            ready[idx] = false;
        }
        if (wasInterrupted) {
            Thread.currentThread().interrupt();
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private static <T> T unchecked(Object o) {
        return (T) o;
    }
}

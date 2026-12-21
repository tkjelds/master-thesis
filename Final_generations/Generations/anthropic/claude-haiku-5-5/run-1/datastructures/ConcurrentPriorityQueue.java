@ConcurrentPriorityQueue.ThreadSafe
public final class ConcurrentPriorityQueue<T extends Comparable<? super T>> {
    @interface ThreadSafe {}


    private static final long EMPTY_TAG = 0L;
    private static final long AVAILABLE_TAG = -1L;
    private static final int ROOT = 1;

    private final int capacity;
    private final Object[] keys;
    private final long[] tags;
    private final Object[] nodeLocks;
    private final Object heapLock = new Object();

    // Guarded by heapLock.
    private int last;
    private long ticketCounter;
    private boolean rootBusy;

    public ConcurrentPriorityQueue(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.keys = new Object[capacity + 1];
        this.tags = new long[capacity + 1];
        this.nodeLocks = new Object[capacity + 1];
        for (int i = 1; i <= capacity; i++) {
            nodeLocks[i] = new Object();
        }
    }

    /**
     * Inserts an element, blocking while the queue is full.
     */
    public void put(T item) throws InterruptedException {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        int idx;
        long pid;
        synchronized (heapLock) {
            while (last == capacity) {
                heapLock.wait();
            }
            idx = ++last;
            pid = ++ticketCounter;
            synchronized (nodeLocks[idx]) {
                keys[idx] = item;
                tags[idx] = pid;
            }
            heapLock.notifyAll();
        }
        siftUp(idx, pid);
    }

    /**
     * Inserts an element without blocking. Returns false if the queue is full.
     */
    public boolean offer(T item) {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        int idx;
        long pid;
        synchronized (heapLock) {
            if (last == capacity) {
                return false;
            }
            idx = ++last;
            pid = ++ticketCounter;
            synchronized (nodeLocks[idx]) {
                keys[idx] = item;
                tags[idx] = pid;
            }
            heapLock.notifyAll();
        }
        siftUp(idx, pid);
        return true;
    }

    /**
     * Removes and returns the minimum element, blocking while the queue is empty.
     */
    public T take() throws InterruptedException {
        return removeMin(true);
    }

    /**
     * Removes and returns the minimum element, or null if the queue is empty.
     * Never waits for emptiness; it may wait only for a short internal root
     * update in progress by another removal.
     */
    public T poll() {
        boolean interrupted = false;
        while (true) {
            try {
                T result = removeMin(false);
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
                return result;
            } catch (InterruptedException e) {
                // No state was modified before the wait, so simply retry.
                interrupted = true;
            }
        }
    }

    /**
     * Returns the minimum element without removing it, or null if empty.
     */
    @SuppressWarnings("unchecked")
    public T peek() {
        boolean interrupted = false;
        Object value = null;
        synchronized (heapLock) {
            while (rootBusy) {
                try {
                    heapLock.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (last > 0) {
                synchronized (nodeLocks[ROOT]) {
                    value = keys[ROOT];
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        return (T) value;
    }

    public int size() {
        synchronized (heapLock) {
            return last;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public int capacity() {
        return capacity;
    }

    @SuppressWarnings("unchecked")
    private T removeMin(boolean blocking) throws InterruptedException {
        Object result = null;
        Object moved = null;
        synchronized (heapLock) {
            while (rootBusy || last == 0) {
                if (!blocking && last == 0) {
                    return null;
                }
                heapLock.wait();
            }
            int bottom = last;
            last = bottom - 1;
            synchronized (nodeLocks[ROOT]) {
                if (bottom == ROOT) {
                    // The removed element was the only one in the heap.
                    result = keys[ROOT];
                    keys[ROOT] = null;
                    tags[ROOT] = EMPTY_TAG;
                    heapLock.notifyAll();
                    return (T) result;
                }
                synchronized (nodeLocks[bottom]) {
                    moved = keys[bottom];
                    keys[bottom] = null;
                    tags[bottom] = EMPTY_TAG;
                }
                result = keys[ROOT];
                keys[ROOT] = moved;
                tags[ROOT] = AVAILABLE_TAG;
            }
            rootBusy = true;
            heapLock.notifyAll();
        }

        try {
            siftDown(ROOT);
        } finally {
            synchronized (heapLock) {
                rootBusy = false;
                heapLock.notifyAll();
            }
        }
        return (T) result;
    }

    /**
     * Moves the in-flight item identified by pid up toward the root.
     * Uses parent-then-child locking, always releasing locks before retrying.
     */
    private void siftUp(int start, long pid) {
        int idx = start;
        while (idx > ROOT) {
            int parent = idx >>> 1;
            boolean finished = false;
            int before = idx;
            synchronized (nodeLocks[parent]) {
                synchronized (nodeLocks[idx]) {
                    if (tags[parent] == AVAILABLE_TAG && tags[idx] == pid) {
                        if (compare(keys[idx], keys[parent]) < 0) {
                            Object k = keys[idx];
                            keys[idx] = keys[parent];
                            keys[parent] = k;
                            tags[idx] = AVAILABLE_TAG;
                            tags[parent] = pid;
                            idx = parent;
                        } else {
                            tags[idx] = AVAILABLE_TAG;
                            finished = true;
                        }
                    } else if (tags[idx] != pid) {
                        // Our item was moved up or consumed by a removal.
                        idx = parent;
                    }
                }
            }
            if (finished) {
                return;
            }
            if (idx == before) {
                // Parent is busy with another operation; yield and retry.
                Thread.yield();
            }
        }
        synchronized (nodeLocks[ROOT]) {
            if (tags[ROOT] == pid) {
                tags[ROOT] = AVAILABLE_TAG;
            }
        }
    }

    /**
     * Sifts the element at node i down the heap. The caller must ensure
     * exclusive access to the root (via rootBusy).
     */
    private void siftDown(int i) {
        synchronized (nodeLocks[i]) {
            int l = i << 1;
            if (l > capacity) {
                return;
            }
            int r = l + 1;
            synchronized (nodeLocks[l]) {
                if (r <= capacity) {
                    synchronized (nodeLocks[r]) {
                        descend(i, l, r);
                    }
                } else {
                    descend(i, l, 0);
                }
            }
        }
    }

    /**
     * Called while holding the monitors of i, l and (if r != 0) r.
     */
    private void descend(int i, int l, int r) {
        boolean lOk = tags[l] != EMPTY_TAG;
        boolean rOk = r != 0 && tags[r] != EMPTY_TAG;
        if (!lOk && !rOk) {
            return;
        }
        int c;
        if (!rOk) {
            c = l;
        } else if (!lOk) {
            c = r;
        } else {
            c = compare(keys[r], keys[l]) < 0 ? r : l;
        }
        if (compare(keys[c], keys[i]) < 0) {
            Object k = keys[i];
            keys[i] = keys[c];
            keys[c] = k;
            long t = tags[i];
            tags[i] = tags[c];
            tags[c] = t;
            siftDown(c);
        }
    }

    @SuppressWarnings("unchecked")
    private static int compare(Object a, Object b) {
        return ((Comparable<Object>) a).compareTo(b);
    }
}

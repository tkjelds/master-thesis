@ConcurrentSkipListSet.ThreadSafe
public final class ConcurrentSkipListSet<T extends Comparable<? super T>> {
    @interface ThreadSafe {}


    private static final int MAX_LEVEL = 24;

    private static final class Node<E> {
        final E key;
        final int sentinel;   // -1 = head, 1 = tail, 0 = regular node
        final int topLayer;
        private final Node<E>[] next;

        volatile boolean marked;
        volatile boolean fullyLinked;
        volatile boolean unlinked;

        // Guarded by this node's monitor.
        private boolean locked;

        @SuppressWarnings("unchecked")
        Node(E key, int sentinel, int topLayer) {
            this.key = key;
            this.sentinel = sentinel;
            this.topLayer = topLayer;
            this.next = (Node<E>[]) new Node<?>[topLayer + 1];
        }

        Node<E> getNext(int level) {
            synchronized (this) {
                return next[level];
            }
        }

        void setNext(int level, Node<E> n) {
            synchronized (this) {
                next[level] = n;
            }
        }

        // Acquires the logical per-node lock (not reentrant).
        void lock() {
            boolean interrupted = false;
            synchronized (this) {
                while (locked) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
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

        void awaitFullyLinked() {
            boolean interrupted = false;
            synchronized (this) {
                while (!fullyLinked) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void awaitUnlinked() {
            boolean interrupted = false;
            synchronized (this) {
                while (!unlinked) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void markFullyLinked() {
            synchronized (this) {
                fullyLinked = true;
                notifyAll();
            }
        }

        void markUnlinked() {
            synchronized (this) {
                unlinked = true;
                notifyAll();
            }
        }
    }

    private final Node<T> head;
    private final Node<T> tail;
    private final Object sizeLock = new Object();
    private int count; // guarded by sizeLock

    /**
     * Thread-safe ordered set backed by a lazy skip list with fine-grained,
     * per-node locking.
     *
     * Policy:
     *  - null elements are rejected with NullPointerException.
     *  - add/remove/contains never fail due to capacity; the set is unbounded.
     *  - contains is non-blocking (reads only, no node locks held for long).
     *  - add of an element already present, or remove of an absent element,
     *    returns false without changing the set.
     *  - Operations wait (via wait/notifyAll, guarded by while loops) only
     *    when they must wait for a concurrent insertion to finish linking or
     *    a concurrent removal to finish unlinking the same key, or briefly
     *    for a node lock held by another operation.
     *  - Waits are not interruptible; interrupt status is restored on return.
     *  - size() returns the count maintained under a dedicated lock.
     */
    public ConcurrentSkipListSet() {
        tail = new Node<T>(null, 1, MAX_LEVEL - 1);
        head = new Node<T>(null, -1, MAX_LEVEL - 1);
        for (int level = 0; level < MAX_LEVEL; level++) {
            head.setNext(level, tail);
        }
        head.markFullyLinked();
        tail.markFullyLinked();
    }

    public boolean add(T key) {
        checkKey(key);
        int topLayer = randomLevel();
        @SuppressWarnings("unchecked")
        Node<T>[] preds = (Node<T>[]) new Node<?>[MAX_LEVEL];
        @SuppressWarnings("unchecked")
        Node<T>[] succs = (Node<T>[]) new Node<?>[MAX_LEVEL];

        while (true) {
            int lFound = find(key, preds, succs);
            if (lFound != -1) {
                Node<T> found = succs[lFound];
                if (!found.marked) {
                    found.awaitFullyLinked();
                    return false;
                }
                // Key is being removed; wait until it is unlinked, then retry.
                found.awaitUnlinked();
                continue;
            }

            boolean done = false;
            int highestLocked = -1;
            Node<T> prevPred = null;
            try {
                boolean valid = true;
                for (int level = 0; level <= topLayer; level++) {
                    Node<T> pred = preds[level];
                    Node<T> succ = succs[level];
                    if (pred != prevPred) {
                        pred.lock();
                        highestLocked = level;
                        prevPred = pred;
                    }
                    valid = !pred.marked && !succ.marked && pred.getNext(level) == succ;
                    if (!valid) {
                        break;
                    }
                }
                if (!valid) {
                    continue;
                }

                Node<T> node = new Node<T>(key, 0, topLayer);
                for (int level = 0; level <= topLayer; level++) {
                    node.setNext(level, succs[level]);
                }
                for (int level = 0; level <= topLayer; level++) {
                    preds[level].setNext(level, node);
                }
                synchronized (sizeLock) {
                    count++;
                }
                node.markFullyLinked();
                done = true;
            } finally {
                unlockPreds(preds, highestLocked);
            }
            if (done) {
                return true;
            }
        }
    }

    public boolean remove(T key) {
        checkKey(key);
        @SuppressWarnings("unchecked")
        Node<T>[] preds = (Node<T>[]) new Node<?>[MAX_LEVEL];
        @SuppressWarnings("unchecked")
        Node<T>[] succs = (Node<T>[]) new Node<?>[MAX_LEVEL];

        Node<T> victim = null;
        boolean victimLocked = false;
        boolean isMarked = false;
        int topLayer = -1;
        try {
            while (true) {
                int lFound = find(key, preds, succs);
                if (!isMarked) {
                    if (lFound == -1) {
                        return false;
                    }
                    victim = succs[lFound];
                    if (!(victim.fullyLinked && victim.topLayer == lFound && !victim.marked)) {
                        return false;
                    }
                    victim.lock();
                    victimLocked = true;
                    if (victim.marked) {
                        return false;
                    }
                    victim.marked = true;
                    isMarked = true;
                    topLayer = victim.topLayer;
                }

                int highestLocked = -1;
                Node<T> prevPred = null;
                try {
                    boolean valid = true;
                    for (int level = 0; level <= topLayer; level++) {
                        Node<T> pred = preds[level];
                        if (pred != prevPred) {
                            pred.lock();
                            highestLocked = level;
                            prevPred = pred;
                        }
                        valid = !pred.marked && pred.getNext(level) == victim;
                        if (!valid) {
                            break;
                        }
                    }
                    if (!valid) {
                        continue;
                    }

                    for (int level = topLayer; level >= 0; level--) {
                        preds[level].setNext(level, victim.getNext(level));
                    }
                    synchronized (sizeLock) {
                        count--;
                    }
                    victim.markUnlinked();
                    return true;
                } finally {
                    unlockPreds(preds, highestLocked);
                }
            }
        } finally {
            if (victimLocked) {
                victim.unlock();
            }
        }
    }

    public boolean contains(T key) {
        checkKey(key);
        @SuppressWarnings("unchecked")
        Node<T>[] preds = (Node<T>[]) new Node<?>[MAX_LEVEL];
        @SuppressWarnings("unchecked")
        Node<T>[] succs = (Node<T>[]) new Node<?>[MAX_LEVEL];
        int lFound = find(key, preds, succs);
        if (lFound == -1) {
            return false;
        }
        Node<T> found = succs[lFound];
        return found.fullyLinked && !found.marked;
    }

    public int size() {
        synchronized (sizeLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    // Lock-free traversal; fills preds/succs per level and returns the
    // highest level at which the key was found, or -1 if absent.
    private int find(T key, Node<T>[] preds, Node<T>[] succs) {
        int lFound = -1;
        Node<T> pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<T> curr = pred.getNext(level);
            while (compareNode(curr, key) < 0) {
                pred = curr;
                curr = pred.getNext(level);
            }
            if (lFound == -1 && compareNode(curr, key) == 0) {
                lFound = level;
            }
            preds[level] = pred;
            succs[level] = curr;
        }
        return lFound;
    }

    private int compareNode(Node<T> n, T key) {
        if (n.sentinel < 0) {
            return -1;
        }
        if (n.sentinel > 0) {
            return 1;
        }
        return n.key.compareTo(key);
    }

    private static <E> void unlockPreds(Node<E>[] preds, int highest) {
        Node<E> prev = null;
        for (int level = 0; level <= highest; level++) {
            if (preds[level] != prev) {
                preds[level].unlock();
                prev = preds[level];
            }
        }
    }

    private static int randomLevel() {
        int level = 0;
        while (level < MAX_LEVEL - 1 && Math.random() < 0.5) {
            level++;
        }
        return level;
    }

    private static void checkKey(Object key) {
        if (key == null) {
            throw new NullPointerException("null elements are not permitted");
        }
    }
}

@SkipListSet.ThreadSafe
public class SkipListSet<T extends Comparable<? super T>> {
    @interface ThreadSafe {}


    private static final int MAX_LEVEL = 32;

    private final Node<T> head;

    // Guards only the element counter. The counter is updated at the
    // linearization points of add/remove, outside any node-lock hierarchy
    // except as the final step of the operation, so it never serializes
    // traversals or structural updates.
    private final Object countLock = new Object();
    private int count; // guarded by countLock

    public SkipListSet() {
        head = new Node<T>(null, MAX_LEVEL - 1);
        head.fullyLinked = true;
    }

    // Policy: the set is unbounded, so add/remove/contains never block because
    // of capacity or emptiness. Null elements are rejected with
    // NullPointerException. The only waiting is short, internal, and indefinite
    // only in the sense of waiting for another thread to finish a node
    // insertion/removal it is already performing (guarded wait/notifyAll).

    public boolean add(T value) {
        if (value == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        int top = randomTopLevel();
        Node<T>[] preds = newNodeArray();
        Node<T>[] succs = newNodeArray();

        while (true) {
            int lFound = find(value, preds, succs);
            if (lFound != -1) {
                Node<T> found = succs[lFound];
                if (!found.marked) {
                    // Element present; wait until its insertion completes so the
                    // answer is linearizable, then report duplicate.
                    found.awaitFullyLinked();
                    return false;
                }
                // Element is being removed; wait until it is unlinked and retry.
                found.awaitUnlinked();
                continue;
            }

            int highest = lockPreds(preds, top);
            boolean valid = true;
            for (int l = 0; l <= top && valid; l++) {
                Node<T> pred = preds[l];
                Node<T> succ = succs[l];
                valid = !pred.marked
                        && (succ == null || !succ.marked)
                        && pred.next[l].node == succ;
            }

            if (valid) {
                Node<T> node = new Node<T>(value, top);
                for (int l = 0; l <= top; l++) {
                    node.next[l].node = succs[l];
                }
                for (int l = 0; l <= top; l++) {
                    preds[l].next[l].node = node;
                }
                node.markFullyLinked();
                unlockPreds(preds, highest);
                incrementCount();
                return true;
            }

            unlockPreds(preds, highest);
        }
    }

    public boolean remove(T value) {
        if (value == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        boolean isMarked = false;
        int top = -1;
        Node<T> victim = null;
        Node<T>[] preds = newNodeArray();
        Node<T>[] succs = newNodeArray();

        while (true) {
            int lFound = find(value, preds, succs);

            if (!isMarked) {
                if (lFound == -1) {
                    return false;
                }
                Node<T> candidate = succs[lFound];
                if (!candidate.fullyLinked
                        || candidate.topLevel != lFound
                        || candidate.marked) {
                    return false;
                }
                victim = candidate;
                top = victim.topLevel;
                victim.lock();
                if (victim.marked) {
                    victim.unlock();
                    return false;
                }
                victim.marked = true; // linearization point
                isMarked = true;
                decrementCount();
            }

            int highest = lockPreds(preds, top);
            boolean valid = true;
            for (int l = 0; l <= top && valid; l++) {
                Node<T> pred = preds[l];
                valid = !pred.marked && pred.next[l].node == victim;
            }

            if (valid) {
                for (int l = top; l >= 0; l--) {
                    preds[l].next[l].node = victim.next[l].node;
                }
                unlockPreds(preds, highest);
                victim.markUnlinked();
                victim.unlock();
                return true;
            }

            unlockPreds(preds, highest);
        }
    }

    public boolean contains(T value) {
        if (value == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Node<T>[] preds = newNodeArray();
        Node<T>[] succs = newNodeArray();
        int lFound = find(value, preds, succs);
        if (lFound == -1) {
            return false;
        }
        Node<T> n = succs[lFound];
        return n.fullyLinked && !n.marked;
    }

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    // ---------------------------------------------------------------------
    // Internal helpers
    // ---------------------------------------------------------------------

    /**
     * Lock-free search. Fills preds/succs for every level and returns the
     * highest level at which the value was found, or -1 if absent.
     */
    private int find(T value, Node<T>[] preds, Node<T>[] succs) {
        int lFound = -1;
        Node<T> pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<T> curr = pred.next[level].node;
            while (curr != null && curr.value.compareTo(value) < 0) {
                pred = curr;
                curr = pred.next[level].node;
            }
            if (lFound == -1 && curr != null && curr.value.compareTo(value) == 0) {
                lFound = level;
            }
            preds[level] = pred;
            succs[level] = curr;
        }
        return lFound;
    }

    /**
     * Locks the distinct predecessors for levels 0..top in bottom-up order.
     * Returns the highest level whose predecessor was locked (or -1).
     */
    private int lockPreds(Node<T>[] preds, int top) {
        int highest = -1;
        Node<T> prev = null;
        for (int l = 0; l <= top; l++) {
            Node<T> pred = preds[l];
            if (pred != prev) {
                pred.lock();
                highest = l;
                prev = pred;
            }
        }
        return highest;
    }

    private void unlockPreds(Node<T>[] preds, int highest) {
        Node<T> prev = null;
        for (int l = 0; l <= highest; l++) {
            Node<T> pred = preds[l];
            if (pred != prev) {
                pred.unlock();
                prev = pred;
            }
        }
    }

    private void incrementCount() {
        synchronized (countLock) {
            count++;
        }
    }

    private void decrementCount() {
        synchronized (countLock) {
            count--;
        }
    }

    private static int randomTopLevel() {
        int top = 0;
        while (top < MAX_LEVEL - 1 && Math.random() < 0.5) {
            top++;
        }
        return top;
    }

    @SuppressWarnings("unchecked")
    private static <E> Node<E>[] newNodeArrayStatic(int n) {
        return (Node<E>[]) new Node[n];
    }

    private Node<T>[] newNodeArray() {
        return newNodeArrayStatic(MAX_LEVEL);
    }

    // ---------------------------------------------------------------------
    // Node types
    // ---------------------------------------------------------------------

    /** A volatile link cell so that lock-free readers see up-to-date pointers. */
    private static final class Ref<E> {
        volatile Node<E> node;
    }

    private static final class Node<E> {
        final E value;
        final int topLevel;
        final Ref<E>[] next;

        volatile boolean marked;
        volatile boolean fullyLinked;
        volatile boolean unlinked;

        // Lock state; guarded by this object's monitor.
        private boolean locked;

        @SuppressWarnings("unchecked")
        Node(E value, int topLevel) {
            this.value = value;
            this.topLevel = topLevel;
            this.next = (Ref<E>[]) new Ref[topLevel + 1];
            for (int i = 0; i <= topLevel; i++) {
                this.next[i] = new Ref<E>();
            }
        }

        void lock() {
            synchronized (this) {
                boolean interrupted = false;
                while (locked) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                locked = true;
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        void unlock() {
            synchronized (this) {
                locked = false;
                notifyAll();
            }
        }

        void markFullyLinked() {
            synchronized (this) {
                fullyLinked = true;
                notifyAll();
            }
        }

        void awaitFullyLinked() {
            synchronized (this) {
                boolean interrupted = false;
                while (!fullyLinked) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        void markUnlinked() {
            synchronized (this) {
                unlinked = true;
                notifyAll();
            }
        }

        void awaitUnlinked() {
            synchronized (this) {
                boolean interrupted = false;
                while (!unlinked) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }
}

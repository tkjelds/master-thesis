import java.lang.Comparable;

/**
 * A concurrent skip-list based set using the "lazy skip list" algorithm
 * with fine-grained per-node intrinsic locks (synchronized blocks).
 *
 * - contains() is wait-free of locks (no monitor acquired).
 * - add() / remove() lock only the nodes involved (predecessors and the victim).
 * - Operations are linearizable. size() and toArray() are weakly consistent.
 *
 * Policy: add() returns false if the element is already present; remove()
 * returns false if the element is absent. Nothing blocks indefinitely except a
 * brief wait for a concurrent insertion of the same key to become fully linked.
 */
@ConcurrentSkipListSet.ThreadSafe
public class ConcurrentSkipListSet<T extends Comparable<T>> {
    @interface ThreadSafe {}


    private static final int MAX_LEVEL = 16;

    private static final class Ref<T extends Comparable<T>> {
        volatile Node<T> n;
    }

    private static final class Node<T extends Comparable<T>> {
        final T key;
        final boolean isHead;
        final boolean isTail;
        final int topLevel;
        final Ref<T>[] next;
        volatile boolean marked;
        volatile boolean fullyLinked;

        @SuppressWarnings("unchecked")
        Node(T key, boolean isHead, boolean isTail, int topLevel) {
            this.key = key;
            this.isHead = isHead;
            this.isTail = isTail;
            this.topLevel = topLevel;
            this.next = (Ref<T>[]) new Ref[topLevel + 1];
            for (int i = 0; i <= topLevel; i++) {
                next[i] = new Ref<T>();
            }
        }

        // Compare this node's key against k: negative if node < k.
        int compareToKey(T k) {
            if (isHead) return -1;
            if (isTail) return 1;
            return key.compareTo(k);
        }
    }

    private final Node<T> head;
    private final Node<T> tail;

    public ConcurrentSkipListSet() {
        head = new Node<T>(null, true, false, MAX_LEVEL - 1);
        tail = new Node<T>(null, false, true, MAX_LEVEL - 1);
        for (int i = 0; i < MAX_LEVEL; i++) {
            head.next[i].n = tail;
        }
        head.fullyLinked = true;
        tail.fullyLinked = true;
    }

    // Stateless pseudo-random level generator (no shared mutable state).
    private static int randomLevel() {
        long z = System.nanoTime() + Thread.currentThread().getId() * 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z = z ^ (z >>> 31);
        int level = 0;
        while (level < MAX_LEVEL - 1 && (z & 1L) == 1L) {
            level++;
            z >>>= 1;
        }
        return level;
    }

    private int find(T key, Node<T>[] preds, Node<T>[] succs) {
        int lFound = -1;
        Node<T> pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<T> curr = pred.next[level].n;
            while (curr.compareToKey(key) < 0) {
                pred = curr;
                curr = pred.next[level].n;
            }
            if (lFound == -1 && curr.compareToKey(key) == 0) {
                lFound = level;
            }
            preds[level] = pred;
            succs[level] = curr;
        }
        return lFound;
    }

    // Locks preds[level..top] recursively (ascending levels), validates, and applies the action.
    private boolean lockValidateApply(int level, int top, Node<T>[] preds, Node<T>[] succs,
                                      Node<T> node, boolean adding) {
        if (level > top) {
            if (adding) {
                for (int i = 0; i <= top; i++) {
                    node.next[i].n = succs[i];
                }
                for (int i = 0; i <= top; i++) {
                    preds[i].next[i].n = node;
                }
                synchronized (node) {
                    node.fullyLinked = true;
                    node.notifyAll();
                }
            } else {
                for (int i = top; i >= 0; i--) {
                    preds[i].next[i].n = node.next[i].n;
                }
            }
            return true;
        }
        Node<T> p = preds[level];
        synchronized (p) {
            boolean valid;
            if (adding) {
                valid = !p.marked && !succs[level].marked && p.next[level].n == succs[level];
            } else {
                valid = !p.marked && p.next[level].n == node;
            }
            if (!valid) return false;
            return lockValidateApply(level + 1, top, preds, succs, node, adding);
        }
    }

    @SuppressWarnings("unchecked")
    public boolean add(T key) {
        if (key == null) throw new NullPointerException();
        int top = randomLevel();
        Node<T>[] preds = (Node<T>[]) new Node[MAX_LEVEL];
        Node<T>[] succs = (Node<T>[]) new Node[MAX_LEVEL];
        while (true) {
            int lFound = find(key, preds, succs);
            if (lFound != -1) {
                Node<T> found = succs[lFound];
                if (!found.marked) {
                    synchronized (found) {
                        while (!found.fullyLinked) {
                            try {
                                found.wait();
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                // Insertion is imminent; keep waiting is unsafe if interrupted
                                // repeatedly, so report presence (node is being inserted).
                                return false;
                            }
                        }
                    }
                    if (!found.marked) return false;
                }
                continue; // being removed; retry
            }
            Node<T> newNode = new Node<T>(key, false, false, top);
            if (lockValidateApply(0, top, preds, succs, newNode, true)) {
                return true;
            }
        }
    }

    @SuppressWarnings("unchecked")
    public boolean remove(T key) {
        if (key == null) throw new NullPointerException();
        Node<T>[] preds = (Node<T>[]) new Node[MAX_LEVEL];
        Node<T>[] succs = (Node<T>[]) new Node[MAX_LEVEL];
        int lFound = find(key, preds, succs);
        if (lFound == -1) return false;
        Node<T> victim = succs[lFound];
        if (!(victim.fullyLinked && victim.topLevel == lFound && !victim.marked)) {
            return false;
        }
        int top = victim.topLevel;
        synchronized (victim) {
            if (victim.marked) return false;
            victim.marked = true; // linearization point of removal
            while (true) {
                find(key, preds, succs);
                if (lockValidateApply(0, top, preds, succs, victim, false)) {
                    return true;
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    public boolean contains(T key) {
        if (key == null) throw new NullPointerException();
        Node<T>[] preds = (Node<T>[]) new Node[MAX_LEVEL];
        Node<T>[] succs = (Node<T>[]) new Node[MAX_LEVEL];
        int lFound = find(key, preds, succs);
        return lFound != -1 && succs[lFound].fullyLinked && !succs[lFound].marked;
    }

    // Weakly consistent size.
    public int size() {
        int count = 0;
        Node<T> curr = head.next[0].n;
        while (!curr.isTail) {
            if (curr.fullyLinked && !curr.marked) count++;
            curr = curr.next[0].n;
        }
        return count;
    }

    public boolean isEmpty() {
        Node<T> curr = head.next[0].n;
        while (!curr.isTail) {
            if (curr.fullyLinked && !curr.marked) return false;
            curr = curr.next[0].n;
        }
        return true;
    }

    // Weakly consistent, sorted snapshot of elements.
    public Object[] toArray() {
        int cap = 16;
        Object[] arr = new Object[cap];
        int n = 0;
        Node<T> curr = head.next[0].n;
        while (!curr.isTail) {
            if (curr.fullyLinked && !curr.marked) {
                if (n == cap) {
                    cap *= 2;
                    Object[] bigger = new Object[cap];
                    for (int i = 0; i < n; i++) bigger[i] = arr[i];
                    arr = bigger;
                }
                arr[n++] = curr.key;
            }
            curr = curr.next[0].n;
        }
        Object[] result = new Object[n];
        for (int i = 0; i < n; i++) result[i] = arr[i];
        return result;
    }
}

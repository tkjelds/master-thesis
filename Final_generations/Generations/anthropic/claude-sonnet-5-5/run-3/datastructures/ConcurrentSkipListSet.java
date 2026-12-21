import java.lang.*;

@ConcurrentSkipListSet.ThreadSafe
public class ConcurrentSkipListSet<T extends Comparable<T>> {
    @interface ThreadSafe {}


    private static final int MAX_LEVEL = 16;

    private static final class Ref<T extends Comparable<T>> {
        volatile Node<T> node;
        Ref(Node<T> n) { node = n; }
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
        Node(T key, boolean head, boolean tail, int topLevel) {
            this.key = key;
            this.isHead = head;
            this.isTail = tail;
            this.topLevel = topLevel;
            this.next = (Ref<T>[]) new Ref[topLevel + 1];
            for (int i = 0; i <= topLevel; i++) {
                next[i] = new Ref<T>(null);
            }
        }
    }

    private final Node<T> head;
    private final Node<T> tail;

    public ConcurrentSkipListSet() {
        head = new Node<T>(null, true, false, MAX_LEVEL - 1);
        tail = new Node<T>(null, false, true, MAX_LEVEL - 1);
        for (int i = 0; i < MAX_LEVEL; i++) {
            head.next[i].node = tail;
        }
        head.fullyLinked = true;
        tail.fullyLinked = true;
    }

    private static int randomLevel() {
        int level = 0;
        while (level < MAX_LEVEL - 1 && Math.random() < 0.5) {
            level++;
        }
        return level;
    }

    private boolean less(Node<T> n, T key) {
        if (n.isHead) return true;
        if (n.isTail) return false;
        return n.key.compareTo(key) < 0;
    }

    private boolean equalKey(Node<T> n, T key) {
        if (n.isHead || n.isTail) return false;
        return n.key.compareTo(key) == 0;
    }

    private int find(T key, Node<T>[] preds, Node<T>[] succs) {
        int lFound = -1;
        Node<T> pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<T> curr = pred.next[level].node;
            while (less(curr, key)) {
                pred = curr;
                curr = pred.next[level].node;
            }
            if (lFound == -1 && equalKey(curr, key)) {
                lFound = level;
            }
            preds[level] = pred;
            succs[level] = curr;
        }
        return lFound;
    }

    @SuppressWarnings("unchecked")
    private Node<T>[] newArray() {
        return (Node<T>[]) new Node[MAX_LEVEL];
    }

    public boolean add(T key) {
        if (key == null) throw new NullPointerException();
        int top = randomLevel();
        Node<T>[] preds = newArray();
        Node<T>[] succs = newArray();
        while (true) {
            int lFound = find(key, preds, succs);
            if (lFound != -1) {
                Node<T> found = succs[lFound];
                if (!found.marked) {
                    awaitFullyLinked(found);
                    return false;
                }
                continue;
            }
            Node<T> newNode = new Node<T>(key, false, false, top);
            if (tryLinkAdd(preds, succs, 0, top, newNode)) {
                return true;
            }
        }
    }

    private void awaitFullyLinked(Node<T> n) {
        boolean interrupted = false;
        synchronized (n) {
            while (!n.fullyLinked) {
                try {
                    n.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private boolean tryLinkAdd(Node<T>[] preds, Node<T>[] succs, int level, int top, Node<T> newNode) {
        if (level <= top) {
            synchronized (preds[level]) {
                return tryLinkAdd(preds, succs, level + 1, top, newNode);
            }
        }
        for (int i = 0; i <= top; i++) {
            Node<T> p = preds[i];
            Node<T> s = succs[i];
            if (p.marked || s.marked || p.next[i].node != s) {
                return false;
            }
        }
        for (int i = 0; i <= top; i++) {
            newNode.next[i].node = succs[i];
        }
        for (int i = 0; i <= top; i++) {
            preds[i].next[i].node = newNode;
        }
        synchronized (newNode) {
            newNode.fullyLinked = true;
            newNode.notifyAll();
        }
        return true;
    }

    public boolean remove(T key) {
        if (key == null) throw new NullPointerException();
        Node<T> victim = null;
        boolean isMarked = false;
        int top = -1;
        Node<T>[] preds = newArray();
        Node<T>[] succs = newArray();
        while (true) {
            int lFound = find(key, preds, succs);
            if (lFound != -1 && !isMarked) {
                victim = succs[lFound];
            }
            if (isMarked || (lFound != -1 && victim.fullyLinked
                    && victim.topLevel == lFound && !victim.marked)) {
                if (!isMarked) {
                    top = victim.topLevel;
                    synchronized (victim) {
                        if (victim.marked) {
                            return false;
                        }
                        victim.marked = true;
                        isMarked = true;
                    }
                }
                if (tryUnlink(preds, victim, 0, top)) {
                    return true;
                }
            } else {
                return false;
            }
        }
    }

    private boolean tryUnlink(Node<T>[] preds, Node<T> victim, int level, int top) {
        if (level <= top) {
            synchronized (preds[level]) {
                return tryUnlink(preds, victim, level + 1, top);
            }
        }
        for (int i = 0; i <= top; i++) {
            Node<T> p = preds[i];
            if (p.marked || p.next[i].node != victim) {
                return false;
            }
        }
        for (int i = top; i >= 0; i--) {
            preds[i].next[i].node = victim.next[i].node;
        }
        return true;
    }

    public boolean contains(T key) {
        if (key == null) throw new NullPointerException();
        Node<T>[] preds = newArray();
        Node<T>[] succs = newArray();
        int lFound = find(key, preds, succs);
        return lFound != -1 && succs[lFound].fullyLinked && !succs[lFound].marked;
    }

    // Weakly consistent size (counts elements present while traversing).
    public int size() {
        int count = 0;
        Node<T> curr = head.next[0].node;
        while (!curr.isTail) {
            if (curr.fullyLinked && !curr.marked) count++;
            curr = curr.next[0].node;
        }
        return count;
    }

    public boolean isEmpty() {
        Node<T> curr = head.next[0].node;
        while (!curr.isTail) {
            if (curr.fullyLinked && !curr.marked) return false;
            curr = curr.next[0].node;
        }
        return true;
    }
}

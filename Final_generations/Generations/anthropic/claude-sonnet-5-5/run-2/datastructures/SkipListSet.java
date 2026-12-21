@SkipListSet.ThreadSafe
public class SkipListSet<T extends Comparable<T>> {
    @interface ThreadSafe {}


    private static final int MAX_LEVEL = 24;

    private static final class Link<T extends Comparable<T>> {
        volatile Node<T> node;
    }

    private static final class Node<T extends Comparable<T>> {
        final T key;
        final int kind; // -1 head, 0 regular, 1 tail
        final int topLevel;
        final Link<T>[] next;
        volatile boolean marked;
        volatile boolean fullyLinked;
        volatile boolean unlinked;

        @SuppressWarnings("unchecked")
        Node(T key, int kind, int topLevel) {
            this.key = key;
            this.kind = kind;
            this.topLevel = topLevel;
            this.next = (Link<T>[]) new Link[topLevel + 1];
            for (int i = 0; i <= topLevel; i++) {
                next[i] = new Link<T>();
            }
        }
    }

    private final Node<T> head;
    private final Node<T> tail;

    public SkipListSet() {
        head = new Node<T>(null, -1, MAX_LEVEL - 1);
        tail = new Node<T>(null, 1, MAX_LEVEL - 1);
        for (int i = 0; i < MAX_LEVEL; i++) {
            head.next[i].node = tail;
        }
        head.fullyLinked = true;
        tail.fullyLinked = true;
    }

    private int cmp(Node<T> n, T key) {
        if (n.kind < 0) return -1;
        if (n.kind > 0) return 1;
        return n.key.compareTo(key);
    }

    private static int randomLevel() {
        long x = System.nanoTime() ^ (Thread.currentThread().getId() * 0x9E3779B97F4A7C15L);
        x ^= (x << 21);
        x ^= (x >>> 35);
        x ^= (x << 4);
        x *= 0x2545F4914F6CDD1DL;
        int level = 0;
        while (level < MAX_LEVEL - 1 && (x & 1L) == 1L) {
            level++;
            x >>>= 1;
        }
        return level;
    }

    private int find(T key, Node<T>[] preds, Node<T>[] succs) {
        int lFound = -1;
        Node<T> pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<T> curr = pred.next[level].node;
            while (cmp(curr, key) < 0) {
                pred = curr;
                curr = pred.next[level].node;
            }
            if (lFound == -1 && cmp(curr, key) == 0) {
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

    public boolean contains(T key) {
        if (key == null) throw new NullPointerException();
        Node<T>[] preds = newArray();
        Node<T>[] succs = newArray();
        int lFound = find(key, preds, succs);
        return lFound != -1 && succs[lFound].fullyLinked && !succs[lFound].marked;
    }

    public boolean add(T key) {
        if (key == null) throw new NullPointerException();
        int topLevel = randomLevel();
        Node<T>[] preds = newArray();
        Node<T>[] succs = newArray();
        boolean interrupted = false;
        try {
            while (true) {
                int lFound = find(key, preds, succs);
                if (lFound != -1) {
                    Node<T> found = succs[lFound];
                    if (!found.marked) {
                        synchronized (found) {
                            while (!found.fullyLinked && !found.marked) {
                                try {
                                    found.wait();
                                } catch (InterruptedException e) {
                                    interrupted = true;
                                }
                            }
                        }
                        if (!found.marked) {
                            return false;
                        }
                    }
                    // node is being removed: wait until it is physically unlinked, then retry
                    synchronized (found) {
                        while (!found.unlinked) {
                            try {
                                found.wait();
                            } catch (InterruptedException e) {
                                interrupted = true;
                            }
                        }
                    }
                    continue;
                }
                Node<T> node = new Node<T>(key, 0, topLevel);
                if (addLocked(0, topLevel, preds, succs, node)) {
                    synchronized (node) {
                        node.fullyLinked = true;
                        node.notifyAll();
                    }
                    return true;
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private boolean addLocked(int lvl, int top, Node<T>[] preds, Node<T>[] succs, Node<T> node) {
        if (lvl > top) {
            for (int l = 0; l <= top; l++) {
                node.next[l].node = succs[l];
            }
            for (int l = 0; l <= top; l++) {
                preds[l].next[l].node = node;
            }
            return true;
        }
        Node<T> pred = preds[lvl];
        Node<T> succ = succs[lvl];
        synchronized (pred) {
            if (pred.marked || succ.marked || pred.next[lvl].node != succ) {
                return false;
            }
            return addLocked(lvl + 1, top, preds, succs, node);
        }
    }

    public boolean remove(T key) {
        if (key == null) throw new NullPointerException();
        Node<T>[] preds = newArray();
        Node<T>[] succs = newArray();
        Node<T> victim = null;
        boolean isMarked = false;
        int topLevel = -1;
        while (true) {
            int lFound = find(key, preds, succs);
            if (!isMarked) {
                if (lFound == -1) return false;
                Node<T> cand = succs[lFound];
                if (!(cand.fullyLinked && cand.topLevel == lFound && !cand.marked)) {
                    return false;
                }
                synchronized (cand) {
                    if (cand.marked) return false;
                    cand.marked = true;
                }
                victim = cand;
                topLevel = victim.topLevel;
                isMarked = true;
            }
            if (removeLocked(0, topLevel, preds, victim)) {
                synchronized (victim) {
                    victim.unlinked = true;
                    victim.notifyAll();
                }
                return true;
            }
            // validation failed: re-find predecessors and retry
            find(key, preds, succs);
        }
    }

    private boolean removeLocked(int lvl, int top, Node<T>[] preds, Node<T> victim) {
        if (lvl > top) {
            for (int l = top; l >= 0; l--) {
                preds[l].next[l].node = victim.next[l].node;
            }
            return true;
        }
        Node<T> pred = preds[lvl];
        synchronized (pred) {
            if (pred.marked || pred.next[lvl].node != victim) {
                return false;
            }
            return removeLocked(lvl + 1, top, preds, victim);
        }
    }

    // Weakly consistent size: counts elements present while traversing the bottom level.
    public int size() {
        int count = 0;
        Node<T> curr = head.next[0].node;
        while (curr != tail) {
            if (curr.fullyLinked && !curr.marked) count++;
            curr = curr.next[0].node;
        }
        return count;
    }

    public boolean isEmpty() {
        Node<T> curr = head.next[0].node;
        while (curr != tail) {
            if (curr.fullyLinked && !curr.marked) return false;
            curr = curr.next[0].node;
        }
        return true;
    }

    // Weakly consistent snapshot of the elements in sorted order.
    public Object[] toArray() {
        Object[] buf = new Object[16];
        int n = 0;
        Node<T> curr = head.next[0].node;
        while (curr != tail) {
            if (curr.fullyLinked && !curr.marked) {
                if (n == buf.length) {
                    Object[] nb = new Object[n * 2];
                    for (int i = 0; i < n; i++) nb[i] = buf[i];
                    buf = nb;
                }
                buf[n++] = curr.key;
            }
            curr = curr.next[0].node;
        }
        Object[] res = new Object[n];
        for (int i = 0; i < n; i++) res[i] = buf[i];
        return res;
    }
}

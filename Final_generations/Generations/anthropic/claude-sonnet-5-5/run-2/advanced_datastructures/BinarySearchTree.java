import java.lang.reflect.Array;

interface Order<T> {
    int compare(T left, T right);
}

@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        T item;
        Node<T> left;
        Node<T> right;
        boolean locked; // guarded by monitor of this node

        Node(T item) {
            this.item = item;
        }
    }

    private final Order<T> order;
    // Sentinel; the real root is head.right. head.item is never compared.
    private final Node<T> head = new Node<T>(null);

    private final Object countLock = new Object();
    private int count; // guarded by countLock

    // Gate used only to give snapshots a quiescent view of the structure.
    private final Object gate = new Object();
    private int activeWriters;     // guarded by gate
    private int snapshotsPending;  // guarded by gate

    public BinarySearchTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    // ---------- node locks built on intrinsic monitors ----------

    private static <T> void lock(Node<T> n) {
        boolean interrupted = false;
        synchronized (n) {
            while (n.locked) {
                try {
                    n.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            n.locked = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static <T> void unlock(Node<T> n) {
        synchronized (n) {
            n.locked = false;
            n.notifyAll();
        }
    }

    // ---------- writer / snapshot gate ----------

    private void enterWrite() {
        boolean interrupted = false;
        synchronized (gate) {
            while (snapshotsPending > 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            activeWriters++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void exitWrite() {
        synchronized (gate) {
            activeWriters--;
            if (activeWriters == 0) {
                gate.notifyAll();
            }
        }
    }

    private void adjustCount(int delta) {
        synchronized (countLock) {
            count += delta;
        }
    }

    // ---------- public operations ----------

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        enterWrite();
        Node<T> pred = null;
        Node<T> curr = null;
        try {
            pred = head;
            lock(pred);
            boolean right = true;
            while (true) {
                curr = right ? pred.right : pred.left;
                if (curr == null) {
                    Node<T> n = new Node<T>(item);
                    if (right) {
                        pred.right = n;
                    } else {
                        pred.left = n;
                    }
                    adjustCount(1);
                    return true;
                }
                lock(curr);
                int c = order.compare(item, curr.item);
                if (c == 0) {
                    return false;
                }
                unlock(pred);
                pred = curr;
                curr = null;
                right = c > 0;
            }
        } finally {
            if (curr != null) {
                unlock(curr);
            }
            if (pred != null) {
                unlock(pred);
            }
            exitWrite();
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        enterWrite();
        Node<T> pred = null;
        Node<T> curr = null;
        try {
            pred = head;
            lock(pred);
            boolean right = true;
            while (true) {
                curr = right ? pred.right : pred.left;
                if (curr == null) {
                    return false;
                }
                lock(curr);
                int c = order.compare(item, curr.item);
                if (c == 0) {
                    break;
                }
                unlock(pred);
                pred = curr;
                curr = null;
                right = c > 0;
            }
            // curr holds the element to remove; pred and curr are locked.
            if (curr.left == null || curr.right == null) {
                Node<T> child = curr.left != null ? curr.left : curr.right;
                if (right) {
                    pred.right = child;
                } else {
                    pred.left = child;
                }
            } else {
                Node<T> sp = curr;
                Node<T> s = curr.right;
                lock(s);
                while (s.left != null) {
                    Node<T> n = s.left;
                    lock(n);
                    if (sp != curr) {
                        unlock(sp);
                    }
                    sp = s;
                    s = n;
                }
                curr.item = s.item;
                if (sp == curr) {
                    curr.right = s.right;
                } else {
                    sp.left = s.right;
                }
                unlock(s);
                if (sp != curr) {
                    unlock(sp);
                }
            }
            adjustCount(-1);
            return true;
        } finally {
            if (curr != null) {
                unlock(curr);
            }
            if (pred != null) {
                unlock(pred);
            }
            exitWrite();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        Node<T> pred = head;
        Node<T> curr = null;
        lock(pred);
        try {
            boolean right = true;
            while (true) {
                curr = right ? pred.right : pred.left;
                if (curr == null) {
                    return false;
                }
                lock(curr);
                int c = order.compare(item, curr.item);
                if (c == 0) {
                    return true;
                }
                unlock(pred);
                pred = curr;
                curr = null;
                right = c > 0;
            }
        } finally {
            if (curr != null) {
                unlock(curr);
            }
            unlock(pred);
        }
    }

    public T first() {
        return extreme(true);
    }

    public T last() {
        return extreme(false);
    }

    private T extreme(boolean min) {
        Node<T> pred = head;
        lock(pred);
        Node<T> curr = pred.right;
        if (curr == null) {
            unlock(pred);
            throw new IllegalStateException("tree is empty");
        }
        lock(curr);
        unlock(pred);
        while (true) {
            Node<T> next = min ? curr.left : curr.right;
            if (next == null) {
                break;
            }
            lock(next);
            unlock(curr);
            curr = next;
        }
        T result = curr.item;
        unlock(curr);
        return result;
    }

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    @SuppressWarnings("unchecked")
    public Object[] snapshot() {
        boolean interrupted = false;
        synchronized (gate) {
            snapshotsPending++;
            while (activeWriters > 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        }
        try {
            // No writer is active and none can start: structure is stable.
            int n = size();
            Object[] out = new Object[n];
            Node<T>[] stack = (Node<T>[]) new Node[n];
            int sp = 0;
            int idx = 0;
            Node<T> cur = head.right;
            while (cur != null || sp > 0) {
                while (cur != null) {
                    stack[sp++] = cur;
                    cur = cur.left;
                }
                cur = stack[--sp];
                out[idx++] = cur.item;
                cur = cur.right;
            }
            return out;
        } finally {
            synchronized (gate) {
                snapshotsPending--;
                if (snapshotsPending == 0) {
                    gate.notifyAll();
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}

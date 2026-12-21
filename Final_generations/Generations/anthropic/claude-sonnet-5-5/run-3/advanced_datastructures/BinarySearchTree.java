import java.lang.Thread;

@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}


    public interface Order<T> {
        int compare(T left, T right);
    }

    // Node with an explicit hand-over-hand lock built from monitors and wait/notifyAll.
    private static final class Node {
        volatile Object item;
        volatile Node left;
        volatile Node right;
        private boolean locked;

        Node(Object item) {
            this.item = item;
        }

        void lock() {
            boolean interrupted = false;
            synchronized (this) {
                while (locked) {
                    try {
                        this.wait();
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
                this.notifyAll();
            }
        }
    }

    private final Order<T> order;
    private final Node head = new Node(null); // sentinel; the root is head.right

    private final Object sizeLock = new Object();
    private int size = 0; // guarded by sizeLock

    // Gate: writers run concurrently with each other; snapshot excludes writers.
    private final Object gate = new Object();
    private int activeWriters = 0;
    private int snapshotWaiting = 0;
    private boolean snapshotting = false;

    public BinarySearchTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    private void enterWrite() {
        boolean interrupted = false;
        synchronized (gate) {
            while (snapshotting || snapshotWaiting > 0) {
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

    @SuppressWarnings("unchecked")
    private int cmp(T a, Object b) {
        return order.compare(a, (T) b);
    }

    private static void setChild(Node parent, boolean right, Node child) {
        if (right) {
            parent.right = child;
        } else {
            parent.left = child;
        }
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        enterWrite();
        try {
            Node parent = head;
            parent.lock();
            boolean dirRight = true;
            Node cur = parent.right;
            while (true) {
                if (cur == null) {
                    Node n = new Node(item);
                    synchronized (sizeLock) {
                        setChild(parent, dirRight, n);
                        size++;
                    }
                    parent.unlock();
                    return true;
                }
                cur.lock();
                int c = cmp(item, cur.item);
                if (c == 0) {
                    cur.unlock();
                    parent.unlock();
                    return false;
                }
                parent.unlock();
                parent = cur;
                dirRight = c > 0;
                cur = dirRight ? parent.right : parent.left;
            }
        } finally {
            exitWrite();
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        enterWrite();
        try {
            Node parent = head;
            parent.lock();
            boolean dirRight = true;
            Node cur = parent.right;
            while (true) {
                if (cur == null) {
                    parent.unlock();
                    return false;
                }
                cur.lock();
                int c = cmp(item, cur.item);
                if (c == 0) {
                    break;
                }
                parent.unlock();
                parent = cur;
                dirRight = c > 0;
                cur = dirRight ? parent.right : parent.left;
            }
            // parent and cur are locked; cur holds the item.
            if (cur.left == null || cur.right == null) {
                Node child = cur.left != null ? cur.left : cur.right;
                synchronized (sizeLock) {
                    setChild(parent, dirRight, child);
                    size--;
                }
                cur.unlock();
                parent.unlock();
                return true;
            }
            // Two children: replace with in-order successor.
            parent.unlock();
            Node p = cur;
            Node s = cur.right;
            s.lock();
            while (s.left != null) {
                Node n = s.left;
                n.lock();
                if (p != cur) {
                    p.unlock();
                }
                p = s;
                s = n;
            }
            synchronized (sizeLock) {
                cur.item = s.item;
                if (p == cur) {
                    p.right = s.right;
                } else {
                    p.left = s.right;
                }
                size--;
            }
            s.unlock();
            if (p != cur) {
                p.unlock();
            }
            cur.unlock();
            return true;
        } finally {
            exitWrite();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        Node parent = head;
        parent.lock();
        Node cur = parent.right;
        while (cur != null) {
            cur.lock();
            parent.unlock();
            int c = cmp(item, cur.item);
            if (c == 0) {
                cur.unlock();
                return true;
            }
            parent = cur;
            cur = c > 0 ? cur.right : cur.left;
        }
        parent.unlock();
        return false;
    }

    @SuppressWarnings("unchecked")
    private T extreme(boolean wantLast) {
        Node parent = head;
        parent.lock();
        Node cur = parent.right;
        if (cur == null) {
            parent.unlock();
            throw new IllegalStateException("empty tree");
        }
        cur.lock();
        parent.unlock();
        while (true) {
            Node next = wantLast ? cur.right : cur.left;
            if (next == null) {
                T result = (T) cur.item;
                cur.unlock();
                return result;
            }
            next.lock();
            cur.unlock();
            cur = next;
        }
    }

    public T first() {
        return extreme(false);
    }

    public T last() {
        return extreme(true);
    }

    public int size() {
        synchronized (sizeLock) {
            return size;
        }
    }

    public Object[] snapshot() {
        boolean interrupted = false;
        synchronized (gate) {
            snapshotWaiting++;
            while (snapshotting || activeWriters > 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            snapshotWaiting--;
            snapshotting = true;
        }
        try {
            int n;
            synchronized (sizeLock) {
                n = size;
            }
            Object[] result = new Object[n];
            int idx = 0;
            Node[] stack = new Node[16];
            int sp = 0;
            Node cur = head.right;
            while (cur != null || sp > 0) {
                while (cur != null) {
                    if (sp == stack.length) {
                        Node[] bigger = new Node[stack.length * 2];
                        for (int i = 0; i < sp; i++) {
                            bigger[i] = stack[i];
                        }
                        stack = bigger;
                    }
                    stack[sp++] = cur;
                    cur = cur.left;
                }
                Node node = stack[--sp];
                result[idx++] = node.item;
                cur = node.right;
            }
            return result;
        } finally {
            synchronized (gate) {
                snapshotting = false;
                gate.notifyAll();
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}

interface Order<T> {
    int compare(T left, T right);
}

@RedBlackTree.ThreadSafe
public class RedBlackTree<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        T item;
        Node<T> left;
        Node<T> right;
        Node<T> parent;
        boolean red;

        Node(T item, Node<T> parent) {
            this.item = item;
            this.parent = parent;
            this.red = true;
        }
    }

    private final Order<T> order;

    // Readers-writer coordination built only from intrinsic monitors.
    // Readers share access; writers (add/remove) are exclusive and
    // writer-preferring so they cannot be starved by a stream of readers.
    private final Object lock = new Object();
    private int activeReaders;
    private int waitingWriters;
    private boolean writerActive;

    // Guarded by the read or write protocol above.
    private Node<T> root;
    private int size;

    public RedBlackTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    // ---------------------------------------------------------------- public API

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        acquireWrite();
        try {
            Node<T> parent = null;
            Node<T> cur = root;
            int c = 0;
            while (cur != null) {
                parent = cur;
                c = order.compare(item, cur.item);
                if (c == 0) {
                    return false;
                }
                cur = (c < 0) ? cur.left : cur.right;
            }
            Node<T> n = new Node<>(item, parent);
            if (parent == null) {
                root = n;
            } else if (c < 0) {
                parent.left = n;
            } else {
                parent.right = n;
            }
            insertFixup(n);
            root.red = false;
            size++;
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        acquireWrite();
        try {
            Node<T> z = findNode(item);
            if (z == null) {
                return false;
            }
            deleteNode(z);
            size--;
            if (root != null) {
                root.red = false;
            }
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        acquireRead();
        try {
            return findNode(item) != null;
        } finally {
            releaseRead();
        }
    }

    public T first() {
        acquireRead();
        try {
            if (root == null) {
                throw new IllegalStateException("empty");
            }
            return minimum(root).item;
        } finally {
            releaseRead();
        }
    }

    public T last() {
        acquireRead();
        try {
            if (root == null) {
                throw new IllegalStateException("empty");
            }
            return maximum(root).item;
        } finally {
            releaseRead();
        }
    }

    public int size() {
        acquireRead();
        try {
            return size;
        } finally {
            releaseRead();
        }
    }

    public Object[] snapshot() {
        acquireRead();
        try {
            Object[] arr = new Object[size];
            if (root == null) {
                return arr;
            }
            int i = 0;
            Node<T> n = minimum(root);
            while (n != null && i < arr.length) {
                arr[i++] = n.item;
                n = successor(n);
            }
            return arr;
        } finally {
            releaseRead();
        }
    }

    // ------------------------------------------------------- locking protocol

    private void acquireRead() {
        synchronized (lock) {
            boolean interrupted = false;
            while (writerActive || waitingWriters > 0) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            activeReaders++;
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void releaseRead() {
        synchronized (lock) {
            activeReaders--;
            if (activeReaders == 0) {
                lock.notifyAll();
            }
        }
    }

    private void acquireWrite() {
        synchronized (lock) {
            boolean interrupted = false;
            waitingWriters++;
            while (writerActive || activeReaders > 0) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingWriters--;
            writerActive = true;
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void releaseWrite() {
        synchronized (lock) {
            writerActive = false;
            lock.notifyAll();
        }
    }

    // ------------------------------------------------------- tree helpers

    private Node<T> findNode(T item) {
        Node<T> cur = root;
        while (cur != null) {
            int c = order.compare(item, cur.item);
            if (c == 0) {
                return cur;
            }
            cur = (c < 0) ? cur.left : cur.right;
        }
        return null;
    }

    private static <T> Node<T> minimum(Node<T> n) {
        while (n.left != null) {
            n = n.left;
        }
        return n;
    }

    private static <T> Node<T> maximum(Node<T> n) {
        while (n.right != null) {
            n = n.right;
        }
        return n;
    }

    private static <T> Node<T> successor(Node<T> n) {
        if (n.right != null) {
            return minimum(n.right);
        }
        Node<T> p = n.parent;
        while (p != null && n == p.right) {
            n = p;
            p = p.parent;
        }
        return p;
    }

    private static <T> boolean isRed(Node<T> n) {
        return n != null && n.red;
    }

    private void rotateLeft(Node<T> x) {
        Node<T> y = x.right;
        x.right = y.left;
        if (y.left != null) {
            y.left.parent = x;
        }
        y.parent = x.parent;
        if (x.parent == null) {
            root = y;
        } else if (x == x.parent.left) {
            x.parent.left = y;
        } else {
            x.parent.right = y;
        }
        y.left = x;
        x.parent = y;
    }

    private void rotateRight(Node<T> x) {
        Node<T> y = x.left;
        x.left = y.right;
        if (y.right != null) {
            y.right.parent = x;
        }
        y.parent = x.parent;
        if (x.parent == null) {
            root = y;
        } else if (x == x.parent.right) {
            x.parent.right = y;
        } else {
            x.parent.left = y;
        }
        y.right = x;
        x.parent = y;
    }

    private void insertFixup(Node<T> z) {
        while (z.parent != null && z.parent.red) {
            Node<T> p = z.parent;
            Node<T> g = p.parent; // non-null: a red parent is never the root
            if (p == g.left) {
                Node<T> y = g.right;
                if (isRed(y)) {
                    p.red = false;
                    y.red = false;
                    g.red = true;
                    z = g;
                } else {
                    if (z == p.right) {
                        z = p;
                        rotateLeft(z);
                        p = z.parent;
                    }
                    p.red = false;
                    g.red = true;
                    rotateRight(g);
                }
            } else {
                Node<T> y = g.left;
                if (isRed(y)) {
                    p.red = false;
                    y.red = false;
                    g.red = true;
                    z = g;
                } else {
                    if (z == p.left) {
                        z = p;
                        rotateRight(z);
                        p = z.parent;
                    }
                    p.red = false;
                    g.red = true;
                    rotateLeft(g);
                }
            }
        }
    }

    private void transplant(Node<T> u, Node<T> v) {
        if (u.parent == null) {
            root = v;
        } else if (u == u.parent.left) {
            u.parent.left = v;
        } else {
            u.parent.right = v;
        }
        if (v != null) {
            v.parent = u.parent;
        }
    }

    private void deleteNode(Node<T> z) {
        Node<T> x;
        Node<T> xParent;
        boolean xIsLeft;
        boolean removedRed;

        if (z.left == null) {
            removedRed = z.red;
            x = z.right;
            xParent = z.parent;
            xIsLeft = z.parent != null && z == z.parent.left;
            transplant(z, z.right);
        } else if (z.right == null) {
            removedRed = z.red;
            x = z.left;
            xParent = z.parent;
            xIsLeft = z.parent != null && z == z.parent.left;
            transplant(z, z.left);
        } else {
            Node<T> y = minimum(z.right);
            removedRed = y.red;
            x = y.right;
            if (y.parent == z) {
                xParent = y;
                xIsLeft = false;
            } else {
                xParent = y.parent;
                xIsLeft = true;
                transplant(y, y.right);
                y.right = z.right;
                y.right.parent = y;
            }
            transplant(z, y);
            y.left = z.left;
            y.left.parent = y;
            y.red = z.red;
        }

        if (!removedRed) {
            deleteFixup(x, xParent, xIsLeft);
        }
    }

    private void deleteFixup(Node<T> x, Node<T> parent, boolean xIsLeft) {
        while (x != root && !isRed(x)) {
            if (xIsLeft) {
                Node<T> w = parent.right;
                if (isRed(w)) {
                    w.red = false;
                    parent.red = true;
                    rotateLeft(parent);
                    w = parent.right;
                }
                if (!isRed(w.left) && !isRed(w.right)) {
                    w.red = true;
                    x = parent;
                    parent = x.parent;
                    xIsLeft = parent != null && parent.left == x;
                } else {
                    if (!isRed(w.right)) {
                        w.left.red = false;
                        w.red = true;
                        rotateRight(w);
                        w = parent.right;
                    }
                    w.red = parent.red;
                    parent.red = false;
                    if (w.right != null) {
                        w.right.red = false;
                    }
                    rotateLeft(parent);
                    x = root;
                    parent = null;
                }
            } else {
                Node<T> w = parent.left;
                if (isRed(w)) {
                    w.red = false;
                    parent.red = true;
                    rotateRight(parent);
                    w = parent.left;
                }
                if (!isRed(w.left) && !isRed(w.right)) {
                    w.red = true;
                    x = parent;
                    parent = x.parent;
                    xIsLeft = parent != null && parent.left == x;
                } else {
                    if (!isRed(w.left)) {
                        w.right.red = false;
                        w.red = true;
                        rotateLeft(w);
                        w = parent.left;
                    }
                    w.red = parent.red;
                    parent.red = false;
                    if (w.left != null) {
                        w.left.red = false;
                    }
                    rotateRight(parent);
                    x = root;
                    parent = null;
                }
            }
        }
        if (x != null) {
            x.red = false;
        }
    }
}

interface Order<T> {
    int compare(T left, T right);
}

@RedBlackTree.ThreadSafe
public final class RedBlackTree<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        T item;
        Node<T> left;
        Node<T> right;
        Node<T> parent;
        boolean red = true;

        Node(T item) {
            this.item = item;
        }
    }

    // Monitor-based read-write lock. Readers share access, writers are exclusive,
    // and waiting writers block new readers so writers are not starved.
    // Operations never block for resource reasons other than this lock.
    private final Object rw = new Object();
    private int readers;
    private boolean writerActive;
    private int waitingWriters;

    private final Order<T> order;
    private Node<T> root;
    private int count;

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
            int c = 0;
            Node<T> cur = root;
            while (cur != null) {
                parent = cur;
                c = order.compare(item, cur.item);
                if (c == 0) {
                    return false;
                }
                cur = (c < 0) ? cur.left : cur.right;
            }
            Node<T> z = new Node<>(item);
            z.parent = parent;
            if (parent == null) {
                root = z;
            } else if (c < 0) {
                parent.left = z;
            } else {
                parent.right = z;
            }
            insertFixup(z);
            count++;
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
            count--;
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
            return count;
        } finally {
            releaseRead();
        }
    }

    public Object[] snapshot() {
        acquireRead();
        try {
            Object[] result = new Object[count];
            if (root == null) {
                return result;
            }
            Node<T> n = minimum(root);
            int i = 0;
            while (n != null && i < result.length) {
                result[i++] = n.item;
                n = successor(n);
            }
            return result;
        } finally {
            releaseRead();
        }
    }

    // ---------------------------------------------------------------- lock helpers

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (rw) {
            while (writerActive || waitingWriters > 0) {
                try {
                    rw.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            readers++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseRead() {
        synchronized (rw) {
            readers--;
            if (readers == 0) {
                rw.notifyAll();
            }
        }
    }

    private void acquireWrite() {
        boolean interrupted = false;
        synchronized (rw) {
            waitingWriters++;
            while (writerActive || readers > 0) {
                try {
                    rw.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingWriters--;
            writerActive = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseWrite() {
        synchronized (rw) {
            writerActive = false;
            rw.notifyAll();
        }
    }

    // ---------------------------------------------------------------- tree helpers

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
            Node<T> g = p.parent; // non-null because a red parent is never the root
            if (p == g.left) {
                Node<T> u = g.right;
                if (isRed(u)) {
                    p.red = false;
                    u.red = false;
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
                Node<T> u = g.left;
                if (isRed(u)) {
                    p.red = false;
                    u.red = false;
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
        root.red = false;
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
        Node<T> y = z;
        boolean yWasRed = y.red;
        Node<T> x;
        Node<T> xParent;
        if (z.left == null) {
            x = z.right;
            xParent = z.parent;
            transplant(z, z.right);
        } else if (z.right == null) {
            x = z.left;
            xParent = z.parent;
            transplant(z, z.left);
        } else {
            y = minimum(z.right);
            yWasRed = y.red;
            x = y.right;
            if (y.parent == z) {
                xParent = y;
            } else {
                xParent = y.parent;
                transplant(y, y.right);
                y.right = z.right;
                y.right.parent = y;
            }
            transplant(z, y);
            y.left = z.left;
            y.left.parent = y;
            y.red = z.red;
        }
        z.left = null;
        z.right = null;
        z.parent = null;
        if (!yWasRed) {
            deleteFixup(x, xParent);
        }
    }

    private void deleteFixup(Node<T> x, Node<T> parent) {
        while (x != root && !isRed(x)) {
            if (x == parent.left) {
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
                if (!isRed(w.right) && !isRed(w.left)) {
                    w.red = true;
                    x = parent;
                    parent = x.parent;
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

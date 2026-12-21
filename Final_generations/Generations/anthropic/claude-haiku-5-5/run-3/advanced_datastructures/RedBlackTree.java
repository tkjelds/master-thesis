interface Order<T> {
    int compare(T left, T right);
}

@RedBlackTree.ThreadSafe
public final class RedBlackTree<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        T key;
        Node<T> left;
        Node<T> right;
        Node<T> parent;
        boolean red;

        Node(T key, Node<T> parent) {
            this.key = key;
            this.parent = parent;
            this.red = true;
        }
    }

    private final Order<T> order;
    private final Object monitor = new Object();

    // Readers-writer state, guarded by monitor.
    private int activeReaders;
    private boolean activeWriter;
    private int waitingWriters;

    // Tree state: read only under a read or write lock, mutated only under the write lock.
    private Node<T> root;
    private int count;

    public RedBlackTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    // ------------------------------------------------------------------
    // Public operations
    // ------------------------------------------------------------------

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        acquireWrite();
        try {
            return insertLocked(item);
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
            Node<T> node = findNode(item);
            if (node == null) {
                return false;
            }
            deleteNode(node);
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
            return minimum(root).key;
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
            return maximum(root).key;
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
            Object[] out = new Object[count];
            if (root == null) {
                return out;
            }
            int i = 0;
            Node<T> cur = minimum(root);
            while (cur != null && i < out.length) {
                out[i++] = cur.key;
                cur = successor(cur);
            }
            return out;
        } finally {
            releaseRead();
        }
    }

    // ------------------------------------------------------------------
    // Readers-writer lock built from intrinsic monitors.
    // Readers share access; writers are exclusive; waiting writers
    // block new readers to prevent writer starvation.
    // Acquisition is uninterruptible; interrupts are restored afterwards.
    // ------------------------------------------------------------------

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (monitor) {
            while (activeWriter || waitingWriters > 0) {
                try {
                    monitor.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            activeReaders++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseRead() {
        synchronized (monitor) {
            activeReaders--;
            if (activeReaders == 0) {
                monitor.notifyAll();
            }
        }
    }

    private void acquireWrite() {
        boolean interrupted = false;
        synchronized (monitor) {
            waitingWriters++;
            while (activeWriter || activeReaders > 0) {
                try {
                    monitor.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingWriters--;
            activeWriter = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseWrite() {
        synchronized (monitor) {
            activeWriter = false;
            monitor.notifyAll();
        }
    }

    // ------------------------------------------------------------------
    // Tree operations (caller holds appropriate lock)
    // ------------------------------------------------------------------

    private Node<T> findNode(T item) {
        Node<T> cur = root;
        while (cur != null) {
            int c = order.compare(item, cur.key);
            if (c == 0) {
                return cur;
            }
            cur = c < 0 ? cur.left : cur.right;
        }
        return null;
    }

    private Node<T> minimum(Node<T> n) {
        while (n.left != null) {
            n = n.left;
        }
        return n;
    }

    private Node<T> maximum(Node<T> n) {
        while (n.right != null) {
            n = n.right;
        }
        return n;
    }

    private Node<T> successor(Node<T> n) {
        if (n.right != null) {
            return minimum(n.right);
        }
        Node<T> p = n.parent;
        Node<T> c = n;
        while (p != null && c == p.right) {
            c = p;
            p = p.parent;
        }
        return p;
    }

    private static boolean isRed(Node<?> n) {
        return n != null && n.red;
    }

    private boolean insertLocked(T item) {
        Node<T> parent = null;
        Node<T> cur = root;
        int c = 0;
        while (cur != null) {
            parent = cur;
            c = order.compare(item, cur.key);
            if (c == 0) {
                return false;
            }
            cur = c < 0 ? cur.left : cur.right;
        }
        Node<T> z = new Node<T>(item, parent);
        if (parent == null) {
            root = z;
        } else if (c < 0) {
            parent.left = z;
        } else {
            parent.right = z;
        }
        count++;
        fixInsert(z);
        return true;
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

    private void fixInsert(Node<T> z) {
        while (z.parent != null && z.parent.red) {
            Node<T> p = z.parent;
            Node<T> g = p.parent; // non-null: a red parent is never the root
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
                        g = p.parent;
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
                        g = p.parent;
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
        boolean yOriginalRed = y.red;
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
            yOriginalRed = y.red;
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
        count--;

        if (!yOriginalRed) {
            fixDelete(x, xParent);
        }
    }

    private void fixDelete(Node<T> x, Node<T> parent) {
        while (x != root && !isRed(x)) {
            if (x == parent.left) {
                Node<T> w = parent.right; // sibling is non-null here
                if (w.red) {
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
                Node<T> w = parent.left; // sibling is non-null here
                if (w.red) {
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

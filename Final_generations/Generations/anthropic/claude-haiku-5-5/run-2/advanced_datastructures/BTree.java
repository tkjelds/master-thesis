interface Order<T> {
    int compare(T left, T right);
}

@BTree.ThreadSafe
public final class BTree<T> {
    @interface ThreadSafe {}


    private static final class Node<E> {
        final boolean leaf;
        final Object[] keys;
        final Node<E>[] children;
        int count;

        @SuppressWarnings("unchecked")
        Node(int t, boolean leaf) {
            this.leaf = leaf;
            this.keys = new Object[2 * t - 1];
            this.children = leaf ? null : (Node<E>[]) new Node[2 * t];
        }

        @SuppressWarnings("unchecked")
        E key(int i) {
            return (E) keys[i];
        }
    }

    private final int t;
    private final Order<T> order;
    private Node<T> root;
    private int size;

    // Readers-writer lock built from a monitor (writer-preferring).
    private final Object monitor = new Object();
    private int readers;
    private boolean writerActive;
    private int waitingWriters;

    public BTree(int minimumDegree, Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        if (minimumDegree < 2) {
            throw new IllegalArgumentException("minimumDegree must be >= 2");
        }
        if (minimumDegree > Integer.MAX_VALUE / 2) {
            throw new IllegalArgumentException("node capacity overflows int");
        }
        this.t = minimumDegree;
        this.order = order;
        this.root = null;
        this.size = 0;
    }

    // ---------------- Public operations ----------------

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        acquireWrite();
        try {
            if (containsUnlocked(item)) {
                return false;
            }
            if (root == null) {
                root = new Node<T>(t, true);
                root.keys[0] = item;
                root.count = 1;
            } else {
                if (root.count == 2 * t - 1) {
                    Node<T> newRoot = new Node<T>(t, false);
                    newRoot.children[0] = root;
                    splitChild(newRoot, 0);
                    root = newRoot;
                }
                insertNonFull(root, item);
            }
            size++;
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        acquireWrite();
        try {
            if (root == null) {
                return false;
            }
            boolean removed = removeFrom(root, item);
            if (removed) {
                size--;
            }
            if (root.count == 0) {
                root = root.leaf ? null : root.children[0];
            }
            return removed;
        } finally {
            releaseWrite();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        acquireRead();
        try {
            return containsUnlocked(item);
        } finally {
            releaseRead();
        }
    }

    public T first() {
        acquireRead();
        try {
            if (root == null || size == 0) {
                throw new IllegalStateException("empty tree");
            }
            Node<T> x = root;
            while (!x.leaf) {
                x = x.children[0];
            }
            return x.key(0);
        } finally {
            releaseRead();
        }
    }

    public T last() {
        acquireRead();
        try {
            if (root == null || size == 0) {
                throw new IllegalStateException("empty tree");
            }
            return maxKey(root);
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
            Object[] out = new Object[size];
            if (root != null) {
                inorder(root, out, 0);
            }
            return out;
        } finally {
            releaseRead();
        }
    }

    // ---------------- Lock helpers ----------------

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (monitor) {
            while (writerActive || waitingWriters > 0) {
                try {
                    monitor.wait();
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
        synchronized (monitor) {
            readers--;
            if (readers == 0) {
                monitor.notifyAll();
            }
        }
    }

    private void acquireWrite() {
        boolean interrupted = false;
        synchronized (monitor) {
            waitingWriters++;
            while (writerActive || readers > 0) {
                try {
                    monitor.wait();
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
        synchronized (monitor) {
            writerActive = false;
            monitor.notifyAll();
        }
    }

    // ---------------- Tree internals (caller holds lock) ----------------

    // First index i such that keys[i] >= item (or count if none).
    private int lowerBound(Node<T> x, T item) {
        int lo = 0;
        int hi = x.count;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (order.compare(x.key(mid), item) < 0) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private boolean containsUnlocked(T item) {
        Node<T> x = root;
        while (x != null) {
            int idx = lowerBound(x, item);
            if (idx < x.count && order.compare(x.key(idx), item) == 0) {
                return true;
            }
            if (x.leaf) {
                return false;
            }
            x = x.children[idx];
        }
        return false;
    }

    private T maxKey(Node<T> x) {
        while (!x.leaf) {
            x = x.children[x.count];
        }
        return x.key(x.count - 1);
    }

    private T minKey(Node<T> x) {
        while (!x.leaf) {
            x = x.children[0];
        }
        return x.key(0);
    }

    private int inorder(Node<T> x, Object[] out, int pos) {
        for (int i = 0; i < x.count; i++) {
            if (!x.leaf) {
                pos = inorder(x.children[i], out, pos);
            }
            out[pos++] = x.keys[i];
        }
        if (!x.leaf) {
            pos = inorder(x.children[x.count], out, pos);
        }
        return pos;
    }

    // Splits full child p.children[i] (2t-1 keys); p must not be full.
    private void splitChild(Node<T> p, int i) {
        Node<T> y = p.children[i];
        Node<T> z = new Node<T>(t, y.leaf);
        z.count = t - 1;
        for (int j = 0; j < t - 1; j++) {
            z.keys[j] = y.keys[j + t];
            y.keys[j + t] = null;
        }
        if (!y.leaf) {
            for (int j = 0; j < t; j++) {
                z.children[j] = y.children[j + t];
                y.children[j + t] = null;
            }
        }
        Object mid = y.keys[t - 1];
        y.keys[t - 1] = null;
        y.count = t - 1;

        for (int j = p.count; j > i; j--) {
            p.keys[j] = p.keys[j - 1];
            p.children[j + 1] = p.children[j];
        }
        p.children[i + 1] = z;
        p.keys[i] = mid;
        p.count++;
    }

    // x must be non-full.
    private void insertNonFull(Node<T> x, T item) {
        while (true) {
            if (x.leaf) {
                int idx = lowerBound(x, item);
                for (int j = x.count; j > idx; j--) {
                    x.keys[j] = x.keys[j - 1];
                }
                x.keys[idx] = item;
                x.count++;
                return;
            }
            int idx = lowerBound(x, item);
            Node<T> c = x.children[idx];
            if (c.count == 2 * t - 1) {
                splitChild(x, idx);
                if (order.compare(item, x.key(idx)) > 0) {
                    idx++;
                }
                c = x.children[idx];
            }
            x = c;
        }
    }

    // Merges children[i], keys[i], children[i+1] into children[i].
    private void merge(Node<T> x, int i) {
        Node<T> left = x.children[i];
        Node<T> right = x.children[i + 1];
        left.keys[left.count] = x.keys[i];
        int base = left.count + 1;
        for (int j = 0; j < right.count; j++) {
            left.keys[base + j] = right.keys[j];
        }
        if (!left.leaf) {
            for (int j = 0; j <= right.count; j++) {
                left.children[base + j] = right.children[j];
            }
        }
        left.count = base + right.count;

        for (int j = i; j < x.count - 1; j++) {
            x.keys[j] = x.keys[j + 1];
        }
        x.keys[x.count - 1] = null;
        for (int j = i + 1; j < x.count; j++) {
            x.children[j] = x.children[j + 1];
        }
        x.children[x.count] = null;
        x.count--;
    }

    // Moves a key from left sibling children[i-1] through x into children[i].
    private void borrowFromLeft(Node<T> x, int i) {
        Node<T> child = x.children[i];
        Node<T> sib = x.children[i - 1];
        for (int j = child.count; j > 0; j--) {
            child.keys[j] = child.keys[j - 1];
        }
        if (!child.leaf) {
            for (int j = child.count + 1; j > 0; j--) {
                child.children[j] = child.children[j - 1];
            }
            child.children[0] = sib.children[sib.count];
            sib.children[sib.count] = null;
        }
        child.keys[0] = x.keys[i - 1];
        x.keys[i - 1] = sib.keys[sib.count - 1];
        sib.keys[sib.count - 1] = null;
        sib.count--;
        child.count++;
    }

    // Moves a key from right sibling children[i+1] through x into children[i].
    private void borrowFromRight(Node<T> x, int i) {
        Node<T> child = x.children[i];
        Node<T> sib = x.children[i + 1];
        child.keys[child.count] = x.keys[i];
        if (!child.leaf) {
            child.children[child.count + 1] = sib.children[0];
        }
        x.keys[i] = sib.keys[0];
        for (int j = 0; j < sib.count - 1; j++) {
            sib.keys[j] = sib.keys[j + 1];
        }
        sib.keys[sib.count - 1] = null;
        if (!sib.leaf) {
            for (int j = 0; j < sib.count; j++) {
                sib.children[j] = sib.children[j + 1];
            }
            sib.children[sib.count] = null;
        }
        sib.count--;
        child.count++;
    }

    // Removes item from subtree rooted at start. Precondition: start has >= t keys or is root.
    private boolean removeFrom(Node<T> start, T item) {
        Node<T> x = start;
        while (true) {
            int idx = lowerBound(x, item);
            boolean found = idx < x.count && order.compare(x.key(idx), item) == 0;

            if (found) {
                if (x.leaf) {
                    for (int j = idx; j < x.count - 1; j++) {
                        x.keys[j] = x.keys[j + 1];
                    }
                    x.keys[x.count - 1] = null;
                    x.count--;
                    return true;
                }
                Node<T> left = x.children[idx];
                Node<T> right = x.children[idx + 1];
                if (left.count >= t) {
                    T pred = maxKey(left);
                    removeFrom(left, pred);
                    x.keys[idx] = pred;
                    return true;
                }
                if (right.count >= t) {
                    T succ = minKey(right);
                    removeFrom(right, succ);
                    x.keys[idx] = succ;
                    return true;
                }
                merge(x, idx);
                x = left;
                continue;
            }

            if (x.leaf) {
                return false;
            }

            if (x.children[idx].count == t - 1) {
                if (idx > 0 && x.children[idx - 1].count >= t) {
                    borrowFromLeft(x, idx);
                } else if (idx < x.count && x.children[idx + 1].count >= t) {
                    borrowFromRight(x, idx);
                } else if (idx < x.count) {
                    merge(x, idx);
                } else {
                    merge(x, idx - 1);
                    idx--;
                }
            }
            x = x.children[idx];
        }
    }
}

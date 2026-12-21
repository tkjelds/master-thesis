interface Order<T> {
    int compare(T left, T right);
}

@BTree.ThreadSafe
public final class BTree<T> {
    @interface ThreadSafe {}


    private static final class Node {
        final boolean leaf;
        final Object[] keys;
        final Node[] children;
        int n;

        Node(boolean leaf, int keyCapacity, int childCapacity) {
            this.leaf = leaf;
            this.keys = new Object[keyCapacity];
            this.children = leaf ? null : new Node[childCapacity];
            this.n = 0;
        }
    }

    private final int t;
    private final int maxKeys;
    private final Order<T> order;

    // Readers-writer control built from monitors. Readers share, writers are exclusive.
    private final Object lock = new Object();
    private int readers;
    private boolean writing;
    private int waitingWriters;

    // Guarded by the lock (read or write mode as appropriate).
    private Node root;
    private int size;

    public BTree(int minimumDegree, Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        if (minimumDegree < 2) {
            throw new IllegalArgumentException("minimumDegree must be at least 2");
        }
        if (2L * minimumDegree > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("minimumDegree too large");
        }
        this.t = minimumDegree;
        this.maxKeys = 2 * minimumDegree - 1;
        this.order = order;
    }

    // ---------------------------------------------------------------- public API

    public boolean add(T item) {
        requireNonNull(item);
        acquireWrite();
        try {
            if (containsLocked(item)) {
                return false;
            }
            insertLocked(item);
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);
        acquireWrite();
        try {
            return removeLocked(item);
        } finally {
            releaseWrite();
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        acquireRead();
        try {
            return containsLocked(item);
        } finally {
            releaseRead();
        }
    }

    public T first() {
        acquireRead();
        try {
            if (root == null) {
                throw new IllegalStateException("empty tree");
            }
            return key(minNode(root), 0);
        } finally {
            releaseRead();
        }
    }

    public T last() {
        acquireRead();
        try {
            if (root == null) {
                throw new IllegalStateException("empty tree");
            }
            Node x = maxNode(root);
            return key(x, x.n - 1);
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
                int[] pos = new int[1];
                collect(root, out, pos);
            }
            return out;
        } finally {
            releaseRead();
        }
    }

    // ---------------------------------------------------------------- lock helpers

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (lock) {
            while (writing || waitingWriters > 0) {
                try {
                    lock.wait();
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
        synchronized (lock) {
            readers--;
            if (readers == 0) {
                lock.notifyAll();
            }
        }
    }

    private void acquireWrite() {
        boolean interrupted = false;
        synchronized (lock) {
            waitingWriters++;
            while (writing || readers > 0) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingWriters--;
            writing = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseWrite() {
        synchronized (lock) {
            writing = false;
            lock.notifyAll();
        }
    }

    // ---------------------------------------------------------------- helpers

    private static void requireNonNull(Object o) {
        if (o == null) {
            throw new NullPointerException();
        }
    }

    @SuppressWarnings("unchecked")
    private T key(Node x, int i) {
        return (T) x.keys[i];
    }

    private int cmp(T a, T b) {
        return order.compare(a, b);
    }

    private Node newNode(boolean leaf) {
        return new Node(leaf, maxKeys, leaf ? 0 : 2 * t);
    }

    /** Smallest index i in [0, n] such that keys[i] >= item. */
    private int lowerBound(Node x, T item) {
        int lo = 0;
        int hi = x.n;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (cmp(key(x, mid), item) < 0) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private boolean containsLocked(T item) {
        Node x = root;
        while (x != null) {
            int i = lowerBound(x, item);
            if (i < x.n && cmp(key(x, i), item) == 0) {
                return true;
            }
            if (x.leaf) {
                return false;
            }
            x = x.children[i];
        }
        return false;
    }

    private static Node minNode(Node x) {
        while (!x.leaf) {
            x = x.children[0];
        }
        return x;
    }

    private static Node maxNode(Node x) {
        while (!x.leaf) {
            x = x.children[x.n];
        }
        return x;
    }

    private void collect(Node x, Object[] out, int[] pos) {
        if (x.leaf) {
            for (int i = 0; i < x.n; i++) {
                out[pos[0]++] = x.keys[i];
            }
            return;
        }
        for (int i = 0; i < x.n; i++) {
            collect(x.children[i], out, pos);
            out[pos[0]++] = x.keys[i];
        }
        collect(x.children[x.n], out, pos);
    }

    // ---------------------------------------------------------------- insertion

    private void insertLocked(T item) {
        if (root == null) {
            root = newNode(true);
        }
        if (root.n == maxKeys) {
            Node s = newNode(false);
            s.children[0] = root;
            s.n = 0;
            splitChild(s, 0);
            root = s;
        }
        Node x = root;
        while (!x.leaf) {
            int i = lowerBound(x, item);
            Node c = x.children[i];
            if (c.n == maxKeys) {
                splitChild(x, i);
                if (cmp(item, key(x, i)) > 0) {
                    i++;
                }
                c = x.children[i];
            }
            x = c;
        }
        int i = lowerBound(x, item);
        for (int j = x.n; j > i; j--) {
            x.keys[j] = x.keys[j - 1];
        }
        x.keys[i] = item;
        x.n++;
        size++;
    }

    /** Splits the full child p.children[i] around its median; p must be non-full. */
    private void splitChild(Node p, int i) {
        Node y = p.children[i];
        Node z = newNode(y.leaf);
        z.n = t - 1;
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
        y.n = t - 1;

        for (int j = p.n; j >= i + 1; j--) {
            p.children[j + 1] = p.children[j];
        }
        p.children[i + 1] = z;
        for (int j = p.n - 1; j >= i; j--) {
            p.keys[j + 1] = p.keys[j];
        }
        p.keys[i] = mid;
        p.n++;
    }

    // ---------------------------------------------------------------- removal

    private boolean removeLocked(T item) {
        if (root == null || !containsLocked(item)) {
            return false;
        }
        T target = item;
        Node x = root;
        while (true) {
            int i = lowerBound(x, target);
            boolean found = i < x.n && cmp(key(x, i), target) == 0;
            if (found) {
                if (x.leaf) {
                    removeKeyAt(x, i);
                    break;
                }
                Node y = x.children[i];
                Node z = x.children[i + 1];
                if (y.n >= t) {
                    T pred = key(maxNode(y), maxNode(y).n - 1);
                    x.keys[i] = pred;
                    target = pred;
                    x = y;
                    continue;
                }
                if (z.n >= t) {
                    T succ = key(minNode(z), 0);
                    x.keys[i] = succ;
                    target = succ;
                    x = z;
                    continue;
                }
                mergeChildren(x, i);
                x = y;
                continue;
            }

            // Target lies in child i; make sure that child has at least t keys.
            Node c = x.children[i];
            if (c.n == t - 1) {
                Node left = i > 0 ? x.children[i - 1] : null;
                Node right = i < x.n ? x.children[i + 1] : null;
                if (left != null && left.n >= t) {
                    borrowFromLeft(x, i);
                } else if (right != null && right.n >= t) {
                    borrowFromRight(x, i);
                } else if (left != null) {
                    mergeChildren(x, i - 1);
                    c = left;
                } else {
                    mergeChildren(x, i);
                }
            }
            x = c;
        }

        if (root.n == 0) {
            if (root.leaf) {
                root = null;
            } else {
                root = root.children[0];
            }
        }
        size--;
        return true;
    }

    private void removeKeyAt(Node x, int i) {
        for (int j = i; j < x.n - 1; j++) {
            x.keys[j] = x.keys[j + 1];
        }
        x.keys[x.n - 1] = null;
        x.n--;
    }

    /** Merges p.children[i], p.keys[i] and p.children[i+1] into p.children[i]. */
    private void mergeChildren(Node p, int i) {
        Node a = p.children[i];
        Node b = p.children[i + 1];
        int an = a.n;
        int bn = b.n;
        a.keys[an] = p.keys[i];
        for (int j = 0; j < bn; j++) {
            a.keys[an + 1 + j] = b.keys[j];
        }
        if (!a.leaf) {
            for (int j = 0; j <= bn; j++) {
                a.children[an + 1 + j] = b.children[j];
            }
        }
        a.n = an + 1 + bn;

        int pn = p.n;
        for (int j = i; j < pn - 1; j++) {
            p.keys[j] = p.keys[j + 1];
        }
        p.keys[pn - 1] = null;
        for (int j = i + 1; j < pn; j++) {
            p.children[j] = p.children[j + 1];
        }
        p.children[pn] = null;
        p.n = pn - 1;
    }

    private void borrowFromLeft(Node x, int i) {
        Node c = x.children[i];
        Node l = x.children[i - 1];
        for (int j = c.n; j > 0; j--) {
            c.keys[j] = c.keys[j - 1];
        }
        if (!c.leaf) {
            for (int j = c.n + 1; j > 0; j--) {
                c.children[j] = c.children[j - 1];
            }
            c.children[0] = l.children[l.n];
            l.children[l.n] = null;
        }
        c.keys[0] = x.keys[i - 1];
        x.keys[i - 1] = l.keys[l.n - 1];
        l.keys[l.n - 1] = null;
        l.n--;
        c.n++;
    }

    private void borrowFromRight(Node x, int i) {
        Node c = x.children[i];
        Node r = x.children[i + 1];
        c.keys[c.n] = x.keys[i];
        if (!c.leaf) {
            c.children[c.n + 1] = r.children[0];
        }
        x.keys[i] = r.keys[0];
        for (int j = 0; j < r.n - 1; j++) {
            r.keys[j] = r.keys[j + 1];
        }
        r.keys[r.n - 1] = null;
        if (!r.leaf) {
            for (int j = 0; j < r.n; j++) {
                r.children[j] = r.children[j + 1];
            }
            r.children[r.n] = null;
        }
        r.n--;
        c.n++;
    }
}

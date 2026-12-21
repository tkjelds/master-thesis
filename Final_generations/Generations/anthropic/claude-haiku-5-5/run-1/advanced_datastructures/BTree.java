interface Order<T> {
    int compare(T left, T right);
}

@BTree.ThreadSafe
public class BTree<T> {
    @interface ThreadSafe {}


    private final int t;
    private final int maxKeys;
    private final Order<T> order;
    private final RWLock lock = new RWLock();
    private Node root;
    private int count;

    public BTree(int minimumDegree, Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        if (minimumDegree < 2) {
            throw new IllegalArgumentException("minimumDegree must be at least 2");
        }
        if (minimumDegree > Integer.MAX_VALUE / 2) {
            throw new IllegalArgumentException("minimumDegree capacities overflow int");
        }
        this.t = minimumDegree;
        this.maxKeys = 2 * minimumDegree - 1;
        this.order = order;
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        lock.writeLock();
        try {
            if (containsLocked(item)) {
                return false;
            }
            if (root == null) {
                root = newNode(true);
                root.keys[0] = item;
                root.n = 1;
            } else {
                if (root.n == maxKeys) {
                    Node s = newNode(false);
                    s.children[0] = root;
                    splitChild(s, 0);
                    root = s;
                }
                insertNonFull(root, item);
            }
            count++;
            return true;
        } finally {
            lock.writeUnlock();
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        lock.writeLock();
        try {
            if (!containsLocked(item)) {
                return false;
            }
            deleteLocked(item);
            count--;
            return true;
        } finally {
            lock.writeUnlock();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        lock.readLock();
        try {
            return containsLocked(item);
        } finally {
            lock.readUnlock();
        }
    }

    public T first() {
        lock.readLock();
        try {
            if (root == null) {
                throw new IllegalStateException("empty");
            }
            Node x = root;
            while (!x.leaf) {
                x = x.children[0];
            }
            return key(x, 0);
        } finally {
            lock.readUnlock();
        }
    }

    public T last() {
        lock.readLock();
        try {
            if (root == null) {
                throw new IllegalStateException("empty");
            }
            Node x = root;
            while (!x.leaf) {
                x = x.children[x.n];
            }
            return key(x, x.n - 1);
        } finally {
            lock.readUnlock();
        }
    }

    public int size() {
        lock.readLock();
        try {
            return count;
        } finally {
            lock.readUnlock();
        }
    }

    public Object[] snapshot() {
        lock.readLock();
        try {
            Object[] out = new Object[count];
            collect(root, out, 0);
            return out;
        } finally {
            lock.readUnlock();
        }
    }

    // ----- internal helpers (caller holds the appropriate lock) -----

    private static final class Node {
        final boolean leaf;
        final Object[] keys;
        final Node[] children;
        int n;

        Node(boolean leaf, int maxKeys) {
            this.leaf = leaf;
            this.keys = new Object[maxKeys];
            this.children = leaf ? null : new Node[maxKeys + 1];
        }
    }

    private Node newNode(boolean leaf) {
        return new Node(leaf, maxKeys);
    }

    @SuppressWarnings("unchecked")
    private T key(Node x, int i) {
        return (T) x.keys[i];
    }

    private int cmpKey(Node x, int i, T item) {
        return order.compare(key(x, i), item);
    }

    // First index i with keys[i] >= item.
    private int lowerBound(Node x, T item) {
        int lo = 0;
        int hi = x.n;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (cmpKey(x, mid, item) < 0) {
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
            if (i < x.n && cmpKey(x, i, item) == 0) {
                return true;
            }
            if (x.leaf) {
                return false;
            }
            x = x.children[i];
        }
        return false;
    }

    private void insertNonFull(Node x, T item) {
        while (true) {
            int i = lowerBound(x, item);
            if (x.leaf) {
                for (int j = x.n; j > i; j--) {
                    x.keys[j] = x.keys[j - 1];
                }
                x.keys[i] = item;
                x.n++;
                return;
            }
            Node c = x.children[i];
            if (c.n == maxKeys) {
                splitChild(x, i);
                if (order.compare(key(x, i), item) < 0) {
                    i++;
                }
                c = x.children[i];
            }
            x = c;
        }
    }

    // x is not full; child x.children[i] is full (2t-1 keys).
    private void splitChild(Node x, int i) {
        Node y = x.children[i];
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
        Object median = y.keys[t - 1];
        y.keys[t - 1] = null;
        y.n = t - 1;

        for (int j = x.n; j > i; j--) {
            x.children[j + 1] = x.children[j];
        }
        x.children[i + 1] = z;
        for (int j = x.n - 1; j >= i; j--) {
            x.keys[j + 1] = x.keys[j];
        }
        x.keys[i] = median;
        x.n++;
    }

    private void deleteLocked(T item) {
        Node x = root;
        while (true) {
            int i = lowerBound(x, item);
            boolean found = i < x.n && cmpKey(x, i, item) == 0;
            if (found) {
                if (x.leaf) {
                    removeKeyAt(x, i);
                    break;
                }
                Node y = x.children[i];
                Node z = x.children[i + 1];
                if (y.n >= t) {
                    x.keys[i] = removeExtreme(y, true);
                    break;
                }
                if (z.n >= t) {
                    x.keys[i] = removeExtreme(z, false);
                    break;
                }
                mergeChildren(x, i);
                x = y;
                continue;
            }
            // Key is not in x; it must be in child i (x is internal here).
            Node c = x.children[i];
            if (c.n == t - 1) {
                int ci = fillChild(x, i);
                c = x.children[ci];
            }
            x = c;
        }
        collapseRoot();
    }

    // Removes and returns the maximum (max=true) or minimum key of the subtree
    // rooted at x. x must have at least t keys or be the root.
    private Object removeExtreme(Node x, boolean max) {
        Node cur = x;
        while (true) {
            if (cur.leaf) {
                int idx = max ? cur.n - 1 : 0;
                Object k = cur.keys[idx];
                removeKeyAt(cur, idx);
                return k;
            }
            int ci = max ? cur.n : 0;
            Node c = cur.children[ci];
            if (c.n == t - 1) {
                ci = fillChild(cur, ci);
                c = cur.children[ci];
            }
            cur = c;
        }
    }

    // Ensures x.children[ci] has at least t keys; returns index of node holding its range.
    private int fillChild(Node x, int ci) {
        if (ci > 0 && x.children[ci - 1].n >= t) {
            borrowFromLeft(x, ci);
            return ci;
        }
        if (ci < x.n && x.children[ci + 1].n >= t) {
            borrowFromRight(x, ci);
            return ci;
        }
        if (ci < x.n) {
            mergeChildren(x, ci);
            return ci;
        }
        mergeChildren(x, ci - 1);
        return ci - 1;
    }

    private void borrowFromLeft(Node x, int ci) {
        Node c = x.children[ci];
        Node l = x.children[ci - 1];
        for (int j = c.n; j > 0; j--) {
            c.keys[j] = c.keys[j - 1];
        }
        c.keys[0] = x.keys[ci - 1];
        if (!c.leaf) {
            for (int j = c.n + 1; j > 0; j--) {
                c.children[j] = c.children[j - 1];
            }
            c.children[0] = l.children[l.n];
            l.children[l.n] = null;
        }
        c.n++;
        x.keys[ci - 1] = l.keys[l.n - 1];
        l.keys[l.n - 1] = null;
        l.n--;
    }

    private void borrowFromRight(Node x, int ci) {
        Node c = x.children[ci];
        Node r = x.children[ci + 1];
        c.keys[c.n] = x.keys[ci];
        if (!c.leaf) {
            c.children[c.n + 1] = r.children[0];
        }
        c.n++;
        x.keys[ci] = r.keys[0];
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
    }

    // Merges x.children[i], separator x.keys[i], and x.children[i+1] into x.children[i].
    private void mergeChildren(Node x, int i) {
        Node l = x.children[i];
        Node r = x.children[i + 1];
        l.keys[l.n] = x.keys[i];
        for (int j = 0; j < r.n; j++) {
            l.keys[l.n + 1 + j] = r.keys[j];
        }
        if (!l.leaf) {
            for (int j = 0; j <= r.n; j++) {
                l.children[l.n + 1 + j] = r.children[j];
            }
        }
        l.n += r.n + 1;

        for (int j = i; j < x.n - 1; j++) {
            x.keys[j] = x.keys[j + 1];
        }
        x.keys[x.n - 1] = null;
        for (int j = i + 1; j < x.n; j++) {
            x.children[j] = x.children[j + 1];
        }
        x.children[x.n] = null;
        x.n--;
    }

    private void removeKeyAt(Node x, int i) {
        for (int j = i; j < x.n - 1; j++) {
            x.keys[j] = x.keys[j + 1];
        }
        x.keys[x.n - 1] = null;
        x.n--;
    }

    private void collapseRoot() {
        while (root != null && root.n == 0) {
            root = root.leaf ? null : root.children[0];
        }
    }

    private static int collect(Node x, Object[] out, int pos) {
        if (x == null) {
            return pos;
        }
        for (int i = 0; i < x.n; i++) {
            if (!x.leaf) {
                pos = collect(x.children[i], out, pos);
            }
            out[pos++] = x.keys[i];
        }
        if (!x.leaf) {
            pos = collect(x.children[x.n], out, pos);
        }
        return pos;
    }

    // Writer-preferring readers-writer lock built on intrinsic monitors.
    private static final class RWLock {
        private final Object m = new Object();
        private int readers;
        private boolean writer;
        private int waitingWriters;

        void readLock() {
            synchronized (m) {
                boolean interrupted = false;
                while (writer || waitingWriters > 0) {
                    try {
                        m.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                readers++;
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        void readUnlock() {
            synchronized (m) {
                readers--;
                if (readers == 0) {
                    m.notifyAll();
                }
            }
        }

        void writeLock() {
            synchronized (m) {
                waitingWriters++;
                boolean interrupted = false;
                while (writer || readers > 0) {
                    try {
                        m.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                waitingWriters--;
                writer = true;
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        void writeUnlock() {
            synchronized (m) {
                writer = false;
                m.notifyAll();
            }
        }
    }
}

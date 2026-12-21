import java.util.Objects;

interface Order<T> {
    int compare(T left, T right);
}

@BTree.ThreadSafe
public class BTree<T> {
    @interface ThreadSafe {}


    private static final class Node {
        final Object[] keys;
        final Node[] children; // null for leaves
        final boolean leaf;
        int n;
        private boolean held;

        Node(int keyCap, int childCap, boolean leaf) {
            this.keys = new Object[keyCap];
            this.children = leaf ? null : new Node[childCap];
            this.leaf = leaf;
        }

        // Hand-over-hand lock built from a monitor, wait and notifyAll.
        void lock() {
            boolean interrupted = false;
            synchronized (this) {
                while (held) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                held = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void unlock() {
            synchronized (this) {
                held = false;
                notifyAll();
            }
        }
    }

    private final int t;
    private final int maxKeys;
    private final Order<T> order;

    // Anchor node: children[0] is the root (null while the tree is empty).
    private final Node head;

    private final Object countLock = new Object();
    private volatile int count;

    // Gate: snapshots wait for in-flight updates to drain and hold off new ones.
    private final Object gate = new Object();
    private int activeWriters;
    private int waitingSnapshots;
    private boolean snapshotting;

    public BTree(int minimumDegree, Order<T> order) {
        if (minimumDegree < 2 || minimumDegree > Integer.MAX_VALUE / 2) {
            throw new IllegalArgumentException("invalid minimumDegree");
        }
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.t = minimumDegree;
        this.maxKeys = 2 * minimumDegree - 1;
        this.order = order;
        this.head = new Node(0, 1, false);
    }

    // ---------------------------------------------------------------- helpers

    @SuppressWarnings("unchecked")
    private T key(Node x, int i) {
        return (T) x.keys[i];
    }

    private Node newNode(boolean leaf) {
        return new Node(maxKeys, maxKeys + 1, leaf);
    }

    // returns index if found, else -(insertionPoint)-1
    private int search(Node x, T item) {
        int lo = 0, hi = x.n;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            int c = order.compare(item, key(x, mid));
            if (c == 0) {
                return mid;
            }
            if (c < 0) {
                hi = mid;
            } else {
                lo = mid + 1;
            }
        }
        return -(lo + 1);
    }

    private void incCount() {
        synchronized (countLock) {
            count = count + 1;
        }
    }

    private void decCount() {
        synchronized (countLock) {
            count = count - 1;
        }
    }

    private void writerEnter() {
        boolean interrupted = false;
        synchronized (gate) {
            while (snapshotting || waitingSnapshots > 0) {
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

    private void writerExit() {
        synchronized (gate) {
            activeWriters--;
            if (activeWriters == 0) {
                gate.notifyAll();
            }
        }
    }

    private void snapshotEnter() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingSnapshots++;
            while (snapshotting || activeWriters > 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingSnapshots--;
            snapshotting = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void snapshotExit() {
        synchronized (gate) {
            snapshotting = false;
            gate.notifyAll();
        }
    }

    // ---------------------------------------------------------------- structure ops (nodes locked by caller)

    private void split(Node p, int i, Node c) {
        Node r = newNode(c.leaf);
        for (int j = 0; j < t - 1; j++) {
            r.keys[j] = c.keys[t + j];
            c.keys[t + j] = null;
        }
        if (!c.leaf) {
            for (int j = 0; j < t; j++) {
                r.children[j] = c.children[t + j];
                c.children[t + j] = null;
            }
        }
        r.n = t - 1;
        Object med = c.keys[t - 1];
        c.keys[t - 1] = null;
        c.n = t - 1;
        for (int j = p.n; j > i; j--) {
            p.keys[j] = p.keys[j - 1];
        }
        for (int j = p.n + 1; j > i + 1; j--) {
            p.children[j] = p.children[j - 1];
        }
        p.keys[i] = med;
        p.children[i + 1] = r;
        p.n++;
    }

    private void borrowLeft(Node p, int ci, Node l, Node c) {
        for (int j = c.n; j > 0; j--) {
            c.keys[j] = c.keys[j - 1];
        }
        if (!c.leaf) {
            for (int j = c.n + 1; j > 0; j--) {
                c.children[j] = c.children[j - 1];
            }
        }
        c.keys[0] = p.keys[ci - 1];
        if (!c.leaf) {
            c.children[0] = l.children[l.n];
            l.children[l.n] = null;
        }
        p.keys[ci - 1] = l.keys[l.n - 1];
        l.keys[l.n - 1] = null;
        l.n--;
        c.n++;
    }

    private void borrowRight(Node p, int ci, Node c, Node r) {
        c.keys[c.n] = p.keys[ci];
        if (!c.leaf) {
            c.children[c.n + 1] = r.children[0];
        }
        p.keys[ci] = r.keys[0];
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

    // merges left, separator p.keys[idx], right into left; removes them from p
    private void mergeInto(Node p, int idx, Node left, Node right) {
        left.keys[left.n] = p.keys[idx];
        for (int j = 0; j < right.n; j++) {
            left.keys[left.n + 1 + j] = right.keys[j];
        }
        if (!left.leaf) {
            for (int j = 0; j <= right.n; j++) {
                left.children[left.n + 1 + j] = right.children[j];
            }
        }
        left.n += right.n + 1;
        for (int j = idx; j < p.n - 1; j++) {
            p.keys[j] = p.keys[j + 1];
            p.children[j + 1] = p.children[j + 2];
        }
        p.keys[p.n - 1] = null;
        p.children[p.n] = null;
        p.n--;
    }

    private void removeKey(Node x, int i) {
        for (int j = i; j < x.n - 1; j++) {
            x.keys[j] = x.keys[j + 1];
        }
        x.keys[x.n - 1] = null;
        x.n--;
    }

    // p and c locked, c has t-1 keys, p has at least one key.
    // Returns the node (locked) to continue into, with at least t keys; other locks released (except p).
    private Node fixChild(Node p, int ci, Node c) {
        Node l = null;
        if (ci > 0) {
            l = p.children[ci - 1];
            l.lock();
            if (l.n >= t) {
                borrowLeft(p, ci, l, c);
                l.unlock();
                return c;
            }
        }
        Node r = null;
        if (ci < p.n) {
            r = p.children[ci + 1];
            r.lock();
            if (r.n >= t) {
                borrowRight(p, ci, c, r);
                r.unlock();
                if (l != null) {
                    l.unlock();
                }
                return c;
            }
        }
        if (l != null) {
            mergeInto(p, ci - 1, l, c);
            c.unlock();
            if (r != null) {
                r.unlock();
            }
            return l;
        }
        mergeInto(p, ci, c, r);
        r.unlock();
        return c;
    }

    // n locked with at least t keys; removes and returns max/min of its subtree, unlocking everything it locks.
    private T extract(Node n, boolean max) {
        while (!n.leaf) {
            int ci = max ? n.n : 0;
            Node c = n.children[ci];
            c.lock();
            if (c.n < t) {
                c = fixChild(n, ci, c);
            }
            n.unlock();
            n = c;
        }
        int idx = max ? n.n - 1 : 0;
        T k = key(n, idx);
        removeKey(n, idx);
        n.unlock();
        return k;
    }

    // ---------------------------------------------------------------- public API

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        writerEnter();
        try {
            return doAdd(item);
        } finally {
            writerExit();
        }
    }

    private boolean doAdd(T item) {
        head.lock();
        Node root = head.children[0];
        if (root == null) {
            root = newNode(true);
            head.children[0] = root;
        }
        root.lock();
        Node cur;
        if (root.n == maxKeys) {
            Node nr = newNode(false);
            nr.children[0] = root;
            split(nr, 0, root);
            head.children[0] = nr;
            nr.lock();
            head.unlock();
            root.unlock();
            cur = nr;
        } else {
            head.unlock();
            cur = root;
        }
        while (true) {
            int r = search(cur, item);
            if (r >= 0) {
                cur.unlock();
                return false;
            }
            int i = -(r + 1);
            if (cur.leaf) {
                for (int j = cur.n; j > i; j--) {
                    cur.keys[j] = cur.keys[j - 1];
                }
                cur.keys[i] = item;
                cur.n++;
                incCount();
                cur.unlock();
                return true;
            }
            Node c = cur.children[i];
            c.lock();
            if (c.n == maxKeys) {
                split(cur, i, c);
                int cmp = order.compare(item, key(cur, i));
                if (cmp == 0) {
                    c.unlock();
                    cur.unlock();
                    return false;
                }
                if (cmp > 0) {
                    Node right = cur.children[i + 1];
                    right.lock();
                    c.unlock();
                    c = right;
                }
            }
            cur.unlock();
            cur = c;
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        writerEnter();
        try {
            return doRemove(item);
        } finally {
            writerExit();
        }
    }

    private boolean doRemove(T item) {
        head.lock();
        Node root = head.children[0];
        if (root == null) {
            head.unlock();
            return false;
        }
        root.lock();
        Node anchor = head;
        if (root.leaf || root.n >= 2) {
            head.unlock();
            anchor = null;
        }
        Node cur = root;
        while (true) {
            int r = search(cur, item);
            if (cur.leaf) {
                if (r < 0) {
                    cur.unlock();
                    return false;
                }
                removeKey(cur, r);
                decCount();
                cur.unlock();
                return true;
            }
            if (r >= 0) {
                Node y = cur.children[r];
                y.lock();
                if (y.n >= t) {
                    if (anchor != null) {
                        anchor.unlock();
                        anchor = null;
                    }
                    T pred = extract(y, true);
                    cur.keys[r] = pred;
                    decCount();
                    cur.unlock();
                    return true;
                }
                Node z = cur.children[r + 1];
                z.lock();
                if (z.n >= t) {
                    y.unlock();
                    if (anchor != null) {
                        anchor.unlock();
                        anchor = null;
                    }
                    T succ = extract(z, false);
                    cur.keys[r] = succ;
                    decCount();
                    cur.unlock();
                    return true;
                }
                mergeInto(cur, r, y, z);
                z.unlock();
                if (cur.n == 0) {
                    head.children[0] = y;
                }
                cur.unlock();
                if (anchor != null) {
                    anchor.unlock();
                    anchor = null;
                }
                cur = y;
                continue;
            }
            int ci = -(r + 1);
            Node c = cur.children[ci];
            c.lock();
            if (c.n < t) {
                c = fixChild(cur, ci, c);
            }
            if (cur.n == 0) {
                head.children[0] = c;
            }
            cur.unlock();
            if (anchor != null) {
                anchor.unlock();
                anchor = null;
            }
            cur = c;
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        head.lock();
        Node cur = head.children[0];
        if (cur == null) {
            head.unlock();
            return false;
        }
        cur.lock();
        head.unlock();
        while (true) {
            int r = search(cur, item);
            if (r >= 0) {
                cur.unlock();
                return true;
            }
            if (cur.leaf) {
                cur.unlock();
                return false;
            }
            Node c = cur.children[-(r + 1)];
            c.lock();
            cur.unlock();
            cur = c;
        }
    }

    public T first() {
        return extreme(true);
    }

    public T last() {
        return extreme(false);
    }

    private T extreme(boolean min) {
        head.lock();
        Node cur = head.children[0];
        if (cur == null) {
            head.unlock();
            throw new IllegalStateException("empty");
        }
        cur.lock();
        head.unlock();
        if (cur.n == 0) {
            cur.unlock();
            throw new IllegalStateException("empty");
        }
        while (!cur.leaf) {
            Node c = cur.children[min ? 0 : cur.n];
            c.lock();
            cur.unlock();
            cur = c;
        }
        T result = key(cur, min ? 0 : cur.n - 1);
        cur.unlock();
        return result;
    }

    public int size() {
        return count;
    }

    public Object[] snapshot() {
        snapshotEnter();
        try {
            Object[] out = new Object[count];
            Node root = head.children[0];
            if (root != null) {
                fill(root, out, new int[] {0});
            }
            return out;
        } finally {
            snapshotExit();
        }
    }

    private void fill(Node x, Object[] out, int[] pos) {
        for (int i = 0; i < x.n; i++) {
            if (!x.leaf) {
                fill(x.children[i], out, pos);
            }
            out[pos[0]++] = x.keys[i];
        }
        if (!x.leaf) {
            fill(x.children[x.n], out, pos);
        }
    }
}

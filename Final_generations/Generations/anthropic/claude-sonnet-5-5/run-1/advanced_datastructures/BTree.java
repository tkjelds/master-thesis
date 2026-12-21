interface Order<T> {
    int compare(T left, T right);
}

@BTree.ThreadSafe
@SuppressWarnings("unchecked")
public class BTree<T> {
    @interface ThreadSafe {}


    /* Per-operation context: records interrupts so waits never spin. */
    private static final class Op {
        boolean interrupted;

        void finish() {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /* Exclusive latch built from an intrinsic monitor with wait/notifyAll. */
    private static class Latch {
        private boolean held;

        final void lock(Op op) {
            synchronized (this) {
                while (held) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        op.interrupted = true;
                    }
                }
                held = true;
            }
        }

        final void unlock() {
            synchronized (this) {
                held = false;
                notifyAll();
            }
        }
    }

    private static final class Node extends Latch {
        final boolean leaf;
        int n;
        Object[] keys;
        Node[] children;

        Node(boolean leaf, int cap) {
            this.leaf = leaf;
            keys = new Object[cap];
            if (!leaf) {
                children = new Node[cap + 1];
            }
        }

        void reserve(int newN, int maxKeys) {
            if (keys.length >= newN) {
                return;
            }
            int cap = (int) Math.min((long) maxKeys, Math.max((long) newN, 2L * keys.length));
            Object[] nk = new Object[cap];
            System.arraycopy(keys, 0, nk, 0, n);
            keys = nk;
            if (!leaf) {
                Node[] nc = new Node[cap + 1];
                System.arraycopy(children, 0, nc, 0, n + 1);
                children = nc;
            }
        }
    }

    /*
     * Gate: ordinary updates enter in shared mode (and run concurrently using
     * node-level lock coupling). size and snapshot enter exclusively so they
     * observe a state with no update in flight.
     */
    private static final class Gate {
        private int shared;
        private int waitingExclusive;
        private boolean exclusive;

        void enterShared(Op op) {
            synchronized (this) {
                while (exclusive || waitingExclusive > 0) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        op.interrupted = true;
                    }
                }
                shared++;
            }
        }

        void exitShared() {
            synchronized (this) {
                shared--;
                if (shared == 0) {
                    notifyAll();
                }
            }
        }

        void enterExclusive(Op op) {
            synchronized (this) {
                waitingExclusive++;
                while (exclusive || shared > 0) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        op.interrupted = true;
                    }
                }
                waitingExclusive--;
                exclusive = true;
            }
        }

        void exitExclusive() {
            synchronized (this) {
                exclusive = false;
                notifyAll();
            }
        }
    }

    private final int t;
    private final int maxKeys;
    private final int initCap;
    private final Order<T> order;
    private final Latch head = new Latch();
    private final Gate gate = new Gate();
    private final Object sizeLock = new Object();
    private Node root; // guarded by head
    private int count; // guarded by sizeLock

    public BTree(int minimumDegree, Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        if (minimumDegree < 2 || minimumDegree > Integer.MAX_VALUE / 2) {
            throw new IllegalArgumentException("minimumDegree");
        }
        this.t = minimumDegree;
        this.maxKeys = 2 * minimumDegree - 1;
        this.initCap = Math.min(maxKeys, 4);
        this.order = order;
        this.root = new Node(true, initCap);
    }

    private int search(Node nd, T item) {
        int lo = 0;
        int hi = nd.n - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int c = order.compare(item, (T) nd.keys[mid]);
            if (c == 0) {
                return mid;
            }
            if (c < 0) {
                hi = mid - 1;
            } else {
                lo = mid + 1;
            }
        }
        return -(lo + 1);
    }

    private void bump(int delta) {
        synchronized (sizeLock) {
            count += delta;
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        Op op = new Op();
        try {
            head.lock(op);
            Node cur = root;
            cur.lock(op);
            head.unlock();
            while (true) {
                int i = search(cur, item);
                if (i >= 0) {
                    cur.unlock();
                    return true;
                }
                if (cur.leaf) {
                    cur.unlock();
                    return false;
                }
                Node c = cur.children[-i - 1];
                c.lock(op);
                cur.unlock();
                cur = c;
            }
        } finally {
            op.finish();
        }
    }

    public T first() {
        return edge(true);
    }

    public T last() {
        return edge(false);
    }

    private T edge(boolean min) {
        Op op = new Op();
        try {
            head.lock(op);
            Node cur = root;
            cur.lock(op);
            head.unlock();
            if (cur.n == 0) {
                cur.unlock();
                throw new IllegalStateException("empty");
            }
            while (!cur.leaf) {
                Node c = cur.children[min ? 0 : cur.n];
                c.lock(op);
                cur.unlock();
                cur = c;
            }
            T r = (T) cur.keys[min ? 0 : cur.n - 1];
            cur.unlock();
            return r;
        } finally {
            op.finish();
        }
    }

    public int size() {
        Op op = new Op();
        gate.enterExclusive(op);
        try {
            synchronized (sizeLock) {
                return count;
            }
        } finally {
            gate.exitExclusive();
            op.finish();
        }
    }

    public Object[] snapshot() {
        Op op = new Op();
        gate.enterExclusive(op);
        try {
            int c;
            synchronized (sizeLock) {
                c = count;
            }
            Object[] out = new Object[c];
            fill(root, out, 0);
            return out;
        } finally {
            gate.exitExclusive();
            op.finish();
        }
    }

    private int fill(Node nd, Object[] out, int pos) {
        if (nd.leaf) {
            for (int j = 0; j < nd.n; j++) {
                out[pos++] = nd.keys[j];
            }
            return pos;
        }
        for (int j = 0; j < nd.n; j++) {
            pos = fill(nd.children[j], out, pos);
            out[pos++] = nd.keys[j];
        }
        return fill(nd.children[nd.n], out, pos);
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        Op op = new Op();
        gate.enterShared(op);
        try {
            boolean r = addImpl(item, op);
            if (r) {
                bump(1);
            }
            return r;
        } finally {
            gate.exitShared();
            op.finish();
        }
    }

    private boolean addImpl(T item, Op op) {
        head.lock(op);
        Node cur = root;
        cur.lock(op);
        if (cur.n == maxKeys) {
            Node nr = new Node(false, initCap);
            nr.lock(op);
            nr.children[0] = cur;
            splitChild(nr, 0);
            root = nr;
            cur.unlock();
            cur = nr;
        }
        head.unlock();
        while (true) {
            int i = search(cur, item);
            if (i >= 0) {
                cur.unlock();
                return false;
            }
            i = -i - 1;
            if (cur.leaf) {
                cur.reserve(cur.n + 1, maxKeys);
                System.arraycopy(cur.keys, i, cur.keys, i + 1, cur.n - i);
                cur.keys[i] = item;
                cur.n++;
                cur.unlock();
                return true;
            }
            Node c = cur.children[i];
            c.lock(op);
            if (c.n == maxKeys) {
                splitChild(cur, i);
                int cmp = order.compare(item, (T) cur.keys[i]);
                if (cmp == 0) {
                    c.unlock();
                    cur.unlock();
                    return false;
                }
                if (cmp > 0) {
                    Node r = cur.children[i + 1];
                    r.lock(op);
                    c.unlock();
                    c = r;
                }
            }
            cur.unlock();
            cur = c;
        }
    }

    // parent locked and non-full; parent.children[i] locked and full.
    private void splitChild(Node parent, int i) {
        Node child = parent.children[i];
        Node right = new Node(child.leaf, t - 1);
        System.arraycopy(child.keys, t, right.keys, 0, t - 1);
        if (!child.leaf) {
            System.arraycopy(child.children, t, right.children, 0, t);
            for (int j = t; j <= maxKeys; j++) {
                child.children[j] = null;
            }
        }
        right.n = t - 1;
        Object median = child.keys[t - 1];
        for (int j = t - 1; j < maxKeys; j++) {
            child.keys[j] = null;
        }
        child.n = t - 1;
        parent.reserve(parent.n + 1, maxKeys);
        System.arraycopy(parent.keys, i, parent.keys, i + 1, parent.n - i);
        System.arraycopy(parent.children, i + 1, parent.children, i + 2, parent.n - i);
        parent.keys[i] = median;
        parent.children[i + 1] = right;
        parent.n++;
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        Op op = new Op();
        gate.enterShared(op);
        try {
            boolean r = removeImpl(item, op);
            if (r) {
                bump(-1);
            }
            return r;
        } finally {
            gate.exitShared();
            op.finish();
        }
    }

    private boolean removeImpl(T item, Op op) {
        head.lock(op);
        Node cur = root;
        cur.lock(op);
        boolean hh = true;
        while (true) {
            int i = search(cur, item);
            if (cur.leaf) {
                boolean found = i >= 0;
                if (found) {
                    System.arraycopy(cur.keys, i + 1, cur.keys, i, cur.n - i - 1);
                    cur.n--;
                    cur.keys[cur.n] = null;
                }
                cur.unlock();
                if (hh) {
                    head.unlock();
                }
                return found;
            }
            if (i >= 0) {
                Node left = cur.children[i];
                left.lock(op);
                if (left.n >= t) {
                    if (hh) {
                        head.unlock();
                        hh = false;
                    }
                    Object p = removeMax(left, op);
                    cur.keys[i] = p;
                    cur.unlock();
                    return true;
                }
                Node right = cur.children[i + 1];
                right.lock(op);
                if (right.n >= t) {
                    left.unlock();
                    if (hh) {
                        head.unlock();
                        hh = false;
                    }
                    Object s = removeMin(right, op);
                    cur.keys[i] = s;
                    cur.unlock();
                    return true;
                }
                mergeInto(cur, i, left, right);
                right.unlock();
                if (hh) {
                    if (cur.n == 0) {
                        root = left;
                    }
                    head.unlock();
                    hh = false;
                }
                cur.unlock();
                cur = left;
            } else {
                i = -i - 1;
                Node c = ensureChild(cur, i, op);
                if (hh) {
                    if (cur.n == 0) {
                        root = c;
                    }
                    head.unlock();
                    hh = false;
                }
                cur.unlock();
                cur = c;
            }
        }
    }

    // nd locked with at least t keys. Removes and returns its subtree maximum; unlocks everything.
    private Object removeMax(Node nd, Op op) {
        while (!nd.leaf) {
            Node c = ensureChild(nd, nd.n, op);
            nd.unlock();
            nd = c;
        }
        nd.n--;
        Object k = nd.keys[nd.n];
        nd.keys[nd.n] = null;
        nd.unlock();
        return k;
    }

    private Object removeMin(Node nd, Op op) {
        while (!nd.leaf) {
            Node c = ensureChild(nd, 0, op);
            nd.unlock();
            nd = c;
        }
        Object k = nd.keys[0];
        System.arraycopy(nd.keys, 1, nd.keys, 0, nd.n - 1);
        nd.n--;
        nd.keys[nd.n] = null;
        nd.unlock();
        return k;
    }

    // parent locked. Returns locked child i with at least t keys; other locks released.
    private Node ensureChild(Node parent, int i, Op op) {
        Node c = parent.children[i];
        c.lock(op);
        if (c.n >= t) {
            return c;
        }
        Node left = null;
        Node right = null;
        if (i > 0) {
            left = parent.children[i - 1];
            left.lock(op);
            if (left.n >= t) {
                borrowFromLeft(parent, i, left, c);
                left.unlock();
                return c;
            }
        }
        if (i < parent.n) {
            right = parent.children[i + 1];
            right.lock(op);
            if (right.n >= t) {
                borrowFromRight(parent, i, c, right);
                right.unlock();
                if (left != null) {
                    left.unlock();
                }
                return c;
            }
        }
        if (left != null) {
            mergeInto(parent, i - 1, left, c);
            c.unlock();
            if (right != null) {
                right.unlock();
            }
            return left;
        }
        mergeInto(parent, i, c, right);
        right.unlock();
        return c;
    }

    private void borrowFromLeft(Node parent, int i, Node left, Node c) {
        c.reserve(c.n + 1, maxKeys);
        System.arraycopy(c.keys, 0, c.keys, 1, c.n);
        if (!c.leaf) {
            System.arraycopy(c.children, 0, c.children, 1, c.n + 1);
            c.children[0] = left.children[left.n];
            left.children[left.n] = null;
        }
        c.keys[0] = parent.keys[i - 1];
        parent.keys[i - 1] = left.keys[left.n - 1];
        left.keys[left.n - 1] = null;
        left.n--;
        c.n++;
    }

    private void borrowFromRight(Node parent, int i, Node c, Node right) {
        c.reserve(c.n + 1, maxKeys);
        c.keys[c.n] = parent.keys[i];
        if (!c.leaf) {
            c.children[c.n + 1] = right.children[0];
        }
        c.n++;
        parent.keys[i] = right.keys[0];
        System.arraycopy(right.keys, 1, right.keys, 0, right.n - 1);
        right.keys[right.n - 1] = null;
        if (!right.leaf) {
            System.arraycopy(right.children, 1, right.children, 0, right.n);
            right.children[right.n] = null;
        }
        right.n--;
    }

    // a = parent.children[idx], b = parent.children[idx+1]; all locked.
    private void mergeInto(Node parent, int idx, Node a, Node b) {
        a.reserve(a.n + b.n + 1, maxKeys);
        a.keys[a.n] = parent.keys[idx];
        System.arraycopy(b.keys, 0, a.keys, a.n + 1, b.n);
        if (!a.leaf) {
            System.arraycopy(b.children, 0, a.children, a.n + 1, b.n + 1);
        }
        a.n += b.n + 1;
        System.arraycopy(parent.keys, idx + 1, parent.keys, idx, parent.n - idx - 1);
        parent.keys[parent.n - 1] = null;
        System.arraycopy(parent.children, idx + 2, parent.children, idx + 1, parent.n - idx - 1);
        parent.children[parent.n] = null;
        parent.n--;
    }
}

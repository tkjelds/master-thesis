import java.io.Serializable;

interface Order<T> {
    int compare(T left, T right);
}

@BTree.ThreadSafe
public class BTree<T> {
    @interface ThreadSafe {}


    /** Simple non-reentrant latch built on an intrinsic monitor (allows hand-over-hand locking). */
    private static class Latch {
        private boolean held;

        final void lock() {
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

        final void unlock() {
            synchronized (this) {
                held = false;
                notifyAll();
            }
        }
    }

    private static final class Anchor extends Latch {
        Node root;
    }

    private static final class Node extends Latch {
        Object[] keys;
        Node[] children;
        int n;
        final boolean leaf;

        Node(boolean leaf, int cap) {
            this.leaf = leaf;
            this.keys = new Object[cap];
            this.children = leaf ? null : new Node[cap + 1];
        }
    }

    private final int t;
    private final int maxKeys;
    private final Order<T> order;
    private final Anchor anchor = new Anchor();

    private final Object countLock = new Object();
    private int count;

    private final Object gate = new Object();
    private int activeWriters;
    private int pendingSnapshots;
    private boolean snapshotActive;

    public BTree(int minimumDegree, Order<T> order) {
        if (minimumDegree < 2 || minimumDegree > Integer.MAX_VALUE / 2) {
            throw new IllegalArgumentException("invalid minimum degree");
        }
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.t = minimumDegree;
        this.maxKeys = 2 * minimumDegree - 1;
        this.order = order;
        this.anchor.root = newNode(true, 0);
    }

    // ---------------------------------------------------------------- gate

    private void enterWriter() {
        boolean interrupted = false;
        synchronized (gate) {
            while (snapshotActive || pendingSnapshots > 0) {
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

    private void exitWriter() {
        synchronized (gate) {
            activeWriters--;
            if (activeWriters == 0) {
                gate.notifyAll();
            }
        }
    }

    private void beginSnapshot() {
        boolean interrupted = false;
        synchronized (gate) {
            pendingSnapshots++;
            while (snapshotActive) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            snapshotActive = true;
            pendingSnapshots--;
            while (activeWriters > 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void endSnapshot() {
        synchronized (gate) {
            snapshotActive = false;
            gate.notifyAll();
        }
    }

    private void bump(int d) {
        synchronized (countLock) {
            count += d;
        }
    }

    // ------------------------------------------------------------- helpers

    private Node newNode(boolean leaf, int needed) {
        int cap = Math.max(needed, Math.min(maxKeys, 4));
        return new Node(leaf, cap);
    }

    private void ensure(Node node, int need) {
        if (node.keys.length >= need) {
            return;
        }
        long nl = Math.max(2L * node.keys.length, (long) need);
        if (nl > maxKeys) {
            nl = maxKeys;
        }
        int len = (int) nl;
        Object[] nk = new Object[len];
        System.arraycopy(node.keys, 0, nk, 0, node.keys.length);
        node.keys = nk;
        if (!node.leaf) {
            Node[] nc = new Node[len + 1];
            System.arraycopy(node.children, 0, nc, 0, node.children.length);
            node.children = nc;
        }
    }

    @SuppressWarnings("unchecked")
    private int search(Node node, T item) {
        int lo = 0;
        int hi = node.n - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int c = order.compare(item, (T) node.keys[mid]);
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

    private void insertKey(Node leaf, int pos, Object item) {
        ensure(leaf, leaf.n + 1);
        System.arraycopy(leaf.keys, pos, leaf.keys, pos + 1, leaf.n - pos);
        leaf.keys[pos] = item;
        leaf.n++;
    }

    private void removeKey(Node leaf, int i) {
        System.arraycopy(leaf.keys, i + 1, leaf.keys, i, leaf.n - i - 1);
        leaf.keys[leaf.n - 1] = null;
        leaf.n--;
    }

    /** parent is locked and not full; child is locked and full. */
    private void splitChild(Node parent, int idx, Node child) {
        Node sib = newNode(child.leaf, t - 1);
        sib.n = t - 1;
        System.arraycopy(child.keys, t, sib.keys, 0, t - 1);
        if (!child.leaf) {
            System.arraycopy(child.children, t, sib.children, 0, t);
        }
        Object median = child.keys[t - 1];
        for (int j = t - 1; j <= 2 * t - 2; j++) {
            child.keys[j] = null;
        }
        if (!child.leaf) {
            for (int j = t; j <= 2 * t - 1; j++) {
                child.children[j] = null;
            }
        }
        child.n = t - 1;
        ensure(parent, parent.n + 1);
        System.arraycopy(parent.keys, idx, parent.keys, idx + 1, parent.n - idx);
        System.arraycopy(parent.children, idx + 1, parent.children, idx + 2, parent.n - idx);
        parent.keys[idx] = median;
        parent.children[idx + 1] = sib;
        parent.n++;
    }

    private void borrowFromLeft(Node parent, int pos, Node child, Node left) {
        ensure(child, child.n + 1);
        System.arraycopy(child.keys, 0, child.keys, 1, child.n);
        if (!child.leaf) {
            System.arraycopy(child.children, 0, child.children, 1, child.n + 1);
        }
        child.keys[0] = parent.keys[pos - 1];
        if (!child.leaf) {
            child.children[0] = left.children[left.n];
            left.children[left.n] = null;
        }
        parent.keys[pos - 1] = left.keys[left.n - 1];
        left.keys[left.n - 1] = null;
        left.n--;
        child.n++;
    }

    private void borrowFromRight(Node parent, int pos, Node child, Node right) {
        ensure(child, child.n + 1);
        child.keys[child.n] = parent.keys[pos];
        if (!child.leaf) {
            child.children[child.n + 1] = right.children[0];
        }
        parent.keys[pos] = right.keys[0];
        System.arraycopy(right.keys, 1, right.keys, 0, right.n - 1);
        right.keys[right.n - 1] = null;
        if (!right.leaf) {
            System.arraycopy(right.children, 1, right.children, 0, right.n);
            right.children[right.n] = null;
        }
        right.n--;
        child.n++;
    }

    /** Merges R and separator parent.keys[idx] into L; removes them from parent. */
    private void merge(Node parent, int idx, Node l, Node r) {
        ensure(l, l.n + r.n + 1);
        l.keys[l.n] = parent.keys[idx];
        System.arraycopy(r.keys, 0, l.keys, l.n + 1, r.n);
        if (!l.leaf) {
            System.arraycopy(r.children, 0, l.children, l.n + 1, r.n + 1);
        }
        l.n += r.n + 1;
        System.arraycopy(parent.keys, idx + 1, parent.keys, idx, parent.n - idx - 1);
        parent.keys[parent.n - 1] = null;
        System.arraycopy(parent.children, idx + 2, parent.children, idx + 1, parent.n - idx - 1);
        parent.children[parent.n] = null;
        parent.n--;
    }

    /**
     * parent and child locked, child.n == t-1, parent.n >= 1.
     * Returns the locked node to descend into; all other nodes locked here are unlocked
     * (parent stays locked).
     */
    private Node fixChild(Node parent, int pos, Node child) {
        Node left = pos > 0 ? parent.children[pos - 1] : null;
        if (left != null) {
            left.lock();
            if (left.n >= t) {
                borrowFromLeft(parent, pos, child, left);
                left.unlock();
                return child;
            }
        }
        Node right = pos < parent.n ? parent.children[pos + 1] : null;
        if (right != null) {
            right.lock();
            if (right.n >= t) {
                borrowFromRight(parent, pos, child, right);
                right.unlock();
                if (left != null) {
                    left.unlock();
                }
                return child;
            }
        }
        if (left != null) {
            merge(parent, pos - 1, left, child);
            child.unlock();
            if (right != null) {
                right.unlock();
            }
            return left;
        } else {
            merge(parent, pos, child, right);
            right.unlock();
            return child;
        }
    }

    /** x locked, y = x.children[i] locked with y.n >= t. Leaves x locked, unlocks the rest. */
    private void takePredecessor(Node x, int i, Node y) {
        Node node = y;
        while (!node.leaf) {
            int idx = node.n;
            Node child = node.children[idx];
            child.lock();
            if (child.n < t) {
                Node left = node.children[idx - 1];
                left.lock();
                if (left.n >= t) {
                    borrowFromLeft(node, idx, child, left);
                    left.unlock();
                } else {
                    merge(node, idx - 1, left, child);
                    child.unlock();
                    child = left;
                }
            }
            node.unlock();
            node = child;
        }
        x.keys[i] = node.keys[node.n - 1];
        node.keys[node.n - 1] = null;
        node.n--;
        bump(-1);
        node.unlock();
    }

    /** x locked, z = x.children[i+1] locked with z.n >= t. Leaves x locked, unlocks the rest. */
    private void takeSuccessor(Node x, int i, Node z) {
        Node node = z;
        while (!node.leaf) {
            Node child = node.children[0];
            child.lock();
            if (child.n < t) {
                Node right = node.children[1];
                right.lock();
                if (right.n >= t) {
                    borrowFromRight(node, 0, child, right);
                } else {
                    merge(node, 0, child, right);
                }
                right.unlock();
            }
            node.unlock();
            node = child;
        }
        x.keys[i] = node.keys[0];
        System.arraycopy(node.keys, 1, node.keys, 0, node.n - 1);
        node.keys[node.n - 1] = null;
        node.n--;
        bump(-1);
        node.unlock();
    }

    // ---------------------------------------------------------- operations

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        enterWriter();
        try {
            return doAdd(item);
        } finally {
            exitWriter();
        }
    }

    @SuppressWarnings("unchecked")
    private boolean doAdd(T item) {
        anchor.lock();
        boolean ah = true;
        Node cur = anchor.root;
        cur.lock();
        if (cur.n == maxKeys) {
            Node nr = newNode(false, 1);
            nr.lock();
            nr.children[0] = cur;
            splitChild(nr, 0, cur);
            anchor.root = nr;
            cur.unlock();
            cur = nr;
        }
        while (true) {
            int r = search(cur, item);
            if (r >= 0) {
                cur.unlock();
                if (ah) {
                    anchor.unlock();
                }
                return false;
            }
            int pos = -(r + 1);
            if (cur.leaf) {
                insertKey(cur, pos, item);
                bump(1);
                cur.unlock();
                if (ah) {
                    anchor.unlock();
                }
                return true;
            }
            Node child = cur.children[pos];
            child.lock();
            if (child.n == maxKeys) {
                splitChild(cur, pos, child);
                int c = order.compare(item, (T) cur.keys[pos]);
                if (c == 0) {
                    child.unlock();
                    cur.unlock();
                    if (ah) {
                        anchor.unlock();
                    }
                    return false;
                }
                if (c > 0) {
                    Node sib = cur.children[pos + 1];
                    sib.lock();
                    child.unlock();
                    child = sib;
                }
            }
            if (ah) {
                anchor.unlock();
                ah = false;
            }
            cur.unlock();
            cur = child;
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        enterWriter();
        try {
            return doRemove(item);
        } finally {
            exitWriter();
        }
    }

    private boolean doRemove(T item) {
        anchor.lock();
        boolean ah = true;
        Node cur = anchor.root;
        cur.lock();
        while (true) {
            int r = search(cur, item);
            if (r >= 0) {
                int i = r;
                if (cur.leaf) {
                    removeKey(cur, i);
                    bump(-1);
                    cur.unlock();
                    if (ah) {
                        anchor.unlock();
                    }
                    return true;
                }
                Node y = cur.children[i];
                y.lock();
                if (y.n >= t) {
                    takePredecessor(cur, i, y);
                    cur.unlock();
                    if (ah) {
                        anchor.unlock();
                    }
                    return true;
                }
                Node z = cur.children[i + 1];
                z.lock();
                if (z.n >= t) {
                    y.unlock();
                    takeSuccessor(cur, i, z);
                    cur.unlock();
                    if (ah) {
                        anchor.unlock();
                    }
                    return true;
                }
                merge(cur, i, y, z);
                z.unlock();
                if (cur.n == 0) {
                    anchor.root = y;
                }
                if (ah) {
                    anchor.unlock();
                    ah = false;
                }
                cur.unlock();
                cur = y;
                continue;
            }
            int pos = -(r + 1);
            if (cur.leaf) {
                cur.unlock();
                if (ah) {
                    anchor.unlock();
                }
                return false;
            }
            Node child = cur.children[pos];
            child.lock();
            if (child.n < t) {
                child = fixChild(cur, pos, child);
            }
            if (cur.n == 0) {
                anchor.root = child;
            }
            if (ah) {
                anchor.unlock();
                ah = false;
            }
            cur.unlock();
            cur = child;
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        anchor.lock();
        Node cur = anchor.root;
        cur.lock();
        anchor.unlock();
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
            Node child = cur.children[-(r + 1)];
            child.lock();
            cur.unlock();
            cur = child;
        }
    }

    @SuppressWarnings("unchecked")
    public T first() {
        anchor.lock();
        Node cur = anchor.root;
        cur.lock();
        anchor.unlock();
        while (!cur.leaf) {
            Node c = cur.children[0];
            c.lock();
            cur.unlock();
            cur = c;
        }
        if (cur.n == 0) {
            cur.unlock();
            throw new IllegalStateException("empty");
        }
        Object r = cur.keys[0];
        cur.unlock();
        return (T) r;
    }

    @SuppressWarnings("unchecked")
    public T last() {
        anchor.lock();
        Node cur = anchor.root;
        cur.lock();
        anchor.unlock();
        while (!cur.leaf) {
            Node c = cur.children[cur.n];
            c.lock();
            cur.unlock();
            cur = c;
        }
        if (cur.n == 0) {
            cur.unlock();
            throw new IllegalStateException("empty");
        }
        Object r = cur.keys[cur.n - 1];
        cur.unlock();
        return (T) r;
    }

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public Object[] snapshot() {
        beginSnapshot();
        try {
            int n;
            synchronized (countLock) {
                n = count;
            }
            Object[] out = new Object[n];
            fill(anchor.root, out, 0);
            return out;
        } finally {
            endSnapshot();
        }
    }

    private int fill(Node node, Object[] out, int pos) {
        if (node.leaf) {
            System.arraycopy(node.keys, 0, out, pos, node.n);
            return pos + node.n;
        }
        for (int i = 0; i < node.n; i++) {
            pos = fill(node.children[i], out, pos);
            out[pos++] = node.keys[i];
        }
        return fill(node.children[node.n], out, pos);
    }
}

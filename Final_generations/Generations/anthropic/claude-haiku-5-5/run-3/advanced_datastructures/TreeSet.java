interface Order<T> {
    int compare(T left, T right);
}

@Snapshot.ThreadSafe
final class Snapshot<T> {
    @interface ThreadSafe {}

    private final Order<T> order;
    private final TreeSet.Node<T> root;

    Snapshot(Order<T> order, TreeSet.Node<T> root) {
        this.order = order;
        this.root = root;
    }

    public int size() {
        return TreeSet.sizeOf(root);
    }

    public T get(int index) {
        return TreeSet.nodeGet(root, index);
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item must not be null");
        }
        return TreeSet.nodeContains(root, order, item);
    }
}

/*
 * Concurrency design:
 * - The set is a persistent (immutable-node) red-black tree with subtree counts.
 * - Readers (contains, size, get, rank, snapshot) read the volatile root exactly once
 *   and then traverse immutable nodes without any lock. Each read linearizes at that
 *   volatile read.
 * - Writers compute a new root by path copying, outside any lock, from the root they
 *   observed. They then publish it inside a short synchronized block that succeeds only
 *   if the root is still the one they based their work on; otherwise they retry.
 *   Publication is the linearization point. No node reachable from a snapshot is ever
 *   modified.
 * - Blocking policy: the structure is unbounded, so no operation waits for capacity.
 *   get with an invalid index throws IndexOutOfBoundsException immediately, and an
 *   empty set simply has no valid index. The only lock is held for a pointer comparison
 *   and assignment.
 */
@TreeSet.ThreadSafe
public final class TreeSet<T> {
    @interface ThreadSafe {}


    static final class Node<E> {
        final E key;
        final boolean red;
        final Node<E> left;
        final Node<E> right;
        final int size;

        Node(E key, boolean red, Node<E> left, Node<E> right) {
            this.key = key;
            this.red = red;
            this.left = left;
            this.right = right;
            this.size = sizeOf(left) + sizeOf(right) + 1;
        }
    }

    static final class Del<E> {
        final Node<E> node;
        final boolean shortened; // black height of node decreased by one

        Del(Node<E> node, boolean shortened) {
            this.node = node;
            this.shortened = shortened;
        }
    }

    private final Order<T> order;
    private final Object writeLock = new Object();
    private volatile Node<T> root;

    public TreeSet(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order must not be null");
        }
        this.order = order;
    }

    public boolean add(T item) {
        checkItem(item);
        while (true) {
            Node<T> base = root;
            if (nodeContains(base, order, item)) {
                return false;
            }
            Node<T> updated = blacken(insert(base, item));
            synchronized (writeLock) {
                if (root == base) {
                    root = updated;
                    return true;
                }
            }
        }
    }

    public boolean remove(T item) {
        checkItem(item);
        while (true) {
            Node<T> base = root;
            if (!nodeContains(base, order, item)) {
                return false;
            }
            Node<T> updated = blacken(delete(base, item).node);
            synchronized (writeLock) {
                if (root == base) {
                    root = updated;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        checkItem(item);
        return nodeContains(root, order, item);
    }

    public int size() {
        return sizeOf(root);
    }

    public T get(int index) {
        return nodeGet(root, index);
    }

    public int rank(T item) {
        checkItem(item);
        Node<T> n = root;
        int count = 0;
        while (n != null) {
            int c = order.compare(item, n.key);
            if (c <= 0) {
                n = n.left;
            } else {
                count += sizeOf(n.left) + 1;
                n = n.right;
            }
        }
        return count;
    }

    public Snapshot<T> snapshot() {
        return new Snapshot<T>(order, root);
    }

    // ----- helpers shared with Snapshot -----

    static <E> int sizeOf(Node<E> n) {
        return n == null ? 0 : n.size;
    }

    static <E> E nodeGet(Node<E> root, int index) {
        int size = sizeOf(root);
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index " + index + ", size " + size);
        }
        Node<E> n = root;
        int idx = index;
        while (true) {
            int ls = sizeOf(n.left);
            if (idx < ls) {
                n = n.left;
            } else if (idx == ls) {
                return n.key;
            } else {
                idx -= ls + 1;
                n = n.right;
            }
        }
    }

    static <E> boolean nodeContains(Node<E> n, Order<E> order, E item) {
        while (n != null) {
            int c = order.compare(item, n.key);
            if (c == 0) {
                return true;
            }
            n = c < 0 ? n.left : n.right;
        }
        return false;
    }

    // ----- persistent red-black structure (pure functions) -----

    private static void checkItem(Object item) {
        if (item == null) {
            throw new NullPointerException("item must not be null");
        }
    }

    private static <E> Node<E> mk(boolean red, Node<E> l, E k, Node<E> r) {
        return new Node<E>(k, red, l, r);
    }

    private static <E> boolean isRed(Node<E> n) {
        return n != null && n.red;
    }

    private static <E> Node<E> blackOf(Node<E> n) {
        if (n == null || !n.red) {
            return n;
        }
        return mk(false, n.left, n.key, n.right);
    }

    private static <E> Node<E> blacken(Node<E> n) {
        return blackOf(n);
    }

    private static <E> Node<E> balance(boolean red, Node<E> l, E k, Node<E> r) {
        if (!red) {
            if (isRed(l) && isRed(l.left)) {
                return mk(true, blackOf(l.left), l.key, mk(false, l.right, k, r));
            }
            if (isRed(l) && isRed(l.right)) {
                return mk(true, mk(false, l.left, l.key, l.right.left), l.right.key,
                        mk(false, l.right.right, k, r));
            }
            if (isRed(r) && isRed(r.left)) {
                return mk(true, mk(false, l, k, r.left.left), r.left.key,
                        mk(false, r.left.right, r.key, r.right));
            }
            if (isRed(r) && isRed(r.right)) {
                return mk(true, mk(false, l, k, r.left), r.key, blackOf(r.right));
            }
        }
        return mk(red, l, k, r);
    }

    private Node<T> insert(Node<T> n, T item) {
        if (n == null) {
            return mk(true, null, item, null);
        }
        int c = order.compare(item, n.key);
        if (c < 0) {
            return balance(n.red, insert(n.left, item), n.key, n.right);
        }
        return balance(n.red, n.left, n.key, insert(n.right, item));
    }

    private Del<T> delete(Node<T> n, T item) {
        int c = order.compare(item, n.key);
        if (c < 0) {
            Del<T> d = delete(n.left, item);
            if (!d.shortened) {
                return new Del<T>(mk(n.red, d.node, n.key, n.right), false);
            }
            return fixLeft(n.red, d.node, n.key, n.right);
        }
        if (c > 0) {
            Del<T> d = delete(n.right, item);
            if (!d.shortened) {
                return new Del<T>(mk(n.red, n.left, n.key, d.node), false);
            }
            return fixRight(n.red, n.left, n.key, d.node);
        }
        return removeRoot(n);
    }

    // Removes the node n itself (n contains the target key).
    private Del<T> removeRoot(Node<T> n) {
        if (n.left == null && n.right == null) {
            return new Del<T>(null, !n.red);
        }
        if (n.left == null) {
            return new Del<T>(blackOf(n.right), false);
        }
        if (n.right == null) {
            return new Del<T>(blackOf(n.left), false);
        }
        T minKey = minKey(n.right);
        Del<T> d = removeMin(n.right);
        if (!d.shortened) {
            return new Del<T>(mk(n.red, n.left, minKey, d.node), false);
        }
        return fixRight(n.red, n.left, minKey, d.node);
    }

    private Del<T> removeMin(Node<T> n) {
        if (n.left == null) {
            return removeRoot(n);
        }
        Del<T> d = removeMin(n.left);
        if (!d.shortened) {
            return new Del<T>(mk(n.red, d.node, n.key, n.right), false);
        }
        return fixLeft(n.red, d.node, n.key, n.right);
    }

    private static <E> E minKey(Node<E> n) {
        Node<E> cur = n;
        while (cur.left != null) {
            cur = cur.left;
        }
        return cur.key;
    }

    // Left subtree l is one black level shorter than r (r non-null).
    private Del<T> fixLeft(boolean red, Node<T> l, T k, Node<T> r) {
        if (!r.red) {
            if (!isRed(r.left) && !isRed(r.right)) {
                Node<T> rr = mk(true, r.left, r.key, r.right);
                return new Del<T>(mk(false, l, k, rr), !red);
            }
            if (isRed(r.left)) {
                Node<T> rl = r.left;
                return new Del<T>(mk(red, mk(false, l, k, rl.left), rl.key,
                        mk(false, rl.right, r.key, r.right)), false);
            }
            return new Del<T>(mk(red, mk(false, l, k, r.left), r.key, blackOf(r.right)), false);
        }
        Del<T> d = fixLeft(true, l, k, r.left);
        return new Del<T>(mk(false, d.node, r.key, r.right), false);
    }

    // Right subtree r is one black level shorter than l (l non-null).
    private Del<T> fixRight(boolean red, Node<T> l, T k, Node<T> r) {
        if (!l.red) {
            if (!isRed(l.left) && !isRed(l.right)) {
                Node<T> ll = mk(true, l.left, l.key, l.right);
                return new Del<T>(mk(false, ll, k, r), !red);
            }
            if (isRed(l.right)) {
                Node<T> lr = l.right;
                return new Del<T>(mk(red, mk(false, l.left, l.key, lr.left), lr.key,
                        mk(false, lr.right, k, r)), false);
            }
            return new Del<T>(mk(red, blackOf(l.left), l.key, mk(false, l.right, k, r)), false);
        }
        Del<T> d = fixRight(true, l.right, k, r);
        return new Del<T>(mk(false, l.left, l.key, d.node), false);
    }
}

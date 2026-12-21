interface Order<T> {
    int compare(T left, T right);
}

/*
 * Immutable point-in-time view of a TreeSet. Snapshots share nodes with the live
 * tree and with each other; they never observe later writes.
 */
@Snapshot.ThreadSafe
final class Snapshot<T> {
    @interface ThreadSafe {}

    private final TreeSet.Node<T> root;
    private final Order<T> order;

    Snapshot(TreeSet.Node<T> root, Order<T> order) {
        this.root = root;
        this.order = order;
    }

    public int size() {
        return TreeSet.count(root);
    }

    public T get(int index) {
        int n = TreeSet.count(root);
        if (index < 0 || index >= n) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + n);
        }
        return TreeSet.selectIn(root, index);
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        return TreeSet.containsIn(root, item, order);
    }
}

/*
 * Concurrent indexed red-black-tree set.
 *
 * Design:
 *  - The tree is persistent: every write path-copies the nodes it touches and
 *    never mutates a node that is reachable from a published root. A snapshot is
 *    therefore just a reference to a root, captured in O(1).
 *  - Reads (contains, get, rank, size, snapshot) read the volatile root exactly
 *    once and then traverse immutable nodes. They take no lock and are
 *    linearizable at that volatile read.
 *  - Writes (add, remove) are serialized by a dedicated monitor so that each
 *    write builds a new root from the current one and publishes it atomically.
 *  - Blocking policy: the set is unbounded and never blocks on capacity. Writers
 *    contend only for the write monitor, held for O(log n) work. Removing from
 *    or querying an empty set does not wait: remove and contains return false,
 *    rank returns 0, and get throws IndexOutOfBoundsException.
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

        Node(boolean red, E key, Node<E> left, Node<E> right) {
            this.red = red;
            this.key = key;
            this.left = left;
            this.right = right;
            this.size = TreeSet.count(left) + TreeSet.count(right) + 1;
        }
    }

    static final class Res<E> {
        final Node<E> node;
        final boolean shorter; // black height decreased by one relative to the input
        final E key;           // used by removeMin to carry the removed minimum key

        Res(Node<E> node, boolean shorter, E key) {
            this.node = node;
            this.shorter = shorter;
            this.key = key;
        }
    }

    private final Order<T> order;
    private final Object writeLock = new Object();
    private volatile Node<T> root;

    public TreeSet(Order<T> order) {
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
        synchronized (writeLock) {
            Node<T> current = root;
            if (containsIn(current, item, order)) {
                return false;
            }
            root = blacken(insert(current, item));
            return true;
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        synchronized (writeLock) {
            Node<T> current = root;
            if (!containsIn(current, item, order)) {
                return false;
            }
            root = blacken(del(current, item).node);
            return true;
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        return containsIn(root, item, order);
    }

    public int size() {
        return count(root);
    }

    public T get(int index) {
        Node<T> r = root;
        int n = count(r);
        if (index < 0 || index >= n) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + n);
        }
        return selectIn(r, index);
    }

    public int rank(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        return rankIn(root, item, order);
    }

    public Snapshot<T> snapshot() {
        return new Snapshot<T>(root, order);
    }

    // ---------------------------------------------------------------- read helpers

    static <E> int count(Node<E> n) {
        return n == null ? 0 : n.size;
    }

    static <E> boolean containsIn(Node<E> n, E item, Order<E> o) {
        while (n != null) {
            int c = o.compare(item, n.key);
            if (c == 0) {
                return true;
            }
            n = c < 0 ? n.left : n.right;
        }
        return false;
    }

    static <E> E selectIn(Node<E> n, int index) {
        while (true) {
            int ls = count(n.left);
            if (index < ls) {
                n = n.left;
            } else if (index == ls) {
                return n.key;
            } else {
                index -= ls + 1;
                n = n.right;
            }
        }
    }

    static <E> int rankIn(Node<E> n, E item, Order<E> o) {
        int rank = 0;
        while (n != null) {
            if (o.compare(item, n.key) <= 0) {
                n = n.left;
            } else {
                rank += count(n.left) + 1;
                n = n.right;
            }
        }
        return rank;
    }

    // ---------------------------------------------------------------- node construction

    static <E> Node<E> make(boolean red, E key, Node<E> l, Node<E> r) {
        return new Node<E>(red, key, l, r);
    }

    // n must be non-null
    static <E> Node<E> recolor(Node<E> n, boolean red) {
        return n.red == red ? n : new Node<E>(red, n.key, n.left, n.right);
    }

    static <E> Node<E> blacken(Node<E> n) {
        return n == null ? null : recolor(n, false);
    }

    // ---------------------------------------------------------------- insertion

    private Node<T> insert(Node<T> n, T item) {
        if (n == null) {
            return make(true, item, null, null);
        }
        int c = order.compare(item, n.key);
        if (c < 0) {
            Node<T> nl = insert(n.left, item);
            return n.red ? make(true, n.key, nl, n.right) : balance(n.key, nl, n.right);
        } else if (c > 0) {
            Node<T> nr = insert(n.right, item);
            return n.red ? make(true, n.key, n.left, nr) : balance(n.key, n.left, nr);
        }
        return n;
    }

    // Rebalances a black node with key k whose children may contain one red-red violation.
    private static <E> Node<E> balance(E k, Node<E> l, Node<E> r) {
        if (l != null && l.red) {
            if (l.left != null && l.left.red) {
                Node<E> x = l.left;
                return make(true, l.key,
                        make(false, x.key, x.left, x.right),
                        make(false, k, l.right, r));
            }
            if (l.right != null && l.right.red) {
                Node<E> y = l.right;
                return make(true, y.key,
                        make(false, l.key, l.left, y.left),
                        make(false, k, y.right, r));
            }
        }
        if (r != null && r.red) {
            if (r.left != null && r.left.red) {
                Node<E> y = r.left;
                return make(true, y.key,
                        make(false, k, l, y.left),
                        make(false, r.key, y.right, r.right));
            }
            if (r.right != null && r.right.red) {
                Node<E> z = r.right;
                return make(true, r.key,
                        make(false, k, l, r.left),
                        make(false, z.key, z.left, z.right));
            }
        }
        return make(false, k, l, r);
    }

    // ---------------------------------------------------------------- deletion

    // Precondition: item is present in the subtree rooted at n.
    private Res<T> del(Node<T> n, T item) {
        int c = order.compare(item, n.key);
        if (c < 0) {
            Res<T> r = del(n.left, item);
            if (!r.shorter) {
                return new Res<T>(make(n.red, n.key, r.node, n.right), false, null);
            }
            return fixLeft(n.red, n.key, r.node, n.right);
        }
        if (c > 0) {
            Res<T> r = del(n.right, item);
            if (!r.shorter) {
                return new Res<T>(make(n.red, n.key, n.left, r.node), false, null);
            }
            return fixRight(n.red, n.key, n.left, r.node);
        }
        // found
        if (n.left == null) {
            return removeHead(n);
        }
        if (n.right == null) {
            return new Res<T>(blacken(n.left), false, null);
        }
        Res<T> r = removeMin(n.right);
        if (!r.shorter) {
            return new Res<T>(make(n.red, r.key, n.left, r.node), false, null);
        }
        return fixRight(n.red, r.key, n.left, r.node);
    }

    // Removes the minimum of the nonempty subtree n; the carried key is the removed minimum.
    private Res<T> removeMin(Node<T> n) {
        if (n.left == null) {
            return removeHead(n);
        }
        Res<T> r = removeMin(n.left);
        if (!r.shorter) {
            return new Res<T>(make(n.red, n.key, r.node, n.right), false, r.key);
        }
        Res<T> f = fixLeft(n.red, n.key, r.node, n.right);
        return new Res<T>(f.node, f.shorter, r.key);
    }

    // Removes node n, which has no left child.
    private static <E> Res<E> removeHead(Node<E> n) {
        if (n.right != null) {
            // n is black with a single red leaf child on the right
            return new Res<E>(blacken(n.right), false, n.key);
        }
        // leaf: a red leaf vanishes without changing black height; a black leaf shortens it
        return new Res<E>(null, !n.red, n.key);
    }

    // L is the short side (black height one less than R). parentRed is the parent's color.
    // Returns the repaired subtree; shorter is true if its black height dropped by one.
    private static <E> Res<E> fixLeft(boolean parentRed, E pk, Node<E> L, Node<E> R) {
        if (R.red) {
            // parent is black; rotate R up and repair inside with a red parent
            Res<E> t = fixLeft(true, pk, L, R.left);
            return new Res<E>(make(false, R.key, t.node, R.right), false, null);
        }
        if (R.right != null && R.right.red) {
            return new Res<E>(
                    make(parentRed, R.key,
                            make(false, pk, L, R.left),
                            recolor(R.right, false)),
                    false, null);
        }
        if (R.left != null && R.left.red) {
            Node<E> s = make(false, R.left.key,
                    R.left.left,
                    make(true, R.key, R.left.right, R.right));
            return fixLeft(parentRed, pk, L, s);
        }
        // sibling and its children are all black
        return new Res<E>(make(false, pk, L, recolor(R, true)), !parentRed, null);
    }

    // Mirror of fixLeft: R is the short side, Lsib is the sibling.
    private static <E> Res<E> fixRight(boolean parentRed, E pk, Node<E> Lsib, Node<E> R) {
        if (Lsib.red) {
            Res<E> t = fixRight(true, pk, Lsib.right, R);
            return new Res<E>(make(false, Lsib.key, Lsib.left, t.node), false, null);
        }
        if (Lsib.left != null && Lsib.left.red) {
            return new Res<E>(
                    make(parentRed, Lsib.key,
                            recolor(Lsib.left, false),
                            make(false, pk, Lsib.right, R)),
                    false, null);
        }
        if (Lsib.right != null && Lsib.right.red) {
            Node<E> s = make(false, Lsib.right.key,
                    make(true, Lsib.key, Lsib.left, Lsib.right.left),
                    Lsib.right.right);
            return fixRight(parentRed, pk, s, R);
        }
        return new Res<E>(make(false, pk, recolor(Lsib, true), R), !parentRed, null);
    }
}

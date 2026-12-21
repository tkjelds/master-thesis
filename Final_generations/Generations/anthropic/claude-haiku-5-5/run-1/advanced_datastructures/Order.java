public interface Order<T> {
    int compare(T left, T right);
}

/*
 * Concurrency policy:
 * - The tree is persistent. Every node is immutable and writes copy only the
 *   path they touch, so no reachable node is ever modified.
 * - Readers (contains, get, rank, size, snapshot) read the volatile root once and
 *   then walk immutable nodes. They never block and never wait.
 * - Writers (add, remove) serialize on a private monitor, validate against the
 *   current root, build a new root, and publish it with a single volatile write.
 *   This linearizes each write at that publication point.
 * - No operation waits on a condition. The set is unbounded, so there is no
 *   full-state or empty-state blocking. remove and add on absent or present items
 *   simply return false or true. Out-of-range indices throw IndexOutOfBoundsException.
 */
@TreeSet.ThreadSafe
public final class TreeSet<T> {
    @interface ThreadSafe {}


    static final class Node<E> {
        final boolean red;
        final Node<E> left;
        final E item;
        final Node<E> right;
        final int size;

        Node(boolean red, Node<E> left, E item, Node<E> right) {
            this.red = red;
            this.left = left;
            this.item = item;
            this.right = right;
            this.size = sizeOf(left) + sizeOf(right) + 1;
        }
    }

    private static final class Result<E> {
        final Node<E> node;
        final boolean shortened;

        Result(Node<E> node, boolean shortened) {
            this.node = node;
            this.shortened = shortened;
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

    // ---------------- public API ----------------

    public boolean add(T item) {
        checkNonNull(item);
        synchronized (writeLock) {
            Node<T> current = root;
            if (containsIn(order, current, item)) {
                return false;
            }
            root = blacken(insert(current, item));
            return true;
        }
    }

    public boolean remove(T item) {
        checkNonNull(item);
        synchronized (writeLock) {
            Node<T> current = root;
            if (!containsIn(order, current, item)) {
                return false;
            }
            root = blacken(delete(current, item).node);
            return true;
        }
    }

    public boolean contains(T item) {
        checkNonNull(item);
        return containsIn(order, root, item);
    }

    public int size() {
        return sizeOf(root);
    }

    public T get(int index) {
        Node<T> current = root;
        checkIndex(index, sizeOf(current));
        return getAt(current, index);
    }

    public int rank(T item) {
        checkNonNull(item);
        return rankIn(order, root, item);
    }

    public Snapshot<T> snapshot() {
        return new Snapshot<>(order, root);
    }

    // ---------------- helpers shared with Snapshot ----------------

    static <E> int sizeOf(Node<E> n) {
        return n == null ? 0 : n.size;
    }

    static <E> boolean containsIn(Order<E> order, Node<E> n, E item) {
        while (n != null) {
            int c = order.compare(item, n.item);
            if (c == 0) {
                return true;
            }
            n = c < 0 ? n.left : n.right;
        }
        return false;
    }

    static <E> E getAt(Node<E> n, int index) {
        // Caller guarantees 0 <= index < sizeOf(n).
        while (true) {
            int ls = sizeOf(n.left);
            if (index < ls) {
                n = n.left;
            } else if (index == ls) {
                return n.item;
            } else {
                index -= ls + 1;
                n = n.right;
            }
        }
    }

    static <E> int rankIn(Order<E> order, Node<E> n, E item) {
        int acc = 0;
        while (n != null) {
            int c = order.compare(item, n.item);
            if (c < 0) {
                n = n.left;
            } else if (c == 0) {
                return acc + sizeOf(n.left);
            } else {
                acc += sizeOf(n.left) + 1;
                n = n.right;
            }
        }
        return acc;
    }

    static void checkIndex(int index, int size) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index " + index + ", size " + size);
        }
    }

    private static void checkNonNull(Object o) {
        if (o == null) {
            throw new NullPointerException("null element");
        }
    }

    // ---------------- persistent red-black construction ----------------

    private static <E> Node<E> mk(boolean red, Node<E> l, E x, Node<E> r) {
        return new Node<>(red, l, x, r);
    }

    private static <E> Node<E> blacken(Node<E> n) {
        if (n == null) {
            return null;
        }
        return n.red ? mk(false, n.left, n.item, n.right) : n;
    }

    private static <E> Node<E> blackCopy(Node<E> n) {
        return mk(false, n.left, n.item, n.right);
    }

    private static <E> E minItem(Node<E> n) {
        while (n.left != null) {
            n = n.left;
        }
        return n.item;
    }

    // ---------------- insertion ----------------

    private Node<T> insert(Node<T> n, T item) {
        if (n == null) {
            return new Node<>(true, null, item, null);
        }
        int c = order.compare(item, n.item);
        if (c < 0) {
            return balance(n.red, insert(n.left, item), n.item, n.right);
        }
        return balance(n.red, n.left, n.item, insert(n.right, item));
    }

    private static <E> Node<E> balance(boolean red, Node<E> l, E x, Node<E> r) {
        if (red) {
            return mk(true, l, x, r);
        }
        if (l != null && l.red) {
            if (l.left != null && l.left.red) {
                return mk(true,
                        mk(false, l.left.left, l.left.item, l.left.right),
                        l.item,
                        mk(false, l.right, x, r));
            }
            if (l.right != null && l.right.red) {
                return mk(true,
                        mk(false, l.left, l.item, l.right.left),
                        l.right.item,
                        mk(false, l.right.right, x, r));
            }
        }
        if (r != null && r.red) {
            if (r.left != null && r.left.red) {
                return mk(true,
                        mk(false, l, x, r.left.left),
                        r.left.item,
                        mk(false, r.left.right, r.item, r.right));
            }
            if (r.right != null && r.right.red) {
                return mk(true,
                        mk(false, l, x, r.left),
                        r.item,
                        mk(false, r.right.left, r.right.item, r.right.right));
            }
        }
        return mk(false, l, x, r);
    }

    // ---------------- deletion ----------------
    // Precondition: item is present in n's subtree.
    // Result.shortened means the returned subtree has one fewer black level
    // than the original subtree; the returned node is then black or null.

    private Result<T> delete(Node<T> n, T item) {
        int c = order.compare(item, n.item);
        if (c < 0) {
            Result<T> r = delete(n.left, item);
            if (!r.shortened) {
                return new Result<>(mk(n.red, r.node, n.item, n.right), false);
            }
            return balLeftDel(n.red, r.node, n.item, n.right);
        }
        if (c > 0) {
            Result<T> r = delete(n.right, item);
            if (!r.shortened) {
                return new Result<>(mk(n.red, n.left, n.item, r.node), false);
            }
            return balRightDel(n.red, n.left, n.item, r.node);
        }
        // Found the node to remove.
        if (n.left == null) {
            if (n.right == null) {
                return new Result<>(null, !n.red);
            }
            return new Result<>(blackCopy(n.right), false);
        }
        if (n.right == null) {
            return new Result<>(blackCopy(n.left), false);
        }
        T successor = minItem(n.right);
        Result<T> r = delete(n.right, successor);
        if (!r.shortened) {
            return new Result<>(mk(n.red, n.left, successor, r.node), false);
        }
        return balRightDel(n.red, n.left, successor, r.node);
    }

    // Left subtree l is short by one black level; r is the sibling (non-null).
    private static <E> Result<E> balLeftDel(boolean red, Node<E> l, E v, Node<E> r) {
        if (!r.red) {
            if (r.right != null && r.right.red) {
                return new Result<>(
                        mk(red,
                                mk(false, l, v, r.left),
                                r.item,
                                mk(false, r.right.left, r.right.item, r.right.right)),
                        false);
            }
            if (r.left != null && r.left.red) {
                Node<E> sl = r.left;
                return new Result<>(
                        mk(red,
                                mk(false, l, v, sl.left),
                                sl.item,
                                mk(false, sl.right, r.item, r.right)),
                        false);
            }
            return new Result<>(mk(false, l, v, mk(true, r.left, r.item, r.right)), !red);
        }
        // Red sibling: rotate and repair the new left subtree (its sibling is black).
        Node<E> fixed = balLeftDel(true, l, v, r.left).node;
        return new Result<>(mk(false, fixed, r.item, r.right), false);
    }

    // Right subtree r is short by one black level; l is the sibling (non-null).
    private static <E> Result<E> balRightDel(boolean red, Node<E> l, E v, Node<E> r) {
        if (!l.red) {
            if (l.left != null && l.left.red) {
                return new Result<>(
                        mk(red,
                                mk(false, l.left.left, l.left.item, l.left.right),
                                l.item,
                                mk(false, l.right, v, r)),
                        false);
            }
            if (l.right != null && l.right.red) {
                Node<E> sr = l.right;
                return new Result<>(
                        mk(red,
                                mk(false, l.left, l.item, sr.left),
                                sr.item,
                                mk(false, sr.right, v, r)),
                        false);
            }
            return new Result<>(mk(false, mk(true, l.left, l.item, l.right), v, r), !red);
        }
        // Red sibling: rotate and repair the new right subtree (its sibling is black).
        Node<E> fixed = balRightDel(true, l.right, v, r).node;
        return new Result<>(mk(false, l.left, l.item, fixed), false);
    }
}

@Snapshot.ThreadSafe
public final class Snapshot<T> {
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
        TreeSet.checkIndex(index, TreeSet.sizeOf(root));
        return TreeSet.getAt(root, index);
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("null element");
        }
        return TreeSet.containsIn(order, root, item);
    }
}

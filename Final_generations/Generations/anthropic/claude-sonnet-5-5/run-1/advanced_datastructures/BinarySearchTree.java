interface Order<T> {
    int compare(T left, T right);
}

/**
 * Concurrent node-based (unbalanced) binary search tree set.
 *
 * Design:
 *  - Searches are optimistic and take no locks: they walk volatile child links from a sentinel
 *    head and record the visited path. Nodes are never moved. A node is marked "removed" before
 *    any link that points to it is changed, and it is never revived. If every node on the
 *    recorded path is still unmarked after the final link read, none of those links changed,
 *    so the path was the true search path at that moment. That moment is the linearization point.
 *  - add and remove lock only the nodes they change (parent, node, and for two-child
 *    deletion the successor and its parent), always top-down. The lock order is acyclic.
 *    Under those locks they re-validate before committing.
 *  - Two-child deletion installs a fresh copy of the successor in place of the deleted node and
 *    then unlinks the old successor. The whole commit is one short critical section.
 *  - Every structural change and the size update happen inside a brief commit section on the
 *    'meta' monitor. This is not held while searching. size() and snapshot() read under the same
 *    monitor, so they see a coherent state, and snapshot copies the elements in sorted order.
 *  - Nothing blocks on emptiness: first() and last() throw IllegalStateException on an empty tree.
 */
@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}


    private static final class Node {
        final Object key;
        volatile Node left;
        volatile Node right;
        volatile boolean removed;

        Node(Object key) {
            this.key = key;
        }
    }

    private static final class Path {
        Node[] nodes = new Node[32];
        int len;
        Node parent;
        boolean left;

        void reset() {
            for (int i = 0; i < len; i++) {
                nodes[i] = null;
            }
            len = 0;
            parent = null;
        }

        void add(Node n) {
            if (len == nodes.length) {
                Node[] bigger = new Node[len * 2];
                for (int i = 0; i < len; i++) {
                    bigger[i] = nodes[i];
                }
                nodes = bigger;
            }
            nodes[len++] = n;
        }

        boolean allLive() {
            for (int i = 0; i < len; i++) {
                if (nodes[i].removed) {
                    return false;
                }
            }
            return true;
        }
    }

    private final Order<T> order;
    private final Node head = new Node(null); // sentinel; real root is head.right
    private final Object meta = new Object(); // guards size and all structural commits
    private int size; // guarded by meta

    public BinarySearchTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    private static Node child(Node p, boolean left) {
        return left ? p.left : p.right;
    }

    private static void setChild(Node p, boolean left, Node c) {
        if (left) {
            p.left = c;
        } else {
            p.right = c;
        }
    }

    // Walks toward item. Returns the node with an equal key, or null.
    // path.parent/path.left describe the last edge taken.
    @SuppressWarnings("unchecked")
    private Node locate(T item, Path path) {
        path.reset();
        path.add(head);
        Node p = head;
        boolean left = false;
        Node c = head.right;
        while (c != null) {
            path.add(c);
            int cmp = order.compare(item, (T) c.key);
            if (cmp == 0) {
                break;
            }
            p = c;
            left = cmp < 0;
            c = left ? c.left : c.right;
        }
        path.parent = p;
        path.left = left;
        return c;
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        Path path = new Path();
        for (;;) {
            Node c = locate(item, path);
            if (c != null) {
                if (!c.removed) {
                    return false;
                }
                continue;
            }
            Node p = path.parent;
            boolean left = path.left;
            synchronized (p) {
                if (path.allLive() && child(p, left) == null) {
                    Node n = new Node(item);
                    synchronized (meta) {
                        size++;
                        setChild(p, left, n);
                    }
                    return true;
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        Path path = new Path();
        for (;;) {
            Node f = locate(item, path);
            if (f == null) {
                if (path.allLive()) {
                    return false;
                }
                continue;
            }
            if (f.removed) {
                continue;
            }
            Node p = path.parent;
            boolean left = path.left;
            synchronized (p) {
                synchronized (f) {
                    if (p.removed || f.removed || child(p, left) != f) {
                        continue;
                    }
                    Node fl = f.left;
                    Node fr = f.right;
                    if (fl == null || fr == null) {
                        Node repl = (fl != null) ? fl : fr;
                        synchronized (meta) {
                            size--;
                            f.removed = true;
                            setChild(p, left, repl);
                        }
                        return true;
                    }
                    // Two children: find in-order successor s (leftmost of right subtree).
                    Node q = f;
                    Node s = fr;
                    while (s.left != null) {
                        q = s;
                        s = s.left;
                    }
                    synchronized (q) {
                        synchronized (s) {
                            if (q.removed || s.removed || s.left != null) {
                                continue;
                            }
                            if (q == f) {
                                if (f.right != s) {
                                    continue;
                                }
                            } else if (q.left != s) {
                                continue;
                            }
                            synchronized (meta) {
                                size--;
                                f.removed = true;
                                s.removed = true;
                                Node copy = new Node(s.key);
                                copy.left = f.left;
                                copy.right = (q == f) ? s.right : f.right;
                                setChild(p, left, copy);
                                if (q != f) {
                                    q.left = s.right;
                                }
                            }
                            return true;
                        }
                    }
                }
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        Path path = new Path();
        for (;;) {
            Node c = locate(item, path);
            if (c != null) {
                if (!c.removed) {
                    return true;
                }
            } else if (path.allLive()) {
                return false;
            }
        }
    }

    @SuppressWarnings("unchecked")
    public T first() {
        Path path = new Path();
        for (;;) {
            path.reset();
            path.add(head);
            Node last = null;
            Node c = head.right;
            while (c != null) {
                path.add(c);
                last = c;
                c = c.left;
            }
            if (path.allLive()) {
                if (last == null) {
                    throw new IllegalStateException("empty");
                }
                return (T) last.key;
            }
        }
    }

    @SuppressWarnings("unchecked")
    public T last() {
        Path path = new Path();
        for (;;) {
            path.reset();
            path.add(head);
            Node last = null;
            Node c = head.right;
            while (c != null) {
                path.add(c);
                last = c;
                c = c.right;
            }
            if (path.allLive()) {
                if (last == null) {
                    throw new IllegalStateException("empty");
                }
                return (T) last.key;
            }
        }
    }

    public int size() {
        synchronized (meta) {
            return size;
        }
    }

    public Object[] snapshot() {
        synchronized (meta) {
            Object[] out = new Object[size];
            Node[] stack = new Node[size == 0 ? 1 : size];
            int sp = 0;
            int i = 0;
            Node c = head.right;
            while (c != null || sp > 0) {
                while (c != null) {
                    stack[sp++] = c;
                    c = c.left;
                }
                c = stack[--sp];
                out[i++] = c.key;
                c = c.right;
            }
            return out;
        }
    }
}

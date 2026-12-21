@BinarySearchTree.ThreadSafe
public final class BinarySearchTree<T> {
    @interface ThreadSafe {}


    public interface Order<T> {
        int compare(T left, T right);
    }

    // Immutable node. Updates copy the affected path, so published nodes never change.
    private static final class Node<T> {
        final T item;
        final Node<T> left;
        final Node<T> right;

        Node(T item, Node<T> left, Node<T> right) {
            this.item = item;
            this.left = left;
            this.right = right;
        }
    }

    // Immutable snapshot of the whole tree: root plus exact element count.
    private static final class State<T> {
        final Node<T> root;
        final int size;

        State(Node<T> root, int size) {
            this.root = root;
            this.size = size;
        }
    }

    private final Order<T> order;
    private final Object commitLock = new Object();
    // Current published state. Readers take one volatile read and then work on
    // an immutable tree, so they never block and always see a coherent state.
    private volatile State<T> state;

    public BinarySearchTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.state = new State<T>(null, 0);
    }

    // Linearization point of a successful write is the commit of the new state.
    // A failed (false) read-only result linearizes at the volatile read of the state.
    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        while (true) {
            State<T> s = state;
            if (findNode(s.root, item) != null) {
                return false;
            }
            Node<T> newRoot = insert(s.root, item);
            if (commit(s, new State<T>(newRoot, s.size + 1))) {
                return true;
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        while (true) {
            State<T> s = state;
            if (findNode(s.root, item) == null) {
                return false;
            }
            Node<T> newRoot = removeFrom(s.root, item);
            if (commit(s, new State<T>(newRoot, s.size - 1))) {
                return true;
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        return findNode(state.root, item) != null;
    }

    public T first() {
        Node<T> n = state.root;
        if (n == null) {
            throw new IllegalStateException("empty tree");
        }
        while (n.left != null) {
            n = n.left;
        }
        return n.item;
    }

    public T last() {
        Node<T> n = state.root;
        if (n == null) {
            throw new IllegalStateException("empty tree");
        }
        while (n.right != null) {
            n = n.right;
        }
        return n.item;
    }

    public int size() {
        return state.size;
    }

    public Object[] snapshot() {
        State<T> s = state;
        Object[] result = new Object[s.size];
        int[] index = new int[1];
        fill(s.root, result, index);
        return result;
    }

    // ---- internal helpers ----

    private boolean commit(State<T> expected, State<T> next) {
        synchronized (commitLock) {
            if (state == expected) {
                state = next;
                return true;
            }
            return false;
        }
    }

    private Node<T> findNode(Node<T> n, T item) {
        while (n != null) {
            int c = order.compare(item, n.item);
            if (c < 0) {
                n = n.left;
            } else if (c > 0) {
                n = n.right;
            } else {
                return n;
            }
        }
        return null;
    }

    private Node<T> insert(Node<T> n, T item) {
        if (n == null) {
            return new Node<T>(item, null, null);
        }
        int c = order.compare(item, n.item);
        if (c < 0) {
            return new Node<T>(n.item, insert(n.left, item), n.right);
        } else if (c > 0) {
            return new Node<T>(n.item, n.left, insert(n.right, item));
        }
        return n;
    }

    private Node<T> removeFrom(Node<T> n, T item) {
        if (n == null) {
            return null;
        }
        int c = order.compare(item, n.item);
        if (c < 0) {
            return new Node<T>(n.item, removeFrom(n.left, item), n.right);
        } else if (c > 0) {
            return new Node<T>(n.item, n.left, removeFrom(n.right, item));
        }
        // Found the node to remove.
        if (n.left == null) {
            return n.right;
        }
        if (n.right == null) {
            return n.left;
        }
        // Two children: replace with in-order successor (minimum of right subtree).
        Node<T> min = n.right;
        while (min.left != null) {
            min = min.left;
        }
        return new Node<T>(min.item, n.left, removeMin(n.right));
    }

    private Node<T> removeMin(Node<T> n) {
        if (n.left == null) {
            return n.right;
        }
        return new Node<T>(n.item, removeMin(n.left), n.right);
    }

    private void fill(Node<T> n, Object[] out, int[] index) {
        if (n == null) {
            return;
        }
        fill(n.left, out, index);
        out[index[0]++] = n.item;
        fill(n.right, out, index);
    }
}

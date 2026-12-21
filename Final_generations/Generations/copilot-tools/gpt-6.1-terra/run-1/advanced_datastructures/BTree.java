interface Order<T> {
    int compare(T left, T right);
}

@BTree.ThreadSafe
public class BTree<T> {
    @interface ThreadSafe {}

    private static final class Node {
        final Object[] keys;
        final Node[] children;
        int count;

        Node(int maxKeys, int maxChildren, boolean leaf) {
            keys = new Object[maxKeys];
            children = leaf ? null : new Node[maxChildren];
        }
    }

    private static final class State {
        final Node root;
        final int size;

        State(Node root, int size) {
            this.root = root;
            this.size = size;
        }
    }

    private final int degree;
    private final int maxKeys;
    private final int maxChildren;
    private final Order<T> order;
    private final Object writerLock = new Object();
    private final Object orderLock = new Object();

    // Published nodes are never modified. Readers use published versions;
    // writers wait for one another and copy nodes before changing them.
    private volatile State state = new State(null, 0);

    public BTree(int minimumDegree, Order<T> order) {
        if (minimumDegree < 2 || minimumDegree > 0x7fffffff / 2) {
            throw new IllegalArgumentException();
        }
        if (order == null) {
            throw new NullPointerException();
        }
        this.degree = minimumDegree;
        this.maxChildren = minimumDegree * 2;
        this.maxKeys = maxChildren - 1;
        this.order = order;
    }

    @SuppressWarnings("unchecked")
    private T value(Object key) {
        return (T) key;
    }

    private int compare(T left, T right) {
        synchronized (orderLock) {
            return order.compare(left, right);
        }
    }

    private Node copy(Node original) {
        Node result = new Node(maxKeys, maxChildren, original.children == null);
        result.count = original.count;
        for (int i = 0; i < original.count; i++) {
            result.keys[i] = original.keys[i];
        }
        if (original.children != null) {
            for (int i = 0; i <= original.count; i++) {
                result.children[i] = original.children[i];
            }
        }
        return result;
    }

    private int index(Node node, T item) {
        int low = 0;
        int high = node.count;
        while (low < high) {
            int middle = low + (high - low) / 2;
            if (compare(value(node.keys[middle]), item) < 0) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }

    private boolean contains(Node node, T item) {
        while (node != null) {
            int i = index(node, item);
            if (i < node.count && compare(value(node.keys[i]), item) == 0) {
                return true;
            }
            node = node.children == null ? null : node.children[i];
        }
        return false;
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        return contains(state.root, item);
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        synchronized (writerLock) {
            State current = state;
            if (contains(current.root, item)) {
                return false;
            }
            if (current.size == 0x7fffffff) {
                throw new IllegalStateException("Tree size exceeds int capacity");
            }
            Node root;
            if (current.root == null) {
                root = new Node(maxKeys, maxChildren, true);
                root.keys[0] = item;
                root.count = 1;
            } else if (current.root.count == maxKeys) {
                root = new Node(maxKeys, maxChildren, false);
                root.children[0] = current.root;
                splitChild(root, 0);
                insertNonFull(root, item);
            } else {
                root = copy(current.root);
                insertNonFull(root, item);
            }
            state = new State(root, current.size + 1);
            return true;
        }
    }

    private void splitChild(Node parent, int at) {
        Node full = parent.children[at];
        Node left = new Node(maxKeys, maxChildren, full.children == null);
        Node right = new Node(maxKeys, maxChildren, full.children == null);
        left.count = degree - 1;
        right.count = degree - 1;
        for (int i = 0; i < degree - 1; i++) {
            left.keys[i] = full.keys[i];
            right.keys[i] = full.keys[i + degree];
        }
        if (full.children != null) {
            for (int i = 0; i < degree; i++) {
                left.children[i] = full.children[i];
                right.children[i] = full.children[i + degree];
            }
        }
        for (int i = parent.count; i > at; i--) {
            parent.children[i + 1] = parent.children[i];
            parent.keys[i] = parent.keys[i - 1];
        }
        parent.keys[at] = full.keys[degree - 1];
        parent.children[at] = left;
        parent.children[at + 1] = right;
        parent.count++;
    }

    private void insertNonFull(Node node, T item) {
        int i = index(node, item);
        if (node.children == null) {
            for (int j = node.count; j > i; j--) {
                node.keys[j] = node.keys[j - 1];
            }
            node.keys[i] = item;
            node.count++;
            return;
        }
        if (node.children[i].count == maxKeys) {
            splitChild(node, i);
            if (compare(value(node.keys[i]), item) < 0) {
                i++;
            }
        }
        Node child = copy(node.children[i]);
        node.children[i] = child;
        insertNonFull(child, item);
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        synchronized (writerLock) {
            State current = state;
            if (!contains(current.root, item)) {
                return false;
            }
            Node root = copy(current.root);
            delete(root, item);
            if (root.count == 0) {
                root = root.children == null ? null : root.children[0];
            }
            state = new State(root, current.size - 1);
            return true;
        }
    }

    private void delete(Node node, T item) {
        int i = index(node, item);
        if (i < node.count && compare(value(node.keys[i]), item) == 0) {
            if (node.children == null) {
                for (int j = i + 1; j < node.count; j++) {
                    node.keys[j - 1] = node.keys[j];
                }
                node.keys[--node.count] = null;
                return;
            }
            if (node.children[i].count >= degree) {
                Node child = copy(node.children[i]);
                node.children[i] = child;
                Object predecessor = extreme(child, false);
                node.keys[i] = predecessor;
                delete(child, value(predecessor));
            } else if (node.children[i + 1].count >= degree) {
                Node child = copy(node.children[i + 1]);
                node.children[i + 1] = child;
                Object successor = extreme(child, true);
                node.keys[i] = successor;
                delete(child, value(successor));
            } else {
                Node child = mergeChildren(node, i);
                delete(child, item);
            }
            return;
        }

        Node child;
        if (node.children[i].count >= degree) {
            child = copy(node.children[i]);
            node.children[i] = child;
        } else if (i > 0 && node.children[i - 1].count >= degree) {
            child = copy(node.children[i]);
            Node sibling = copy(node.children[i - 1]);
            node.children[i] = child;
            node.children[i - 1] = sibling;
            borrowLeft(node, i, child, sibling);
        } else if (i < node.count && node.children[i + 1].count >= degree) {
            child = copy(node.children[i]);
            Node sibling = copy(node.children[i + 1]);
            node.children[i] = child;
            node.children[i + 1] = sibling;
            borrowRight(node, i, child, sibling);
        } else {
            child = mergeChildren(node, i < node.count ? i : i - 1);
        }
        delete(child, item);
    }

    private Node mergeChildren(Node parent, int at) {
        Node left = copy(parent.children[at]);
        Node right = parent.children[at + 1];
        int leftCount = left.count;
        left.keys[leftCount] = parent.keys[at];
        for (int i = 0; i < right.count; i++) {
            left.keys[leftCount + 1 + i] = right.keys[i];
        }
        if (left.children != null) {
            for (int i = 0; i <= right.count; i++) {
                left.children[leftCount + 1 + i] = right.children[i];
            }
        }
        left.count = leftCount + 1 + right.count;
        parent.children[at] = left;
        for (int i = at + 1; i < parent.count; i++) {
            parent.keys[i - 1] = parent.keys[i];
            parent.children[i] = parent.children[i + 1];
        }
        parent.keys[parent.count - 1] = null;
        parent.children[parent.count] = null;
        parent.count--;
        return left;
    }

    private void borrowLeft(Node parent, int at, Node child, Node sibling) {
        for (int i = child.count; i > 0; i--) {
            child.keys[i] = child.keys[i - 1];
        }
        if (child.children != null) {
            for (int i = child.count; i >= 0; i--) {
                child.children[i + 1] = child.children[i];
            }
            child.children[0] = sibling.children[sibling.count];
            sibling.children[sibling.count] = null;
        }
        child.keys[0] = parent.keys[at - 1];
        parent.keys[at - 1] = sibling.keys[sibling.count - 1];
        sibling.keys[--sibling.count] = null;
        child.count++;
    }

    private void borrowRight(Node parent, int at, Node child, Node sibling) {
        child.keys[child.count] = parent.keys[at];
        if (child.children != null) {
            child.children[child.count + 1] = sibling.children[0];
            for (int i = 1; i <= sibling.count; i++) {
                sibling.children[i - 1] = sibling.children[i];
            }
            sibling.children[sibling.count] = null;
        }
        parent.keys[at] = sibling.keys[0];
        for (int i = 1; i < sibling.count; i++) {
            sibling.keys[i - 1] = sibling.keys[i];
        }
        sibling.keys[--sibling.count] = null;
        child.count++;
    }

    private Object extreme(Node node, boolean first) {
        while (node.children != null) {
            node = node.children[first ? 0 : node.count];
        }
        return node.keys[first ? 0 : node.count - 1];
    }

    public T first() {
        Node root = state.root;
        if (root == null) {
            throw new IllegalStateException();
        }
        return value(extreme(root, true));
    }

    public T last() {
        Node root = state.root;
        if (root == null) {
            throw new IllegalStateException();
        }
        return value(extreme(root, false));
    }

    public int size() {
        return state.size;
    }

    public Object[] snapshot() {
        State current = state;
        Object[] result = new Object[current.size];
        if (current.root != null) {
            fill(current.root, result, 0);
        }
        return result;
    }

    private int fill(Node node, Object[] result, int offset) {
        for (int i = 0; i < node.count; i++) {
            if (node.children != null) {
                offset = fill(node.children[i], result, offset);
            }
            result[offset++] = node.keys[i];
        }
        if (node.children != null) {
            offset = fill(node.children[node.count], result, offset);
        }
        return offset;
    }
}

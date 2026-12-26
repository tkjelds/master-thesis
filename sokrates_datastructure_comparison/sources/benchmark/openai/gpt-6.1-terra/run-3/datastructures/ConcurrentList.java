@ConcurrentList.ThreadSafe
public final class ConcurrentList<E> {
    @interface ThreadSafe {}

    /*
     * Nodes are immutable. Readers use a single root snapshot without locking.
     * Writers build a new tree concurrently and briefly lock only to publish it.
     * A failed publication means another writer completed; the operation then
     * recomputes against the new root rather than waiting for a condition.
     *
     * The list is unbounded apart from the maximum int size and available memory.
     * Null elements are permitted.
     */
    private static final class Node {
        final Object value;
        final Node left;
        final Node right;
        final int height;
        final int size;

        Node(Object value, Node left, Node right) {
            this.value = value;
            this.left = left;
            this.right = right;
            this.height = 1 + max(height(left), height(right));
            this.size = 1 + size(left) + size(right);
        }
    }

    private volatile Node root;
    private final Object publicationLock = new Object();

    public ConcurrentList() {
    }

    public int size() {
        return size(root);
    }

    public boolean isEmpty() {
        return root == null;
    }

    @SuppressWarnings("unchecked")
    public E get(int index) {
        Node snapshot = root;
        checkElementIndex(index, size(snapshot));
        return (E) nodeAt(snapshot, index).value;
    }

    public void add(E element) {
        for (;;) {
            Node snapshot = root;
            int length = size(snapshot);
            checkCapacity(length);
            Node updated = insert(snapshot, length, element);
            synchronized (publicationLock) {
                if (root == snapshot) {
                    root = updated;
                    return;
                }
            }
        }
    }

    public void add(int index, E element) {
        for (;;) {
            Node snapshot = root;
            int length = size(snapshot);
            checkPositionIndex(index, length);
            checkCapacity(length);
            Node updated = insert(snapshot, index, element);
            synchronized (publicationLock) {
                if (root == snapshot) {
                    root = updated;
                    return;
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    public E set(int index, E element) {
        for (;;) {
            Node snapshot = root;
            checkElementIndex(index, size(snapshot));
            Object previous = nodeAt(snapshot, index).value;
            Node updated = replace(snapshot, index, element);
            synchronized (publicationLock) {
                if (root == snapshot) {
                    root = updated;
                    return (E) previous;
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    public E remove(int index) {
        for (;;) {
            Node snapshot = root;
            checkElementIndex(index, size(snapshot));
            Object previous = nodeAt(snapshot, index).value;
            Node updated = delete(snapshot, index);
            synchronized (publicationLock) {
                if (root == snapshot) {
                    root = updated;
                    return (E) previous;
                }
            }
        }
    }

    public void clear() {
        synchronized (publicationLock) {
            root = null;
        }
    }

    /*
     * Returns an independent, ordered snapshot of the list.
     */
    public Object[] toArray() {
        Node snapshot = root;
        Object[] result = new Object[size(snapshot)];
        copyInOrder(snapshot, result, 0);
        return result;
    }

    private static int copyInOrder(Node node, Object[] result, int offset) {
        if (node == null) {
            return offset;
        }
        offset = copyInOrder(node.left, result, offset);
        result[offset++] = node.value;
        return copyInOrder(node.right, result, offset);
    }

    private static Node nodeAt(Node node, int index) {
        while (true) {
            int leftSize = size(node.left);
            if (index < leftSize) {
                node = node.left;
            } else if (index == leftSize) {
                return node;
            } else {
                index -= leftSize + 1;
                node = node.right;
            }
        }
    }

    private static Node insert(Node node, int index, Object value) {
        if (node == null) {
            return new Node(value, null, null);
        }
        int leftSize = size(node.left);
        if (index <= leftSize) {
            return balance(new Node(
                    node.value, insert(node.left, index, value), node.right));
        }
        return balance(new Node(
                node.value, node.left,
                insert(node.right, index - leftSize - 1, value)));
    }

    private static Node replace(Node node, int index, Object value) {
        int leftSize = size(node.left);
        if (index < leftSize) {
            return new Node(node.value, replace(node.left, index, value), node.right);
        }
        if (index == leftSize) {
            return new Node(value, node.left, node.right);
        }
        return new Node(
                node.value, node.left,
                replace(node.right, index - leftSize - 1, value));
    }

    private static Node delete(Node node, int index) {
        int leftSize = size(node.left);
        if (index < leftSize) {
            return balance(new Node(
                    node.value, delete(node.left, index), node.right));
        }
        if (index > leftSize) {
            return balance(new Node(
                    node.value, node.left,
                    delete(node.right, index - leftSize - 1)));
        }
        if (node.left == null) {
            return node.right;
        }
        if (node.right == null) {
            return node.left;
        }
        Node successor = node.right;
        while (successor.left != null) {
            successor = successor.left;
        }
        return balance(new Node(successor.value, node.left, deleteMinimum(node.right)));
    }

    private static Node deleteMinimum(Node node) {
        if (node.left == null) {
            return node.right;
        }
        return balance(new Node(node.value, deleteMinimum(node.left), node.right));
    }

    private static Node balance(Node node) {
        int difference = height(node.left) - height(node.right);
        if (difference > 1) {
            Node left = node.left;
            if (height(left.left) < height(left.right)) {
                left = rotateLeft(left);
                node = new Node(node.value, left, node.right);
            }
            return rotateRight(node);
        }
        if (difference < -1) {
            Node right = node.right;
            if (height(right.right) < height(right.left)) {
                right = rotateRight(right);
                node = new Node(node.value, node.left, right);
            }
            return rotateLeft(node);
        }
        return node;
    }

    private static Node rotateLeft(Node node) {
        Node pivot = node.right;
        Node newLeft = new Node(node.value, node.left, pivot.left);
        return new Node(pivot.value, newLeft, pivot.right);
    }

    private static Node rotateRight(Node node) {
        Node pivot = node.left;
        Node newRight = new Node(node.value, pivot.right, node.right);
        return new Node(pivot.value, pivot.left, newRight);
    }

    private static int height(Node node) {
        return node == null ? 0 : node.height;
    }

    private static int size(Node node) {
        return node == null ? 0 : node.size;
    }

    private static int max(int a, int b) {
        return a >= b ? a : b;
    }

    private static void checkElementIndex(int index, int length) {
        if (index < 0 || index >= length) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + length);
        }
    }

    private static void checkPositionIndex(int index, int length) {
        if (index < 0 || index > length) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + length);
        }
    }

    private static void checkCapacity(int length) {
        if (length == 2147483647) {
            throw new IllegalStateException("list has reached its maximum size");
        }
    }
}

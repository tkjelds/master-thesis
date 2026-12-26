@ConcurrentList.ThreadSafe
public final class ConcurrentList<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E value;
        final Node<E> left;
        final Node<E> right;
        final int height;
        final int size;

        Node(E value, Node<E> left, Node<E> right) {
            this.value = value;
            this.left = left;
            this.right = right;
            this.height = 1 + Math.max(height(left), height(right));
            this.size = 1 + size(left) + size(right);
        }
    }

    private final Object writeLock = new Object();
    private volatile Node<E> root;

    private static int height(Node<?> node) {
        return node == null ? 0 : node.height;
    }

    private static int size(Node<?> node) {
        return node == null ? 0 : node.size;
    }

    private static <E> Node<E> rotateLeft(Node<E> node) {
        Node<E> right = node.right;
        Node<E> newLeft = new Node<E>(node.value, node.left, right.left);
        return new Node<E>(right.value, newLeft, right.right);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> newRight = new Node<E>(node.value, left.right, node.right);
        return new Node<E>(left.value, left.left, newRight);
    }

    private static <E> Node<E> balance(Node<E> node) {
        int difference = height(node.left) - height(node.right);

        if (difference > 1) {
            if (height(node.left.left) < height(node.left.right)) {
                node = new Node<E>(
                    node.value, rotateLeft(node.left), node.right);
            }
            return rotateRight(node);
        }

        if (difference < -1) {
            if (height(node.right.right) < height(node.right.left)) {
                node = new Node<E>(
                    node.value, node.left, rotateRight(node.right));
            }
            return rotateLeft(node);
        }

        return node;
    }

    private static <E> Node<E> insert(Node<E> node, int index, E value) {
        if (node == null) {
            return new Node<E>(value, null, null);
        }

        int leftSize = size(node.left);
        if (index <= leftSize) {
            return balance(new Node<E>(
                node.value, insert(node.left, index, value), node.right));
        }
        return balance(new Node<E>(
            node.value, node.left,
            insert(node.right, index - leftSize - 1, value)));
    }

    private static <E> Node<E> replace(Node<E> node, int index, E value) {
        int leftSize = size(node.left);
        if (index < leftSize) {
            return new Node<E>(
                node.value, replace(node.left, index, value), node.right);
        }
        if (index > leftSize) {
            return new Node<E>(
                node.value, node.left,
                replace(node.right, index - leftSize - 1, value));
        }
        return new Node<E>(value, node.left, node.right);
    }

    private static <E> Node<E> removeFirst(Node<E> node) {
        if (node.left == null) {
            return node.right;
        }
        return balance(new Node<E>(
            node.value, removeFirst(node.left), node.right));
    }

    private static <E> Node<E> removeAt(Node<E> node, int index) {
        int leftSize = size(node.left);
        if (index < leftSize) {
            return balance(new Node<E>(
                node.value, removeAt(node.left, index), node.right));
        }
        if (index > leftSize) {
            return balance(new Node<E>(
                node.value, node.left,
                removeAt(node.right, index - leftSize - 1)));
        }

        if (node.left == null) {
            return node.right;
        }
        if (node.right == null) {
            return node.left;
        }

        Node<E> successor = node.right;
        while (successor.left != null) {
            successor = successor.left;
        }
        return balance(new Node<E>(
            successor.value, node.left, removeFirst(node.right)));
    }

    private static <E> E valueAt(Node<E> node, int index) {
        while (true) {
            int leftSize = size(node.left);
            if (index < leftSize) {
                node = node.left;
            } else if (index > leftSize) {
                index -= leftSize + 1;
                node = node.right;
            } else {
                return node.value;
            }
        }
    }

    private static void checkElementIndex(int index, int size) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", size: " + size);
        }
    }

    private static void checkPositionIndex(int index, int size) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", size: " + size);
        }
    }

    private static void checkCapacity(int size) {
        if (size == Integer.MAX_VALUE) {
            throw new IllegalStateException("List is full");
        }
    }

    public int size() {
        return size(root);
    }

    public boolean isEmpty() {
        return root == null;
    }

    public E get(int index) {
        Node<E> snapshot = root;
        checkElementIndex(index, size(snapshot));
        return valueAt(snapshot, index);
    }

    public boolean add(E value) {
        synchronized (writeLock) {
            Node<E> current = root;
            int currentSize = size(current);
            checkCapacity(currentSize);
            root = insert(current, currentSize, value);
            return true;
        }
    }

    public void add(int index, E value) {
        synchronized (writeLock) {
            Node<E> current = root;
            int currentSize = size(current);
            checkPositionIndex(index, currentSize);
            checkCapacity(currentSize);
            root = insert(current, index, value);
        }
    }

    public E set(int index, E value) {
        synchronized (writeLock) {
            Node<E> current = root;
            checkElementIndex(index, size(current));
            E previous = valueAt(current, index);
            root = replace(current, index, value);
            return previous;
        }
    }

    public E remove(int index) {
        synchronized (writeLock) {
            Node<E> current = root;
            checkElementIndex(index, size(current));
            E previous = valueAt(current, index);
            root = removeAt(current, index);
            return previous;
        }
    }

    public void clear() {
        synchronized (writeLock) {
            root = null;
        }
    }

    private static int indexOf(Node<?> node, Object value, int offset) {
        if (node == null) {
            return -1;
        }

        int found = indexOf(node.left, value, offset);
        if (found >= 0) {
            return found;
        }

        int index = offset + size(node.left);
        if (value == null ? node.value == null : value.equals(node.value)) {
            return index;
        }
        return indexOf(node.right, value, index + 1);
    }

    public int indexOf(Object value) {
        return indexOf(root, value, 0);
    }

    public boolean contains(Object value) {
        return indexOf(value) >= 0;
    }

    public boolean remove(Object value) {
        while (true) {
            Node<E> snapshot = root;
            int index = indexOf(snapshot, value, 0);
            synchronized (writeLock) {
                if (root == snapshot) {
                    if (index < 0) {
                        return false;
                    }
                    root = removeAt(snapshot, index);
                    return true;
                }
            }
        }
    }

    private static int copyTo(Node<?> node, Object[] result, int index) {
        if (node == null) {
            return index;
        }
        index = copyTo(node.left, result, index);
        result[index++] = node.value;
        return copyTo(node.right, result, index);
    }

    public Object[] toArray() {
        Node<E> snapshot = root;
        Object[] result = new Object[size(snapshot)];
        copyTo(snapshot, result, 0);
        return result;
    }
}

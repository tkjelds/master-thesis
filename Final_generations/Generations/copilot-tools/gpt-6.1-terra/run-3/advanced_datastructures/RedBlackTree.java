interface Order<T> {
    int compare(T left, T right);
}

@RedBlackTree.ThreadSafe
public class RedBlackTree<T> {
    @interface ThreadSafe {}

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private static final class Node<E> {
        E item;
        Node<E> left;
        Node<E> right;
        Node<E> parent;
        boolean color = RED;

        Node(E item, Node<E> parent) {
            this.item = item;
            this.parent = parent;
        }
    }

    private final Order<T> order;
    private final Object monitor = new Object();
    private Node<T> root;
    private int count;
    private int readers;
    private int waitingWriters;
    private boolean writer;

    public RedBlackTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    private void readLock() {
        boolean interrupted = false;
        synchronized (monitor) {
            while (writer || waitingWriters != 0) {
                try {
                    monitor.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            readers++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void readUnlock() {
        synchronized (monitor) {
            readers--;
            if (readers == 0) {
                monitor.notifyAll();
            }
        }
    }

    private void writeLock() {
        boolean interrupted = false;
        synchronized (monitor) {
            waitingWriters++;
            try {
                while (writer || readers != 0) {
                    try {
                        monitor.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                writer = true;
            } finally {
                waitingWriters--;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void writeUnlock() {
        synchronized (monitor) {
            writer = false;
            monitor.notifyAll();
        }
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException();
        }
    }

    public boolean add(T item) {
        requireItem(item);
        writeLock();
        try {
            Node<T> parent = null;
            Node<T> current = root;
            int comparison = 0;
            while (current != null) {
                parent = current;
                comparison = order.compare(item, current.item);
                if (comparison == 0) {
                    return false;
                }
                current = comparison < 0 ? current.left : current.right;
            }
            Node<T> node = new Node<T>(item, parent);
            if (parent == null) {
                root = node;
            } else if (comparison < 0) {
                parent.left = node;
            } else {
                parent.right = node;
            }
            fixInsertion(node);
            count++;
            return true;
        } finally {
            writeUnlock();
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        writeLock();
        try {
            Node<T> node = find(item);
            if (node == null) {
                return false;
            }
            delete(node);
            count--;
            return true;
        } finally {
            writeUnlock();
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        readLock();
        try {
            return find(item) != null;
        } finally {
            readUnlock();
        }
    }

    public T first() {
        readLock();
        try {
            if (root == null) {
                throw new IllegalStateException();
            }
            return minimum(root).item;
        } finally {
            readUnlock();
        }
    }

    public T last() {
        readLock();
        try {
            if (root == null) {
                throw new IllegalStateException();
            }
            Node<T> node = root;
            while (node.right != null) {
                node = node.right;
            }
            return node.item;
        } finally {
            readUnlock();
        }
    }

    public int size() {
        readLock();
        try {
            return count;
        } finally {
            readUnlock();
        }
    }

    public Object[] snapshot() {
        readLock();
        try {
            Object[] result = new Object[count];
            copyInOrder(root, result, 0);
            return result;
        } finally {
            readUnlock();
        }
    }

    private int copyInOrder(Node<T> node, Object[] result, int index) {
        if (node == null) {
            return index;
        }
        index = copyInOrder(node.left, result, index);
        result[index++] = node.item;
        return copyInOrder(node.right, result, index);
    }

    private Node<T> find(T item) {
        Node<T> node = root;
        while (node != null) {
            int comparison = order.compare(item, node.item);
            if (comparison == 0) {
                return node;
            }
            node = comparison < 0 ? node.left : node.right;
        }
        return null;
    }

    private Node<T> minimum(Node<T> node) {
        while (node.left != null) {
            node = node.left;
        }
        return node;
    }

    private static <E> boolean colorOf(Node<E> node) {
        return node == null ? BLACK : node.color;
    }

    private static <E> Node<E> leftOf(Node<E> node) {
        return node == null ? null : node.left;
    }

    private static <E> Node<E> rightOf(Node<E> node) {
        return node == null ? null : node.right;
    }

    private static <E> void setColor(Node<E> node, boolean color) {
        if (node != null) {
            node.color = color;
        }
    }

    private void rotateLeft(Node<T> node) {
        Node<T> pivot = node.right;
        node.right = pivot.left;
        if (pivot.left != null) {
            pivot.left.parent = node;
        }
        pivot.parent = node.parent;
        if (node.parent == null) {
            root = pivot;
        } else if (node == node.parent.left) {
            node.parent.left = pivot;
        } else {
            node.parent.right = pivot;
        }
        pivot.left = node;
        node.parent = pivot;
    }

    private void rotateRight(Node<T> node) {
        Node<T> pivot = node.left;
        node.left = pivot.right;
        if (pivot.right != null) {
            pivot.right.parent = node;
        }
        pivot.parent = node.parent;
        if (node.parent == null) {
            root = pivot;
        } else if (node == node.parent.right) {
            node.parent.right = pivot;
        } else {
            node.parent.left = pivot;
        }
        pivot.right = node;
        node.parent = pivot;
    }

    private void fixInsertion(Node<T> node) {
        while (node.parent != null && node.parent.color == RED) {
            Node<T> parent = node.parent;
            Node<T> grandparent = parent.parent;
            if (parent == grandparent.left) {
                Node<T> uncle = grandparent.right;
                if (colorOf(uncle) == RED) {
                    parent.color = BLACK;
                    uncle.color = BLACK;
                    grandparent.color = RED;
                    node = grandparent;
                } else {
                    if (node == parent.right) {
                        node = parent;
                        rotateLeft(node);
                        parent = node.parent;
                        grandparent = parent.parent;
                    }
                    parent.color = BLACK;
                    grandparent.color = RED;
                    rotateRight(grandparent);
                }
            } else {
                Node<T> uncle = grandparent.left;
                if (colorOf(uncle) == RED) {
                    parent.color = BLACK;
                    uncle.color = BLACK;
                    grandparent.color = RED;
                    node = grandparent;
                } else {
                    if (node == parent.left) {
                        node = parent;
                        rotateRight(node);
                        parent = node.parent;
                        grandparent = parent.parent;
                    }
                    parent.color = BLACK;
                    grandparent.color = RED;
                    rotateLeft(grandparent);
                }
            }
        }
        root.color = BLACK;
    }

    private void transplant(Node<T> oldNode, Node<T> newNode) {
        if (oldNode.parent == null) {
            root = newNode;
        } else if (oldNode == oldNode.parent.left) {
            oldNode.parent.left = newNode;
        } else {
            oldNode.parent.right = newNode;
        }
        if (newNode != null) {
            newNode.parent = oldNode.parent;
        }
    }

    private void delete(Node<T> node) {
        Node<T> moved = node;
        boolean removedColor = moved.color;
        Node<T> child;
        Node<T> childParent;
        if (node.left == null) {
            child = node.right;
            childParent = node.parent;
            transplant(node, node.right);
        } else if (node.right == null) {
            child = node.left;
            childParent = node.parent;
            transplant(node, node.left);
        } else {
            moved = minimum(node.right);
            removedColor = moved.color;
            child = moved.right;
            if (moved.parent == node) {
                childParent = moved;
            } else {
                childParent = moved.parent;
                transplant(moved, moved.right);
                moved.right = node.right;
                moved.right.parent = moved;
            }
            transplant(node, moved);
            moved.left = node.left;
            moved.left.parent = moved;
            moved.color = node.color;
        }
        if (removedColor == BLACK) {
            fixDeletion(child, childParent);
        }
    }

    private void fixDeletion(Node<T> node, Node<T> parent) {
        while (node != root && colorOf(node) == BLACK) {
            if (node == parent.left) {
                Node<T> sibling = parent.right;
                if (colorOf(sibling) == RED) {
                    sibling.color = BLACK;
                    parent.color = RED;
                    rotateLeft(parent);
                    sibling = parent.right;
                }
                if (colorOf(leftOf(sibling)) == BLACK
                        && colorOf(rightOf(sibling)) == BLACK) {
                    setColor(sibling, RED);
                    node = parent;
                    parent = node.parent;
                } else {
                    if (colorOf(rightOf(sibling)) == BLACK) {
                        setColor(leftOf(sibling), BLACK);
                        setColor(sibling, RED);
                        rotateRight(sibling);
                        sibling = parent.right;
                    }
                    sibling.color = parent.color;
                    parent.color = BLACK;
                    setColor(sibling.right, BLACK);
                    rotateLeft(parent);
                    node = root;
                    parent = null;
                }
            } else {
                Node<T> sibling = parent.left;
                if (colorOf(sibling) == RED) {
                    sibling.color = BLACK;
                    parent.color = RED;
                    rotateRight(parent);
                    sibling = parent.left;
                }
                if (colorOf(rightOf(sibling)) == BLACK
                        && colorOf(leftOf(sibling)) == BLACK) {
                    setColor(sibling, RED);
                    node = parent;
                    parent = node.parent;
                } else {
                    if (colorOf(leftOf(sibling)) == BLACK) {
                        setColor(rightOf(sibling), BLACK);
                        setColor(sibling, RED);
                        rotateLeft(sibling);
                        sibling = parent.left;
                    }
                    sibling.color = parent.color;
                    parent.color = BLACK;
                    setColor(sibling.left, BLACK);
                    rotateRight(parent);
                    node = root;
                    parent = null;
                }
            }
        }
        setColor(node, BLACK);
    }
}

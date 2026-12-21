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
    private Node<T> root;
    private int count;

    private final Object gate = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writing;

    public RedBlackTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    private void readLock() {
        boolean interrupted = false;
        synchronized (gate) {
            while (writing || waitingWriters != 0) {
                try {
                    gate.wait();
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
        synchronized (gate) {
            readers--;
            if (readers == 0) {
                gate.notifyAll();
            }
        }
    }

    private void writeLock() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            while (writing || readers != 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingWriters--;
            writing = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void writeUnlock() {
        synchronized (gate) {
            writing = false;
            gate.notifyAll();
        }
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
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
        if (item == null) {
            throw new NullPointerException();
        }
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
        if (item == null) {
            throw new NullPointerException();
        }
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

    private boolean colorOf(Node<T> node) {
        return node == null ? BLACK : node.color;
    }

    private void rotateLeft(Node<T> node) {
        Node<T> right = node.right;
        node.right = right.left;
        if (right.left != null) {
            right.left.parent = node;
        }
        right.parent = node.parent;
        if (node.parent == null) {
            root = right;
        } else if (node == node.parent.left) {
            node.parent.left = right;
        } else {
            node.parent.right = right;
        }
        right.left = node;
        node.parent = right;
    }

    private void rotateRight(Node<T> node) {
        Node<T> left = node.left;
        node.left = left.right;
        if (left.right != null) {
            left.right.parent = node;
        }
        left.parent = node.parent;
        if (node.parent == null) {
            root = left;
        } else if (node == node.parent.right) {
            node.parent.right = left;
        } else {
            node.parent.left = left;
        }
        left.right = node;
        node.parent = left;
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

    private void replace(Node<T> oldNode, Node<T> newNode) {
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
        Node<T> removed = node;
        boolean removedColor = removed.color;
        Node<T> child;
        Node<T> childParent;
        if (node.left == null) {
            child = node.right;
            childParent = node.parent;
            replace(node, child);
        } else if (node.right == null) {
            child = node.left;
            childParent = node.parent;
            replace(node, child);
        } else {
            removed = minimum(node.right);
            removedColor = removed.color;
            child = removed.right;
            if (removed.parent == node) {
                childParent = removed;
            } else {
                childParent = removed.parent;
                replace(removed, child);
                removed.right = node.right;
                removed.right.parent = removed;
            }
            replace(node, removed);
            removed.left = node.left;
            removed.left.parent = removed;
            removed.color = node.color;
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
                if (sibling == null) {
                    node = parent;
                    parent = node.parent;
                } else if (colorOf(sibling.left) == BLACK &&
                           colorOf(sibling.right) == BLACK) {
                    sibling.color = RED;
                    node = parent;
                    parent = node.parent;
                } else {
                    if (colorOf(sibling.right) == BLACK) {
                        sibling.left.color = BLACK;
                        sibling.color = RED;
                        rotateRight(sibling);
                        sibling = parent.right;
                    }
                    sibling.color = parent.color;
                    parent.color = BLACK;
                    sibling.right.color = BLACK;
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
                if (sibling == null) {
                    node = parent;
                    parent = node.parent;
                } else if (colorOf(sibling.left) == BLACK &&
                           colorOf(sibling.right) == BLACK) {
                    sibling.color = RED;
                    node = parent;
                    parent = node.parent;
                } else {
                    if (colorOf(sibling.left) == BLACK) {
                        sibling.right.color = BLACK;
                        sibling.color = RED;
                        rotateLeft(sibling);
                        sibling = parent.left;
                    }
                    sibling.color = parent.color;
                    parent.color = BLACK;
                    sibling.left.color = BLACK;
                    rotateRight(parent);
                    node = root;
                    parent = null;
                }
            }
        }
        if (node != null) {
            node.color = BLACK;
        }
    }
}

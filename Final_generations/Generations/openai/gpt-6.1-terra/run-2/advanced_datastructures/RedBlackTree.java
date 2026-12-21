interface Order<T> {
    int compare(T left, T right);
}

@RedBlackTree.ThreadSafe
public class RedBlackTree<T> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        E item;
        Node<E> parent;
        Node<E> left;
        Node<E> right;
        boolean red;

        Node(E item, Node<E> parent) {
            this.item = item;
            this.parent = parent;
            this.red = true;
        }
    }

    private final Order<T> order;
    private Node<T> root;
    private int count;

    /*
     * Readers may run concurrently. Writers have exclusive access, and
     * waiting writers prevent new readers from entering.
     */
    private final Object gate = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writer;

    public RedBlackTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    private void lockRead() {
        boolean interrupted = false;
        synchronized (gate) {
            while (writer || waitingWriters != 0) {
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

    private void unlockRead() {
        synchronized (gate) {
            readers--;
            if (readers == 0) {
                gate.notifyAll();
            }
        }
    }

    private void lockWrite() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            while (writer || readers != 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingWriters--;
            writer = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void unlockWrite() {
        synchronized (gate) {
            writer = false;
            gate.notifyAll();
        }
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        lockWrite();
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

            Node<T> inserted = new Node<T>(item, parent);
            if (parent == null) {
                root = inserted;
            } else if (comparison < 0) {
                parent.left = inserted;
            } else {
                parent.right = inserted;
            }

            fixInsertion(inserted);
            count++;
            return true;
        } finally {
            unlockWrite();
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        lockWrite();
        try {
            Node<T> node = find(item);
            if (node == null) {
                return false;
            }
            deleteNode(node);
            count--;
            return true;
        } finally {
            unlockWrite();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        lockRead();
        try {
            return find(item) != null;
        } finally {
            unlockRead();
        }
    }

    public T first() {
        lockRead();
        try {
            if (root == null) {
                throw new IllegalStateException();
            }
            return minimum(root).item;
        } finally {
            unlockRead();
        }
    }

    public T last() {
        lockRead();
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
            unlockRead();
        }
    }

    public int size() {
        lockRead();
        try {
            return count;
        } finally {
            unlockRead();
        }
    }

    public Object[] snapshot() {
        lockRead();
        try {
            Object[] result = new Object[count];
            Node<T> node = root == null ? null : minimum(root);
            int index = 0;
            while (node != null) {
                result[index++] = node.item;
                node = successor(node);
            }
            return result;
        } finally {
            unlockRead();
        }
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

    private Node<T> successor(Node<T> node) {
        if (node.right != null) {
            return minimum(node.right);
        }
        Node<T> parent = node.parent;
        while (parent != null && node == parent.right) {
            node = parent;
            parent = parent.parent;
        }
        return parent;
    }

    private boolean isRed(Node<T> node) {
        return node != null && node.red;
    }

    private void setRed(Node<T> node, boolean red) {
        if (node != null) {
            node.red = red;
        }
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
        while (node.parent != null && node.parent.red) {
            Node<T> parent = node.parent;
            Node<T> grandparent = parent.parent;

            if (parent == grandparent.left) {
                Node<T> uncle = grandparent.right;
                if (isRed(uncle)) {
                    parent.red = false;
                    uncle.red = false;
                    grandparent.red = true;
                    node = grandparent;
                } else {
                    if (node == parent.right) {
                        node = parent;
                        rotateLeft(node);
                    }
                    node.parent.red = false;
                    node.parent.parent.red = true;
                    rotateRight(node.parent.parent);
                }
            } else {
                Node<T> uncle = grandparent.left;
                if (isRed(uncle)) {
                    parent.red = false;
                    uncle.red = false;
                    grandparent.red = true;
                    node = grandparent;
                } else {
                    if (node == parent.left) {
                        node = parent;
                        rotateRight(node);
                    }
                    node.parent.red = false;
                    node.parent.parent.red = true;
                    rotateLeft(node.parent.parent);
                }
            }
        }
        root.red = false;
    }

    private void transplant(Node<T> oldNode, Node<T> replacement) {
        if (oldNode.parent == null) {
            root = replacement;
        } else if (oldNode == oldNode.parent.left) {
            oldNode.parent.left = replacement;
        } else {
            oldNode.parent.right = replacement;
        }
        if (replacement != null) {
            replacement.parent = oldNode.parent;
        }
    }

    private void deleteNode(Node<T> node) {
        Node<T> removed = node;
        boolean removedWasRed = removed.red;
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
            removed = minimum(node.right);
            removedWasRed = removed.red;
            child = removed.right;

            if (removed.parent == node) {
                childParent = removed;
            } else {
                childParent = removed.parent;
                transplant(removed, removed.right);
                removed.right = node.right;
                removed.right.parent = removed;
            }

            transplant(node, removed);
            removed.left = node.left;
            removed.left.parent = removed;
            removed.red = node.red;
        }

        if (!removedWasRed) {
            fixDeletion(child, childParent);
        }
    }

    private void fixDeletion(Node<T> node, Node<T> parent) {
        while (node != root && !isRed(node)) {
            if (node == parent.left) {
                Node<T> sibling = parent.right;

                if (isRed(sibling)) {
                    sibling.red = false;
                    parent.red = true;
                    rotateLeft(parent);
                    sibling = parent.right;
                }

                if (sibling == null ||
                        (!isRed(sibling.left) && !isRed(sibling.right))) {
                    setRed(sibling, true);
                    node = parent;
                    parent = node.parent;
                } else {
                    if (!isRed(sibling.right)) {
                        setRed(sibling.left, false);
                        sibling.red = true;
                        rotateRight(sibling);
                        sibling = parent.right;
                    }
                    sibling.red = parent.red;
                    parent.red = false;
                    setRed(sibling.right, false);
                    rotateLeft(parent);
                    node = root;
                    parent = null;
                }
            } else {
                Node<T> sibling = parent.left;

                if (isRed(sibling)) {
                    sibling.red = false;
                    parent.red = true;
                    rotateRight(parent);
                    sibling = parent.left;
                }

                if (sibling == null ||
                        (!isRed(sibling.left) && !isRed(sibling.right))) {
                    setRed(sibling, true);
                    node = parent;
                    parent = node.parent;
                } else {
                    if (!isRed(sibling.left)) {
                        setRed(sibling.right, false);
                        sibling.red = true;
                        rotateLeft(sibling);
                        sibling = parent.left;
                    }
                    sibling.red = parent.red;
                    parent.red = false;
                    setRed(sibling.left, false);
                    rotateRight(parent);
                    node = root;
                    parent = null;
                }
            }
        }
        setRed(node, false);
    }
}

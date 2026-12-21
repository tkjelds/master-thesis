interface Order<T> {
    int compare(T left, T right);
}

@RedBlackTree.ThreadSafe
public class RedBlackTree<T> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E item;
        volatile Node<E> left;
        volatile Node<E> right;
        volatile Node<E> parent;
        volatile boolean red;

        Node(E item, Node<E> parent) {
            this.item = item;
            this.parent = parent;
            this.red = true;
        }
    }

    private static final class SnapshotState<E> {
        final Object[] items;
        int count;

        SnapshotState(int size) {
            this.items = new Object[size];
        }
    }

    private final Order<T> order;
    private final Object writerLock = new Object();
    private volatile Node<T> root;
    private volatile int count;
    private volatile long version;

    public RedBlackTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        synchronized (writerLock) {
            version++;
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

                Node<T> added = new Node<T>(item, parent);
                if (parent == null) {
                    root = added;
                } else if (comparison < 0) {
                    parent.left = added;
                } else {
                    parent.right = added;
                }

                fixAfterInsertion(added);
                count++;
                return true;
            } finally {
                version++;
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        synchronized (writerLock) {
            version++;
            try {
                Node<T> node = findNode(item);
                if (node == null) {
                    return false;
                }

                deleteNode(node);
                count--;
                return true;
            } finally {
                version++;
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        for (;;) {
            long before = version;
            if ((before & 1L) != 0L) {
                awaitWriter();
                continue;
            }

            Node<T> current = root;
            boolean found = false;
            while (current != null) {
                int comparison = order.compare(item, current.item);
                if (comparison == 0) {
                    found = true;
                    break;
                }
                current = comparison < 0 ? current.left : current.right;
            }

            if (version == before) {
                return found;
            }
        }
    }

    public T first() {
        for (;;) {
            long before = version;
            if ((before & 1L) != 0L) {
                awaitWriter();
                continue;
            }

            Node<T> current = root;
            if (current != null) {
                while (current.left != null) {
                    current = current.left;
                }
            }

            if (version == before) {
                if (current == null) {
                    throw new IllegalStateException();
                }
                return current.item;
            }
        }
    }

    public T last() {
        for (;;) {
            long before = version;
            if ((before & 1L) != 0L) {
                awaitWriter();
                continue;
            }

            Node<T> current = root;
            if (current != null) {
                while (current.right != null) {
                    current = current.right;
                }
            }

            if (version == before) {
                if (current == null) {
                    throw new IllegalStateException();
                }
                return current.item;
            }
        }
    }

    public int size() {
        for (;;) {
            long before = version;
            if ((before & 1L) != 0L) {
                awaitWriter();
                continue;
            }

            int observedCount = count;
            if (version == before) {
                return observedCount;
            }
        }
    }

    public Object[] snapshot() {
        for (;;) {
            long before = version;
            if ((before & 1L) != 0L) {
                awaitWriter();
                continue;
            }

            SnapshotState<T> state = new SnapshotState<T>(count);
            boolean complete = copyInOrder(root, state);
            if (complete && state.count == state.items.length && version == before) {
                return state.items;
            }
        }
    }

    private void awaitWriter() {
        synchronized (writerLock) {
        }
    }

    private Node<T> findNode(T item) {
        Node<T> current = root;
        while (current != null) {
            int comparison = order.compare(item, current.item);
            if (comparison == 0) {
                return current;
            }
            current = comparison < 0 ? current.left : current.right;
        }
        return null;
    }

    private boolean copyInOrder(Node<T> node, SnapshotState<T> state) {
        if (node == null) {
            return true;
        }
        if (!copyInOrder(node.left, state) || state.count == state.items.length) {
            return false;
        }
        state.items[state.count++] = node.item;
        return copyInOrder(node.right, state);
    }

    private void fixAfterInsertion(Node<T> node) {
        node.red = true;

        while (node != null && node != root && isRed(node.parent)) {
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
                        parent = node.parent;
                        grandparent = parent.parent;
                    }
                    parent.red = false;
                    grandparent.red = true;
                    rotateRight(grandparent);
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
                        parent = node.parent;
                        grandparent = parent.parent;
                    }
                    parent.red = false;
                    grandparent.red = true;
                    rotateLeft(grandparent);
                }
            }
        }

        if (root != null) {
            root.red = false;
        }
    }

    private void deleteNode(Node<T> node) {
        Node<T> replacement;
        Node<T> replacementParent;
        boolean replacementIsLeft;
        boolean removedWasRed;

        if (node.left == null) {
            replacement = node.right;
            replacementParent = node.parent;
            replacementIsLeft = replacementParent != null && node == replacementParent.left;
            transplant(node, node.right);
            if (replacement != null) {
                replacementParent = replacement.parent;
            }
            removedWasRed = !isRed(node);
        } else if (node.right == null) {
            replacement = node.left;
            replacementParent = node.parent;
            replacementIsLeft = replacementParent != null && node == replacementParent.left;
            transplant(node, node.left);
            if (replacement != null) {
                replacementParent = replacement.parent;
            }
            removedWasRed = !isRed(node);
        } else {
            Node<T> successor = minimum(node.right);
            removedWasRed = !isRed(successor);
            replacement = successor.right;

            if (successor.parent == node) {
                replacementParent = successor;
                replacementIsLeft = false;
                if (replacement != null) {
                    replacement.parent = successor;
                }
            } else {
                replacementParent = successor.parent;
                replacementIsLeft = successor == replacementParent.left;
                transplant(successor, successor.right);
                successor.right = node.right;
                successor.right.parent = successor;
            }

            transplant(node, successor);
            successor.left = node.left;
            successor.left.parent = successor;
            successor.red = node.red;
        }

        if (removedWasRed) {
            fixAfterDeletion(replacement, replacementParent, replacementIsLeft);
        }
    }

    private void fixAfterDeletion(Node<T> node, Node<T> parent, boolean nodeIsLeft) {
        while (node != root && !isRed(node)) {
            if (parent == null) {
                break;
            }

            boolean isLeft = node != null ? node == parent.left : nodeIsLeft;
            if (isLeft) {
                Node<T> sibling = parent.right;
                if (isRed(sibling)) {
                    sibling.red = false;
                    parent.red = true;
                    rotateLeft(parent);
                    sibling = parent.right;
                }

                if (!isRed(sibling == null ? null : sibling.left)
                        && !isRed(sibling == null ? null : sibling.right)) {
                    if (sibling != null) {
                        sibling.red = true;
                    }
                    node = parent;
                    parent = node.parent;
                    nodeIsLeft = parent != null && node == parent.left;
                } else {
                    if (!isRed(sibling == null ? null : sibling.right)) {
                        if (sibling != null && sibling.left != null) {
                            sibling.left.red = false;
                        }
                        if (sibling != null) {
                            sibling.red = true;
                            rotateRight(sibling);
                        }
                        sibling = parent.right;
                    }

                    if (sibling != null) {
                        sibling.red = parent.red;
                        if (sibling.right != null) {
                            sibling.right.red = false;
                        }
                    }
                    parent.red = false;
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

                if (!isRed(sibling == null ? null : sibling.right)
                        && !isRed(sibling == null ? null : sibling.left)) {
                    if (sibling != null) {
                        sibling.red = true;
                    }
                    node = parent;
                    parent = node.parent;
                    nodeIsLeft = parent != null && node == parent.left;
                } else {
                    if (!isRed(sibling == null ? null : sibling.left)) {
                        if (sibling != null && sibling.right != null) {
                            sibling.right.red = false;
                        }
                        if (sibling != null) {
                            sibling.red = true;
                            rotateLeft(sibling);
                        }
                        sibling = parent.left;
                    }

                    if (sibling != null) {
                        sibling.red = parent.red;
                        if (sibling.left != null) {
                            sibling.left.red = false;
                        }
                    }
                    parent.red = false;
                    rotateRight(parent);
                    node = root;
                    parent = null;
                }
            }
        }

        if (node != null) {
            node.red = false;
        }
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

    private Node<T> minimum(Node<T> node) {
        while (node.left != null) {
            node = node.left;
        }
        return node;
    }

    private boolean isRed(Node<T> node) {
        return node != null && node.red;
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
}

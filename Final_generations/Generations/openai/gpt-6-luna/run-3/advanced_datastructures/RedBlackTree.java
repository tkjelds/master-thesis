@RedBlackTree.ThreadSafe
public final class RedBlackTree<T> {
    @interface ThreadSafe {}

    public interface Order<E> {
        int compare(E left, E right);
    }

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private final Order<T> order;
    private final Object writerMonitor = new Object();

    /*
     * Writers are serialized with each other, but readers do not acquire this
     * monitor. The version brackets every structural update so optimistic
     * readers can retry rather than observe an intermediate tree.
     */
    private volatile long version;
    private volatile Node root;
    private volatile int elementCount;

    private final class Node {
        final T item;
        volatile Node left;
        volatile Node right;
        volatile Node parent;
        volatile boolean color;

        Node(T item, boolean color, Node parent) {
            this.item = item;
            this.color = color;
            this.parent = parent;
        }
    }

    public RedBlackTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        synchronized (writerMonitor) {
            Node parent = null;
            Node current = root;
            int comparison = 0;

            while (current != null) {
                parent = current;
                comparison = order.compare(item, current.item);
                if (comparison == 0) {
                    return false;
                }
                current = comparison < 0 ? current.left : current.right;
            }

            Node inserted = new Node(item, RED, parent);
            version++;
            try {
                if (parent == null) {
                    root = inserted;
                } else if (comparison < 0) {
                    parent.left = inserted;
                } else {
                    parent.right = inserted;
                }

                fixAfterInsertion(inserted);
                elementCount++;
                return true;
            } finally {
                version++;
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        synchronized (writerMonitor) {
            Node target = root;
            while (target != null) {
                int comparison = order.compare(item, target.item);
                if (comparison == 0) {
                    break;
                }
                target = comparison < 0 ? target.left : target.right;
            }

            if (target == null) {
                return false;
            }

            version++;
            try {
                deleteNode(target);
                elementCount--;
                return true;
            } finally {
                version++;
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        for (;;) {
            long observedVersion = readVersion();
            Node current = root;
            boolean found = false;

            while (current != null) {
                int comparison = order.compare(item, current.item);
                if (comparison == 0) {
                    found = true;
                    break;
                }
                current = comparison < 0 ? current.left : current.right;
            }

            if (version == observedVersion) {
                return found;
            }
        }
    }

    public T first() {
        for (;;) {
            long observedVersion = readVersion();
            Node current = root;

            if (current != null) {
                while (current.left != null) {
                    current = current.left;
                }
            }

            if (version == observedVersion) {
                if (current == null) {
                    throw new IllegalStateException("tree is empty");
                }
                return current.item;
            }
        }
    }

    public T last() {
        for (;;) {
            long observedVersion = readVersion();
            Node current = root;

            if (current != null) {
                while (current.right != null) {
                    current = current.right;
                }
            }

            if (version == observedVersion) {
                if (current == null) {
                    throw new IllegalStateException("tree is empty");
                }
                return current.item;
            }
        }
    }

    public int size() {
        for (;;) {
            long observedVersion = readVersion();
            int result = elementCount;
            if (version == observedVersion) {
                return result;
            }
        }
    }

    public Object[] snapshot() {
        synchronized (writerMonitor) {
            Object[] result = new Object[elementCount];
            int[] index = new int[1];
            copyInOrder(root, result, index);
            return result;
        }
    }

    private long readVersion() {
        for (;;) {
            long observed = version;
            if ((observed & 1L) == 0L) {
                return observed;
            }
        }
    }

    private void copyInOrder(Node node, Object[] result, int[] index) {
        if (node == null) {
            return;
        }
        copyInOrder(node.left, result, index);
        result[index[0]++] = node.item;
        copyInOrder(node.right, result, index);
    }

    private void fixAfterInsertion(Node node) {
        Node current = node;
        current.color = RED;

        while (current != root && colorOf(parentOf(current)) == RED) {
            Node parent = parentOf(current);
            Node grandparent = parentOf(parent);

            if (parent == leftOf(grandparent)) {
                Node uncle = rightOf(grandparent);
                if (colorOf(uncle) == RED) {
                    setColor(parent, BLACK);
                    setColor(uncle, BLACK);
                    setColor(grandparent, RED);
                    current = grandparent;
                } else {
                    if (current == rightOf(parent)) {
                        current = parent;
                        rotateLeft(current);
                        parent = parentOf(current);
                        grandparent = parentOf(parent);
                    }
                    setColor(parent, BLACK);
                    setColor(grandparent, RED);
                    rotateRight(grandparent);
                }
            } else {
                Node uncle = leftOf(grandparent);
                if (colorOf(uncle) == RED) {
                    setColor(parent, BLACK);
                    setColor(uncle, BLACK);
                    setColor(grandparent, RED);
                    current = grandparent;
                } else {
                    if (current == leftOf(parent)) {
                        current = parent;
                        rotateRight(current);
                        parent = parentOf(current);
                        grandparent = parentOf(parent);
                    }
                    setColor(parent, BLACK);
                    setColor(grandparent, RED);
                    rotateLeft(grandparent);
                }
            }
        }

        setColor(root, BLACK);
    }

    private void deleteNode(Node target) {
        Node moved = target;
        boolean originalColor = moved.color;
        Node replacement;
        Node replacementParent;
        boolean replacementIsLeft;

        if (target.left == null) {
            replacement = target.right;
            replacementParent = target.parent;
            replacementIsLeft =
                    replacementParent != null && target == replacementParent.left;
            transplant(target, target.right);
        } else if (target.right == null) {
            replacement = target.left;
            replacementParent = target.parent;
            replacementIsLeft =
                    replacementParent != null && target == replacementParent.left;
            transplant(target, target.left);
        } else {
            moved = minimum(target.right);
            originalColor = moved.color;
            replacement = moved.right;

            if (moved.parent == target) {
                replacementParent = moved;
                replacementIsLeft = false;
                if (replacement != null) {
                    replacement.parent = moved;
                }
            } else {
                replacementParent = moved.parent;
                replacementIsLeft = true;
                transplant(moved, moved.right);
                moved.right = target.right;
                moved.right.parent = moved;
            }

            transplant(target, moved);
            moved.left = target.left;
            moved.left.parent = moved;
            moved.color = target.color;
        }

        if (originalColor == BLACK) {
            fixAfterDeletion(replacement, replacementParent, replacementIsLeft);
        }
    }

    private void fixAfterDeletion(Node node, Node parent, boolean nodeIsLeft) {
        Node current = node;
        Node currentParent = parent;
        boolean currentIsLeft = nodeIsLeft;

        while (current != root && colorOf(current) == BLACK) {
            if (currentParent == null) {
                break;
            }

            boolean isLeft = current != null
                    ? current == currentParent.left
                    : currentIsLeft;

            if (isLeft) {
                Node sibling = currentParent.right;

                if (colorOf(sibling) == RED) {
                    setColor(sibling, BLACK);
                    setColor(currentParent, RED);
                    rotateLeft(currentParent);
                    sibling = currentParent.right;
                }

                if (colorOf(leftOf(sibling)) == BLACK
                        && colorOf(rightOf(sibling)) == BLACK) {
                    setColor(sibling, RED);
                    current = currentParent;
                    currentParent = current.parent;
                    currentIsLeft = currentParent != null
                            && current == currentParent.left;
                } else {
                    if (colorOf(rightOf(sibling)) == BLACK) {
                        setColor(leftOf(sibling), BLACK);
                        setColor(sibling, RED);
                        rotateRight(sibling);
                        sibling = currentParent.right;
                    }

                    setColor(sibling, colorOf(currentParent));
                    setColor(currentParent, BLACK);
                    setColor(rightOf(sibling), BLACK);
                    rotateLeft(currentParent);
                    current = root;
                    currentParent = null;
                }
            } else {
                Node sibling = currentParent.left;

                if (colorOf(sibling) == RED) {
                    setColor(sibling, BLACK);
                    setColor(currentParent, RED);
                    rotateRight(currentParent);
                    sibling = currentParent.left;
                }

                if (colorOf(rightOf(sibling)) == BLACK
                        && colorOf(leftOf(sibling)) == BLACK) {
                    setColor(sibling, RED);
                    current = currentParent;
                    currentParent = current.parent;
                    currentIsLeft = currentParent != null
                            && current == currentParent.left;
                } else {
                    if (colorOf(leftOf(sibling)) == BLACK) {
                        setColor(rightOf(sibling), BLACK);
                        setColor(sibling, RED);
                        rotateLeft(sibling);
                        sibling = currentParent.left;
                    }

                    setColor(sibling, colorOf(currentParent));
                    setColor(currentParent, BLACK);
                    setColor(leftOf(sibling), BLACK);
                    rotateRight(currentParent);
                    current = root;
                    currentParent = null;
                }
            }
        }

        setColor(current, BLACK);
    }

    private void transplant(Node oldNode, Node newNode) {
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

    private Node minimum(Node node) {
        Node current = node;
        while (current.left != null) {
            current = current.left;
        }
        return current;
    }

    private void rotateLeft(Node node) {
        if (node == null) {
            return;
        }

        Node pivot = node.right;
        if (pivot == null) {
            return;
        }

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

    private void rotateRight(Node node) {
        if (node == null) {
            return;
        }

        Node pivot = node.left;
        if (pivot == null) {
            return;
        }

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

    private static boolean colorOf(RedBlackTree<?>.Node node) {
        return node == null ? BLACK : node.color;
    }

    private static void setColor(RedBlackTree<?>.Node node, boolean color) {
        if (node != null) {
            node.color = color;
        }
    }

    private static RedBlackTree<?>.Node parentOf(RedBlackTree<?>.Node node) {
        return node == null ? null : node.parent;
    }

    private static RedBlackTree<?>.Node leftOf(RedBlackTree<?>.Node node) {
        return node == null ? null : node.left;
    }

    private static RedBlackTree<?>.Node rightOf(RedBlackTree<?>.Node node) {
        return node == null ? null : node.right;
    }
}

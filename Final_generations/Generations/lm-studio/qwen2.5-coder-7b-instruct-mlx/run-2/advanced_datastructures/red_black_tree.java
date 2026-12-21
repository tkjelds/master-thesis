interface Order<T> {
    int compare(T left, T right);
}

@RedBlackTree.ThreadSafe
class RedBlackTree<T> {
    @interface ThreadSafe {}

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private class Node {
        T item;
        Node left, right;
        boolean color;

        Node(T item) {
            this.item = item;
            left = right = null;
            color = RED;
        }
    }

    private Node root;

    public RedBlackTree(Order<T> order) {
        if (order == null) throw new NullPointerException();
        this.order = order;
    }

    private Order<T> order;

    public synchronized boolean add(T item) {
        if (item == null) throw new NullPointerException();
        root = addRecursive(root, item);
        root.color = BLACK;
        return true; // RedBlackTree doesn't support duplicates
    }

    private Node addRecursive(Node node, T item) {
        if (node == null) return new Node(item);
        int cmp = order.compare(item, node.item);
        if (cmp < 0) {
            node.left = addRecursive(node.left, item);
        } else if (cmp > 0) {
            node.right = addRecursive(node.right, item);
        }

        return fixAfterInsertion(node);
    }

    private Node fixAfterInsertion(Node node) {
        if (node.color == RED && node.parent().color() == RED) {
            Node uncle = node.uncle();
            if (uncle != null && uncle.color() == RED) {
                node.parent().color(BLACK);
                uncle.color(BLACK);
                node.grandparent().color(RED);
                return fixAfterInsertion(node.grandparent());
            } else {
                if (node == node.parent().right && node.parent() == node.grandparent().left) {
                    rotateLeft(node.parent());
                    node = node.left;
                } else if (node == node.parent().left && node.parent() == node.grandparent().right) {
                    rotateRight(node.parent());
                    node = node.right;
                }
                node.parent().color(BLACK);
                node.grandparent().color(RED);
                if (node == node.parent().left) {
                    rotateRight(node.grandparent());
                } else {
                    rotateLeft(node.grandparent());
                }
            }
        }
        return node;
    }

    public synchronized boolean remove(T item) {
        if (item == null) throw new NullPointerException();
        Node node = root;
        while (node != null) {
            int cmp = order.compare(item, node.item);
            if (cmp < 0) {
                node = node.left;
            } else if (cmp > 0) {
                node = node.right;
            } else {
                deleteNode(node);
                return true;
            }
        }
        return false;
    }

    private void deleteNode(Node node) {
        Node replacement;
        if ((node.left != null) && (node.right != null)) {
            Node successor = node.findSuccessor();
            node.item = successor.item;
            node = successor;
        }

        replacement = (node.right == null) ? node.left : node.right;

        if (replacement != null) {
            replacement.parent = node.parent;
            if (node.parent == null)
                root = replacement;
            else if (node == node.parent.left)
                node.parent.left = replacement;
            else
                node.parent.right = replacement;

            node.item = null;
            node.left = node.right = node.parent = null;

            if ((replacement.color == BLACK) && (node != root))
                fixAfterDeletion(replacement);
        } else {
            if (node.parent == null) {
                root = null;
            } else {
                if ((node.color == BLACK) && (node != root))
                    fixAfterDeletion(node);

                if (node.parent.left == node)
                    node.parent.left = null;
                else
                    node.parent.right = null;

                node.item = null;
                node.left = node.right = node.parent = null;
            }
        }
    }

    private Node findSuccessor(Node node) {
        while (node.left != null)
            node = node.left;
        return node;
    }

    private void fixAfterDeletion(Node x) {
        while (x != null && x != root && x.color == BLACK) {
            if (x == x.parent.left) {
                Node sib = x.sibling();
                if (sib.color == RED) {
                    x.parent.color(RED);
                    sib.color(BLACK);
                    rotateLeft(x.parent);
                    sib = x.sibling();
                }
                if ((sib.left == null || sib.left.color == BLACK) &&
                    (sib.right == null || sib.right.color == BLACK)) {
                    sib.color(RED);
                    x = x.parent;
                } else {
                    if (sib.right == null || sib.right.color == BLACK) {
                        sib.left.color(BLACK);
                        sib.color(RED);
                        rotateRight(sib);
                        sib = x.sibling();
                    }
                    sib.color(x.parent.color());
                    x.parent.color(BLACK);
                    if (sib.right != null)
                        sib.right.color(BLACK);
                    rotateLeft(x.parent);
                    x = root;
                }
            } else {
                // Code for the case when x is right child
                Node sib = x.sibling();
                if (sib.color == RED) {
                    x.parent.color(RED);
                    sib.color(BLACK);
                    rotateRight(x.parent);
                    sib = x.sibling();
                }
                if ((sib.left == null || sib.left.color == BLACK) &&
                    (sib.right == null || sib.right.color == BLACK)) {
                    sib.color(RED);
                    x = x.parent;
                } else {
                    if (sib.left == null || sib.left.color == BLACK) {
                        sib.right.color(BLACK);
                        sib.color(RED);
                        rotateLeft(sib);
                        sib = x.sibling();
                    }
                    sib.color(x.parent.color());
                    x.parent.color(BLACK);
                    if (sib.left != null)
                        sib.left.color(BLACK);
                    rotateRight(x.parent);
                    x = root;
                }
            }
        }
        if (x != null)
            x.color(BLACK);
    }

    public synchronized boolean contains(T item) {
        if (item == null) throw new NullPointerException();
        Node node = root;
        while (node != null) {
            int cmp = order.compare(item, node.item);
            if (cmp < 0)
                node = node.left;
            else if (cmp > 0)
                node = node.right;
            else
                return true;
        }
        return false;
    }

    public synchronized T first() {
        if (root == null) throw new IllegalStateException();
        Node node = root;
        while (node.left != null)
            node = node.left;
        return node.item;
    }

    public synchronized T last() {
        if (root == null) throw new IllegalStateException();
        Node node = root;
        while (node.right != null)
            node = node.right;
        return node.item;
    }

    public synchronized int size() {
        return sizeRecursive(root);
    }

    private int sizeRecursive(Node node) {
        if (node == null)
            return 0;
        else
            return 1 + sizeRecursive(node.left) + sizeRecursive(node.right);
    }

    public synchronized Object[] snapshot() {
        Node[] nodes = new Node[size()];
        int i = 0;
        inOrderTraversal(root, nodes, i);
        Object[] result = new Object[nodes.length];
        for (int j = 0; j < nodes.length; j++)
            result[j] = nodes[j].item;
        return result;
    }

    private void inOrderTraversal(Node node, Node[] nodes, int index) {
        if (node == null)
            return;
        inOrderTraversal(node.left, nodes, index);
        nodes[index++] = node;
        inOrderTraversal(node.right, nodes, index);
    }

    private Node parentOf(Node node) {
        return (node == null ? null : node.parent);
    }

    private boolean colorOf(Node node) {
        return (node == null ? BLACK : node.color);
    }

    private Node grandparentOf(Node node) {
        return (node == null || node.parent == null ? null : parentOf(parentOf(node)));
    }

    private Node uncle(Node node) {
        Node g = grandparentOf(node);
        if (g == null)
            return null;
        if (node.parent == g.left)
            return g.right;
        else
            return g.left;
    }

    private Node rotateLeft(Node h) {
        if (h == null)
            return null;
        Node x = h.right;
        h.right = x.left;
        if (x.left != null)
            x.left.parent = h;
        x.parent = h.parent;
        if (h.parent == null)
            root = x;
        else if (h == h.parent.right)
            h.parent.right = x;
        else
            h.parent.left = x;
        x.left = h;
        h.parent = x;
        return x;
    }

    private Node rotateRight(Node h) {
        if (h == null)
            return null;
        Node x = h.left;
        h.left = x.right;
        if (x.right != null)
            x.right.parent = h;
        x.parent = h.parent;
        if (h.parent == null)
            root = x;
        else if (h == h.parent.right)
            h.parent.right = x;
        else
            h.parent.left = x;
        x.right = h;
        h.parent = x;
        return x;
    }
}

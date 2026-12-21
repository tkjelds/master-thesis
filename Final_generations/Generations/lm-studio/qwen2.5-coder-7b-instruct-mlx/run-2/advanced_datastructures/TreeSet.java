@TreeSet.ThreadSafe
public class TreeSet<T> {
    @interface ThreadSafe {}

    private static final int RED = 0;
    private static final int BLACK = 1;
    private volatile Node<T> root;
    private Order<T> order;

    public TreeSet(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("Order cannot be null");
        }
        this.order = order;
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("Item cannot be null");
        }
        synchronized (this) {
            Node<T> newNode = new Node<>(item, BLACK);
            if (root == null) {
                root = newNode;
                return true;
            }
            Node<T> current = root;
            Node<T> parent = null;
            while (current != null) {
                parent = current;
                int cmp = order.compare(current.item, item);
                if (cmp == 0) {
                    return false;
                } else if (cmp < 0) {
                    current = current.right;
                } else {
                    current = current.left;
                }
            }
            if (order.compare(parent.item, item) < 0) {
                parent.right = newNode;
            } else {
                parent.left = newNode;
            }
            newNode.parent = parent;
            fixAfterInsertion(newNode);
            return true;
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("Item cannot be null");
        }
        synchronized (this) {
            Node<T> node = root;
            while (node != null) {
                int cmp = order.compare(node.item, item);
                if (cmp == 0) {
                    deleteNode(node);
                    return true;
                } else if (cmp < 0) {
                    node = node.right;
                } else {
                    node = node.left;
                }
            }
            return false;
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("Item cannot be null");
        }
        synchronized (this) {
            Node<T> node = root;
            while (node != null) {
                int cmp = order.compare(node.item, item);
                if (cmp == 0) {
                    return true;
                } else if (cmp < 0) {
                    node = node.right;
                } else {
                    node = node.left;
                }
            }
            return false;
        }
    }

    public int size() {
        synchronized (this) {
            return size(root);
        }
    }

    public T get(int index) {
        if (index < 0 || index >= size()) {
            throw new IndexOutOfBoundsException("Invalid index: " + index);
        }
        synchronized (this) {
            return select(root, index + 1);
        }
    }

    public int rank(T item) {
        if (item == null) {
            throw new NullPointerException("Item cannot be null");
        }
        synchronized (this) {
            return rank(root, item);
        }
    }

    public Snapshot<T> snapshot() {
        synchronized (this) {
            return new Snapshot<>(root);
        }
    }

    private void fixAfterInsertion(Node<T> node) {
        Node<T> parent = null, gparent = null;
        while (node.parent != null && node.parent.color == RED) {
            parent = node.parent;
            gparent = parent.parent;
            if (parent == gparent.left) {
                Node<T> uncle = gparent.right;
                if (uncle != null && uncle.color == RED) {
                    parent.color = BLACK;
                    uncle.color = BLACK;
                    gparent.color = RED;
                    node = gparent;
                } else {
                    if (node == parent.right) {
                        rotateLeft(parent);
                        node = parent;
                        parent = node.parent;
                    }
                    parent.color = BLACK;
                    gparent.color = RED;
                    rotateRight(gparent);
                }
            } else {
                Node<T> uncle = gparent.left;
                if (uncle != null && uncle.color == RED) {
                    parent.color = BLACK;
                    uncle.color = BLACK;
                    gparent.color = RED;
                    node = gparent;
                } else {
                    if (node == parent.left) {
                        rotateRight(parent);
                        node = parent;
                        parent = node.parent;
                    }
                    parent.color = BLACK;
                    gparent.color = RED;
                    rotateLeft(gparent);
                }
            }
        }
        root.color = BLACK;
    }

    private void deleteNode(Node<T> node) {
        Node<T> replacement = null;
        if (node.left == null) {
            replacement = node.right;
        } else if (node.right == null) {
            replacement = node.left;
        } else {
            Node<T> successor = minimum(node.right);
            if (successor.parent != node) {
                fixAfterDeletion(successor);
                successor.right = node.right;
            }
            replacement = successor;
        }
        if (replacement != null) {
            replacement.parent = node.parent;
            if (node.parent == null) {
                root = replacement;
            } else if (node == node.parent.left) {
                node.parent.left = replacement;
            } else {
                node.parent.right = replacement;
            }
            if (node.color == BLACK) {
                fixAfterDeletion(replacement);
            }
            node.parent = null;
        }
    }

    private void fixAfterDeletion(Node<T> node) {
        while (node != null && node.color == BLACK) {
            if (node == root) {
                break;
            }
            Node<T> parent = node.parent, sibling = null;
            if (parent.left == node) {
                sibling = parent.right;
                if (sibling.color == RED) {
                    sibling.color = BLACK;
                    parent.color = RED;
                    rotateLeft(parent);
                    sibling = parent.right;
                }
                if (sibling.left == null || sibling.left.color == BLACK) {
                    if (sibling.right != null && sibling.right.color == RED) {
                        sibling.color = parent.color;
                        sibling.right.color = BLACK;
                        parent.color = BLACK;
                        rotateLeft(parent);
                    }
                } else {
                    sibling.right.color = BLACK;
                    sibling.color = parent.color;
                    rotateLeft(parent);
                }
            } else {
                sibling = parent.left;
                if (sibling.color == RED) {
                    sibling.color = BLACK;
                    parent.color = RED;
                    rotateRight(parent);
                    sibling = parent.left;
                }
                if (sibling.right == null || sibling.right.color == BLACK) {
                    if (sibling.left != null && sibling.left.color == RED) {
                        sibling.color = parent.color;
                        sibling.left.color = BLACK;
                        parent.color = BLACK;
                        rotateRight(parent);
                    }
                } else {
                    sibling.left.color = BLACK;
                    sibling.color = parent.color;
                    rotateRight(parent);
                }
            }
            node = parent;
        }
        if (node != null) {
            node.color = BLACK;
        }
    }

    private Node<T> minimum(Node<T> node) {
        while (node.left != null) {
            node = node.left;
        }
        return node;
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

    private int size(Node<T> node) {
        return (node == null) ? 0 : node.size;
    }

    private T select(Node<T> node, int k) {
        while (node != null) {
            int leftSize = (node.left == null) ? 0 : node.left.size;
            if (k <= leftSize) {
                node = node.left;
            } else if (k > leftSize + 1) {
                k -= leftSize + 1;
                node = node.right;
            } else {
                return node.item;
            }
        }
        throw new IndexOutOfBoundsException("Invalid index: " + k);
    }

    private int rank(Node<T> node, T item) {
        if (node == null) {
            return 0;
        } else {
            int cmp = order.compare(node.item, item);
            if (cmp < 0) {
                return ((node.left == null) ? 0 : node.left.size) + 1 + rank(node.right, item);
            } else if (cmp > 0) {
                return rank(node.left, item);
            } else {
                return ((node.left == null) ? 0 : node.left.size) + 1;
            }
        }
    }

    public interface Order<T> {
        int compare(T left, T right);
    }

    private static class Node<T> {
        T item;
        int color;
        int size;
        Node<T> left, right, parent;

        Node(T item, int color) {
            this.item = item;
            this.color = color;
            this.size = 1;
        }
    }

    public static class Snapshot<T> {
        private final Node<T> root;

        Snapshot(Node<T> root) {
            this.root = root;
        }

        public int size() {
            return TreeSet.this.size(root);
        }

        public T get(int index) throws IndexOutOfBoundsException {
            if (index < 0 || index >= size()) {
                throw new IndexOutOfBoundsException("Invalid index: " + index);
            }
            return TreeSet.this.select(root, index + 1);
        }

        public boolean contains(T item) {
            return TreeSet.this.contains(item);
        }
    }
}

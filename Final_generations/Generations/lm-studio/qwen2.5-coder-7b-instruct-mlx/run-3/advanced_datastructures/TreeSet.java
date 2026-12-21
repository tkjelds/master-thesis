import java.util.concurrent.atomic.AtomicInteger;

interface Order<T> {
    int compare(T left, T right);
}

@TreeSet.ThreadSafe
class TreeSet<T> {
    @interface ThreadSafe {}

    private final Order<T> order;
    private Node<T> root = null;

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
            if (root == null) {
                root = new Node<>(item);
                return true;
            }
            Node<T> current = root;
            int cmp = 0;
            while (true) {
                cmp = order.compare(item, current.item);
                if (cmp == 0) {
                    return false; // Element already exists
                }
                Node<T> next = cmp < 0 ? current.left : current.right;
                if (next == null) {
                    Node<T> newNode = new Node<>(item);
                    if (cmp < 0) {
                        current.left = newNode;
                    } else {
                        current.right = newNode;
                    }
                    updateBlackHeight(current);
                    return true;
                } else {
                    current = next;
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("Item cannot be null");
        }
        boolean removed = false;
        synchronized (this) {
            root = removeRecursive(root, item, order, removed);
        }
        return removed;
    }

    private Node<T> removeRecursive(Node<T> node, T item, Order<T> order, boolean[] removed) {
        if (node == null) {
            return null;
        }
        int cmp = order.compare(item, node.item);
        if (cmp < 0) {
            node.left = removeRecursive(node.left, item, order, removed);
        } else if (cmp > 0) {
            node.right = removeRecursive(node.right, item, order, removed);
        } else {
            removed[0] = true;
            if (node.left == null) {
                return node.right;
            } else if (node.right == null) {
                return node.left;
            } else {
                Node<T> successor = findMin(node.right);
                node.item = successor.item;
                node.right = removeRecursive(node.right, successor.item, order, removed);
            }
        }
        updateBlackHeight(node);
        return node;
    }

    private Node<T> findMin(Node<T> node) {
        while (node.left != null) {
            node = node.left;
        }
        return node;
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("Item cannot be null");
        }
        synchronized (this) {
            return containsRecursive(root, item, order);
        }
    }

    private boolean containsRecursive(Node<T> node, T item, Order<T> order) {
        if (node == null) {
            return false;
        }
        int cmp = order.compare(item, node.item);
        if (cmp == 0) {
            return true;
        }
        return cmp < 0 ? containsRecursive(node.left, item, order) : containsRecursive(node.right, item, order);
    }

    public int size() {
        synchronized (this) {
            return root != null ? root.size : 0;
        }
    }

    public T get(int index) {
        if (index < 0 || index >= size()) {
            throw new IndexOutOfBoundsException("Index out of bounds");
        }
        synchronized (this) {
            Node<T> current = root;
            while (true) {
                int leftSize = current.left != null ? current.left.size : 0;
                if (leftSize > index) {
                    current = current.left;
                } else if (leftSize == index) {
                    return current.item;
                } else {
                    index -= leftSize + 1;
                    current = current.right;
                }
            }
        }
    }

    public int rank(T item) {
        if (item == null) {
            throw new NullPointerException("Item cannot be null");
        }
        synchronized (this) {
            int rank = 0;
            Node<T> current = root;
            while (current != null) {
                int cmp = order.compare(item, current.item);
                if (cmp < 0) {
                    current = current.left;
                } else {
                    rank += current.left != null ? current.left.size : 0 + 1;
                    if (cmp == 0) {
                        return rank;
                    }
                    current = current.right;
                }
            }
            return rank;
        }
    }

    public Snapshot<T> snapshot() {
        synchronized (this) {
            return new Snapshot<>(root);
        }
    }

    private static class Node<T> {
        final T item;
        Node<T> left = null, right = null;
        int size = 1, blackHeight = 1;

        Node(T item) {
            this.item = item;
        }

        void updateBlackHeight() {
            int leftBlackHeight = left != null ? left.blackHeight : 0;
            int rightBlackHeight = right != null ? right.blackHeight : 0;
            blackHeight = leftBlackHeight + (isRed(left) ? 1 : 0);
        }

        int compare(T item, Order<T> order) {
            return order.compare(this.item, item);
        }
    }

    private static class Snapshot<T> {
        private final Node<T>[] oldNodes;

        @SuppressWarnings("unchecked")
        Snapshot(Node<T> root) {
            int size = root != null ? root.size : 0;
            oldNodes = (Node<T>[]) new Node<?>[size];
            copyNodes(root, 0);
        }

        private int copyNodes(Node<T> node, int index) {
            if (node == null) {
                return index;
            }
            oldNodes[index++] = node;
            index = copyNodes(node.left, index);
            index = copyNodes(node.right, index);
            return index;
        }

        public int size() {
            return oldNodes.length;
        }

        public T get(int index) {
            if (index < 0 || index >= size()) {
                throw new IndexOutOfBoundsException("Index out of bounds");
            }
            return oldNodes[index].item;
        }

        public boolean contains(T item) {
            for (Node<T> node : oldNodes) {
                if (node != null && item.equals(node.item)) {
                    return true;
                }
            }
            return false;
        }
    }

    private void updateBlackHeight(Node<T> node) {
        while (node != null) {
            node.updateBlackHeight();
            Node<T> parent = findParent(node item);
            if (isRed(parent) && !isBlack(parent.left) && !isBlack(parent.right)) {
                fixRedParent(parent);
            }
            node = parent;
        }
    }

    private void fixRedParent(Node<T> node) {
        Node<T> parent = findParent(node.item);
        Node<T> grandparent = findParent(parent.item);
        boolean isLeftChild = parent == grandparent.left;

        Node<T> uncle = isLeftChild ? grandparent.right : grandparent.left;
        if (isRed(uncle)) {
            parent.blackHeight = 1;
            uncle.blackHeight = 1;
            grandparent.blackHeight = 0;
            node = parent;
        } else {
            if ((isLeftChild && node == parent.right) || (!isLeftChild && node == parent.left)) {
                parent = rotate(node, !isLeftChild);
            }
            grandparent.blackHeight = 0;
            parent.blackHeight = 1;
            rotate(grandparent, isLeftChild);
        }
    }

    private Node<T> findParent(T item) {
        Node<T> current = root;
        while (current != null) {
            int cmp = order.compare(item, current.item);
            if (cmp < 0 && current.left != null && current.left.compare(item, null) == 0) {
                return current;
            } else if (cmp > 0 && current.right != null && current.right.compare(item, null) == 0) {
                return current;
            }
            current = cmp < 0 ? current.left : current.right;
        }
        return null;
    }

    private Node<T> rotate(Node<T> node, boolean isLeft) {
        Node<T> newRoot = isLeft ? node.right : node.left;
        if (isLeft) {
            node.right = newRoot.left;
            newRoot.left = node;
        } else {
            node.left = newRoot.right;
            newRoot.right = node;
        }
        updateBlackHeight(node);
        updateBlackHeight(newRoot);
        return newRoot;
    }

    private boolean isRed(Node<T> node) {
        return node != null && node.blackHeight == 0;
    }

    private boolean isBlack(Node<T> node) {
        return node == null || node.blackHeight == 1;
    }
}

import java.io.Serializable;

interface Order<T> {
    int compare(T left, T right);
}

@TreeBag.ThreadSafe
class TreeBag<T> implements Serializable {
    @interface ThreadSafe {}

    private static final long serialVersionUID = 1L;

    private Node root;
    private int totalSize;
    private Class<T> clazz;

    TreeBag(Order<T> order) {
        this.clazz = (Class<T>) clazz.cast(order);
    }

    public synchronized void add(T item) {
        if (item == null) throw new NullPointerException();
        root = add(root, item);
        totalSize++;
    }

    private Node add(Node node, T item) {
        if (node == null) return new Node(item);
        int cmp = clazz.cast(order).compare(item, node.item);
        if (cmp < 0) {
            node.left = add(node.left, item);
        } else if (cmp > 0) {
            node.right = add(node.right, item);
        } else {
            node.count++;
        }
        return balance(node);
    }

    public synchronized boolean remove(T item) {
        if (item == null) throw new NullPointerException();
        if (!contains(item)) return false;
        root = remove(root, item);
        totalSize--;
        return true;
    }

    private Node remove(Node node, T item) {
        if (node == null) return null;
        int cmp = clazz.cast(order).compare(item, node.item);
        if (cmp < 0) {
            node.left = remove(node.left, item);
        } else if (cmp > 0) {
            node.right = remove(node.right, item);
        } else {
            if (node.count > 1) {
                node.count--;
            } else {
                if (node.left == null) return node.right;
                if (node.right == null) return node.left;
                Node successor = minValueNode(node.right);
                node.item = successor.item;
                node.count = successor.count;
                node.right = remove(node.right, successor.item);
            }
        }
        return balance(node);
    }

    public synchronized int count(T item) {
        if (item == null) throw new NullPointerException();
        return count(root, item);
    }

    private int count(Node node, T item) {
        if (node == null) return 0;
        int cmp = clazz.cast(order).compare(item, node.item);
        if (cmp < 0) return count(node.left, item);
        else if (cmp > 0) return count(node.right, item);
        else return node.count;
    }

    public synchronized int size() {
        return totalSize;
    }

    public synchronized int distinctSize() {
        return size(root);
    }

    private int size(Node node) {
        if (node == null) return 0;
        return 1 + size(node.left) + size(node.right);
    }

    public synchronized T get(int index) {
        if (index < 0 || index >= totalSize) throw new IndexOutOfBoundsException();
        return get(root, index);
    }

    private T get(Node node, int index) {
        if (node.left == null) {
            if (index < node.count) return node.item;
            else index -= node.count;
        }
        if (index < size(node.left)) return get(node.left, index);
        else return get(node.right, index - size(node.left) - node.count);
    }

    public synchronized int rank(T item) {
        if (item == null) throw new NullPointerException();
        return rank(root, item);
    }

    private int rank(Node node, T item) {
        if (node == null) return 0;
        int cmp = clazz.cast(order).compare(item, node.item);
        if (cmp < 0) return rank(node.left, item);
        else if (cmp > 0) {
            int leftSize = node.left != null ? size(node.left) + node.count : 0;
            return leftSize + rank(node.right, item);
        } else {
            return size(node.left) + node.count;
        }
    }

    public synchronized Snapshot<T> snapshot() {
        return new Snapshot<>(root, totalSize);
    }

    private Node balance(Node node) {
        int bf = height(node.left) - height(node.right);
        if (bf > 1) {
            int bfLeft = height(node.left.left) - height(node.left.right);
            if (bfLeft < 0) node.left = rotateLeft(node.left);
            return rotateRight(node);
        } else if (bf < -1) {
            int bfRight = height(node.right.left) - height(node.right.right);
            if (bfRight > 0) node.right = rotateRight(node.right);
            return rotateLeft(node);
        }
        return node;
    }

    private Node minValueNode(Node node) {
        Node current = node;
        while (current.left != null) current = current.left;
        return current;
    }

    private Node rotateLeft(Node node) {
        Node newRoot = node.right;
        node.right = newRoot.left;
        newRoot.left = node;
        return newRoot;
    }

    private Node rotateRight(Node node) {
        Node newRoot = node.left;
        node.left = newRoot.right;
        newRoot.right = node;
        return newRoot;
    }

    private int height(Node node) {
        if (node == null) return 0;
        return 1 + Math.max(height(node.left), height(node.right));
    }

    private boolean contains(T item) {
        return count(item) > 0;
    }

    static class Node implements Serializable {
        T item;
        int count;
        Node left, right;

        Node(T item) {
            this.item = item;
            count = 1;
        }
    }

    class Snapshot<T> implements Serializable {
        private static final long serialVersionUID = 1L;

        private Node root;
        private int totalSize;

        Snapshot(Node root, int totalSize) {
            this.root = copy(root);
            this.totalSize = totalSize;
        }

        private Node copy(Node node) {
            if (node == null) return null;
            Node newNode = new Node(node.item);
            newNode.count = node.count;
            newNode.left = copy(node.left);
            newNode.right = copy(node.right);
            return newNode;
        }

        public int size() {
            return totalSize;
        }

        public int distinctSize() {
            return size(root);
        }

        private int size(Node node) {
            if (node == null) return 0;
            return 1 + size(node.left) + size(node.right);
        }

        public int count(T item) {
            return count(root, item);
        }

        private int count(Node node, T item) {
            if (node == null) return 0;
            int cmp = clazz.cast(order).compare(item, node.item);
            if (cmp < 0) return count(node.left, item);
            else if (cmp > 0) return count(node.right, item);
            else return node.count;
        }

        public T get(int index) {
            if (index < 0 || index >= totalSize) throw new IndexOutOfBoundsException();
            return get(root, index);
        }

        private T get(Node node, int index) {
            if (node.left == null) {
                if (index < node.count) return node.item;
                else index -= node.count;
            }
            if (index < size(node.left)) return get(node.left, index);
            else return get(node.right, index - size(node.left) - node.count);
        }
    }
}

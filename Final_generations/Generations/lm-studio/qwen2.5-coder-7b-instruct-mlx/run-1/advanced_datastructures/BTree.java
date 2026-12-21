import java.util.function.IntBinaryOperator;

@BTree.ThreadSafe
public class BTree<T> {
    @interface ThreadSafe {}

    private static final int DEFAULT_MINIMUM_DEGREE = 2;

    public interface Order<T> {
        int compare(T left, T right);
    }

    private final Order<T> order;
    private Node<T> root;
    private final int minimumDegree;

    public BTree(int minimumDegree, Order<T> order) {
        if (minimumDegree < 2 || maximumKeyCount(minimumDegree) > Integer.MAX_VALUE / (2 * minimumDegree)) {
            throw new IllegalArgumentException("Invalid minimum degree");
        }
        this.minimumDegree = minimumDegree;
        this.order = order;
        this.root = null;
    }

    private int maximumKeyCount(int degree) {
        return 2 * degree - 1;
    }

    private int minimumKeyCount(int degree) {
        return degree - 1;
    }

    public synchronized boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("Null items are not allowed");
        }
        if (root == null) {
            root = new Node<>(true);
            root.keys[0] = item;
            return true;
        }
        if (root.isFull()) {
            Node<T> newRoot = new Node<>(false);
            newRoot.children[0] = root;
            splitChild(newRoot, 0, root);
            int i = 0;
            if (order.compare(item, newRoot.children[0].keys[0]) >= 0) {
                i++;
            }
            root = newRoot;
            return addNonFull(newRoot.children[i], item);
        } else {
            return addNonFull(root, item);
        }
    }

    private boolean addNonFull(Node<T> node, T item) {
        int i = node.keys.length - 1;
        if (node.isLeaf()) {
            for (; i >= 0 && order.compare(item, node.keys[i]) < 0; i--) {
                node.keys[i + 1] = node.keys[i];
            }
            node.keys[i + 1] = item;
            return true;
        } else {
            for (; i >= 0 && order.compare(item, node.keys[i]) < 0; i--) {
                // No-op
            }
            i++;
            if (node.children[i].isFull()) {
                splitChild(node, i, node.children[i]);
                if (order.compare(item, node.keys[i]) > 0) {
                    i++;
                }
            }
            return addNonFull(node.children[i], item);
        }
    }

    public synchronized boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("Null items are not allowed");
        }
        if (root == null) {
            return false;
        }
        boolean result = remove(root, item);
        if (root != null && root.isLeaf() && root.keys.length == 0) {
            root = null;
        }
        return result;
    }

    private boolean remove(Node<T> node, T item) {
        int i = search(node, item);
        if (i < 0 && !node.isLeaf()) {
            return remove(node.children[i + 1], item);
        }
        if (i >= 0 && node.isLeaf()) {
            System.arraycopy(node.keys, i + 1, node.keys, i, node.keys.length - i - 1);
            node.keys[node.keys.length - 1] = null;
            return true;
        }
        if (i < 0) {
            return false;
        }

        Node<T> successor = getSuccessor(node, i);
        node.keys[i] = successor.keys[0];
        return remove(successor, successor.keys[0]);
    }

    private Node<T> getSuccessor(Node<T> node, int index) {
        Node<T> current = node.children[index + 1];
        while (!current.isLeaf()) {
            current = current.children[0];
        }
        return current;
    }

    private int search(Node<T> node, T item) {
        for (int i = 0; i < node.keys.length; i++) {
            int result = order.compare(item, node.keys[i]);
            if (result == 0 || !node.isLeaf() && result < 0) {
                return i;
            } else if (!node.isLeaf()) {
                i++;
            }
        }
        return -1;
    }

    private void splitChild(Node<T> parentNode, int index, Node<T> childNode) {
        Node<T> newNode = new Node<>(childNode.isLeaf());
        for (int i = 0; i < minimumKeyCount(minimumDegree); i++) {
            newNode.keys[i] = childNode.keys[i + minimumDegree];
        }
        if (!childNode.isLeaf()) {
            for (int i = 0; i < minimumDegree; i++) {
                newNode.children[i] = childNode.children[i + minimumDegree];
            }
        }
        childNode.count = minimumKeyCount(minimumDegree);
        parentNode.keys[index] = newNode.keys[0];
        System.arraycopy(parentNode.children, index + 1, parentNode.children, index + 2, parentNode.children.length - index - 2);
        parentNode.children[index + 1] = newNode;
        parentNode.count++;
    }

    public synchronized boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("Null items are not allowed");
        }
        return contains(root, item);
    }

    private boolean contains(Node<T> node, T item) {
        int i = search(node, item);
        if (i >= 0 && node.isLeaf()) {
            return true;
        }
        if (i < 0) {
            return false;
        }
        return contains(node.children[i + 1], item);
    }

    public synchronized T first() {
        if (root == null) {
            throw new IllegalStateException("Empty BTree");
        }
        Node<T> node = root;
        while (!node.isLeaf()) {
            node = node.children[0];
        }
        return node.keys[0];
    }

    public synchronized T last() {
        if (root == null) {
            throw new IllegalStateException("Empty BTree");
        }
        Node<T> node = root;
        while (!node.isLeaf()) {
            node = node.children[node.count];
        }
        return node.keys[node.count - 1];
    }

    public synchronized int size() {
        if (root == null) {
            return 0;
        }
        return size(root);
    }

    private int size(Node<T> node) {
        if (node.isLeaf()) {
            return node.count;
        }
        int size = 0;
        for (Node<T> child : node.children) {
            size += size(child);
        }
        return size;
    }

    public synchronized Object[] snapshot() {
        if (root == null) {
            return new Object[0];
        }
        Object[] result = new Object[size()];
        snapshot(root, 0, result);
        return result;
    }

    private int snapshot(Node<T> node, int index, Object[] result) {
        if (node.isLeaf()) {
            for (int i = 0; i < node.count; i++) {
                result[index + i] = node.keys[i];
            }
            return index + node.count;
        } else {
            for (int i = 0; i < node.count; i++) {
                index = snapshot(node.children[i], index, result);
                result[index++] = node.keys[i];
            }
            return snapshot(node.children[node.count], index, result);
        }
    }

    private static class Node<T> {
        final T[] keys;
        final Node<T>[] children;
        int count;
        boolean isLeaf;

        @SuppressWarnings("unchecked")
        Node(boolean leaf) {
            keys = (T[]) new Object[maximumKeyCount(minimumDegree)];
            children = (Node<T>[]) new Node[maximumKeyCount(minimumDegree) + 1];
            isLeaf = leaf;
        }

        boolean isFull() {
            return count == maximumKeyCount(minimumDegree);
        }
    }

    public static void main(String[] args) {
        BTree<Integer> btree = new BTree<>(2, (a, b) -> a - b);
        btree.add(50);
        btree.add(30);
        btree.add(20);
        btree.add(40);
        btree.add(70);
        btree.add(60);
        btree.add(80);

        System.out.println("First: " + btree.first()); // 20
        System.out.println("Last: " + btree.last());   // 80
        System.out.println("Size: " + btree.size());     // 7

        Object[] snapshot = btree.snapshot();
        for (Object obj : snapshot) {
            System.out.println(obj);
        }

        btree.remove(30);
        System.out.println("After remove 30:");
        snapshot = btree.snapshot();
        for (Object obj : snapshot) {
            System.out.println(obj);
        }
    }
}

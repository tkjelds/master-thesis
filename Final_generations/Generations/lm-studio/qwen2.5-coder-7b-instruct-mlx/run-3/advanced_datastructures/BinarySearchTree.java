@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}

    interface Order<T> {
        int compare(T left, T right);
    }

    private Node root;
    private Order<T> order;

    public BinarySearchTree(Order<T> order) {
        if (order == null) throw new NullPointerException();
        this.order = order;
        root = null;
    }

    private static class Node {
        T item;
        Node left, right;

        Node(T item) {
            this.item = item;
            this.left = null;
            this.right = null;
        }
    }

    private synchronized boolean add(Node node, T item) {
        if (item == null) throw new NullPointerException();
        int cmp = order.compare(item, node.item);
        if (cmp == 0) return false; // Duplicate item
        else if (cmp < 0) {
            if (node.left == null) {
                node.left = new Node(item);
                return true;
            } else {
                return add(node.left, item);
            }
        } else {
            if (node.right == null) {
                node.right = new Node(item);
                return true;
            } else {
                return add(node.right, item);
            }
        }
    }

    public boolean add(T item) {
        if (root == null) {
            root = new Node(item);
            return true;
        } else {
            return add(root, item);
        }
    }

    private synchronized boolean remove(Node node, T item) {
        if (item == null) throw new NullPointerException();
        int cmp = order.compare(item, node.item);
        if (cmp == 0) {
            if (node.left != null && node.right != null) {
                Node successor = findMin(node.right);
                node.item = successor.item;
                return remove(successor, successor.item);
            } else {
                Node child = (node.left != null) ? node.left : node.right;
                if (child != null) {
                    child.item = null; // GC will handle the memory
                }
                return true;
            }
        } else if (cmp < 0) {
            if (node.left != null) return remove(node.left, item);
            else return false;
        } else {
            if (node.right != null) return remove(node.right, item);
            else return false;
        }
    }

    public boolean remove(T item) {
        if (item == null) throw new NullPointerException();
        return root != null && remove(root, item);
    }

    private synchronized boolean contains(Node node, T item) {
        if (item == null) throw new NullPointerException();
        int cmp = order.compare(item, node.item);
        if (cmp == 0) return true;
        else if (cmp < 0) {
            if (node.left != null) return contains(node.left, item);
            else return false;
        } else {
            if (node.right != null) return contains(node.right, item);
            else return false;
        }
    }

    public boolean contains(T item) {
        if (item == null) throw new NullPointerException();
        return root != null && contains(root, item);
    }

    private synchronized T findMin(Node node) {
        while (node.left != null) {
            node = node.left;
        }
        return node.item;
    }

    public T first() {
        if (root == null) throw new IllegalStateException();
        return findMin(root);
    }

    private synchronized T findMax(Node node) {
        while (node.right != null) {
            node = node.right;
        }
        return node.item;
    }

    public T last() {
        if (root == null) throw new IllegalStateException();
        return findMax(root);
    }

    public synchronized int size() {
        if (root == null) return 0;
        return countNodes(root);
    }

    private int countNodes(Node node) {
        if (node == null) return 0;
        return 1 + countNodes(node.left) + countNodes(node.right);
    }

    public synchronized Object[] snapshot() {
        if (root == null) return new Object[0];
        T[] array = (T[]) new Object[size()];
        fillArray(root, array);
        return array;
    }

    private void fillArray(Node node, T[] array) {
        if (node != null) {
            fillArray(node.left, array);
            for (int i = 0; ; i++) {
                if (array[i] == null) {
                    array[i] = node.item;
                    break;
                }
            }
            fillArray(node.right, array);
        }
    }
}

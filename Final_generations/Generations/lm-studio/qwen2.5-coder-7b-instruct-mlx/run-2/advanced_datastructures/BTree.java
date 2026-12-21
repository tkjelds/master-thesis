import java.util.NoSuchElementException;

@BTree.ThreadSafe
public class BTree<T> {
    @interface ThreadSafe {}

    private static final int DEFAULT_MINIMUM_DEGREE = 2;
    public interface Order<T> {
        int compare(T left, T right);
    }

    private static class Node<T> {
        T[] keys;
        Node<T>[] children;
        boolean isLeaf;

        Node(int t, Class<T> clazz) {
            keys = (T[]) java.lang.reflect.Array.newInstance(clazz, 2 * t - 1);
            children = (Node<T>[]) java.lang.reflect.Array.newInstance(Node.class, 2 * t);
            isLeaf = true;
        }

        public boolean isFull() {
            return keys.length == 2 * minimumDegree - 1;
        }

        public boolean isUnderflow(int i) {
            return children[i].keys.length < minimumDegree - 1;
        }

        public int keyCount() {
            return keys.length;
        }

        public T getKey(int i) {
            if (i < 0 || i >= keys.length) {
                throw new IndexOutOfBoundsException("Index out of bounds: " + i);
            }
            return keys[i];
        }

        public Node<T> getChild(int i) {
            if (i < 0 || i >= children.length) {
                throw new IndexOutOfBoundsException("Index out of bounds: " + i);
            }
            return children[i];
        }

        public void insertNonFull(T k, Node<T> child) {
            int i = keyCount();
            while (i >= 1 && keys[i - 1].compareTo(k) > 0) {
                keys[i] = keys[i - 1];
                i--;
            }
            keys[i] = k;
            children[i + 1] = child;
        }

        public void fill(int i) {
            if (i != 0 && children[i - 1].keyCount() > minimumDegree - 1) {
                borrowFromPrev(i);
            } else if (i != keyCount() && children[i + 1].keyCount() > minimumDegree - 1) {
                borrowFromNext(i);
            } else {
                if (i != keyCount()) {
                    merge(i);
                } else {
                    merge(i - 1);
                }
            }
        }

        public void borrowFromPrev(int i) {
            Node<T> sibling = children[i - 1];
            for (int j = keyCount(); j > 0; j--) {
                keys[j] = keys[j - 1];
            }
            if (!isLeaf) {
                children[keyCount() + 1] = children[keyCount()];
            }
            keys[0] = sibling.keys[sibling.keyCount() - 1];
            sibling.keys[--sibling.keyCount()] = null;
        }

        public void borrowFromNext(int i) {
            Node<T> sibling = children[i + 1];
            keys[keyCount()] = sibling.keys[0];
            if (!isLeaf) {
                children[keyCount() + 1] = sibling.children[0];
            }
            for (int j = 1; j < sibling.keyCount(); j++) {
                sibling.keys[j - 1] = sibling.keys[j];
            }
            if (!sibling.isLeaf) {
                sibling.children[0] = sibling.children[1];
            }
            sibling.keyCount--;
        }

        public void merge(int i) {
            Node<T> sibling = children[i + 1];
            keys[i] = sibling.keys[0];
            for (int j = 0; j < sibling.keyCount(); j++) {
                children[i].keys[j + minimumDegree - 1] = sibling.keys[j];
            }
            if (!children[i].isLeaf) {
                for (int j = 0; j <= sibling.keyCount(); j++) {
                    children[i].children[j + minimumDegree - 1] = sibling.children[j];
                }
            }
            for (int j = i + 1; j < keyCount(); j++) {
                keys[j] = keys[j + 1];
            }
            for (int j = i + 2; j <= keyCount(); j++) {
                children[j] = children[j + 1];
            }
            children[i].keyCount += sibling.keyCount() + 1;
            keyCount--;
        }

        public boolean search(T k) {
            int i = 0;
            while (i < keyCount() && keys[i].compareTo(k) < 0) {
                i++;
            }
            if (i < keyCount() && keys[i].compareTo(k) == 0) {
                return true;
            }
            if (isLeaf) {
                return false;
            } else {
                return children[i].search(k);
            }
        }

        public T getKey(int i) {
            if (i < 0 || i >= keyCount()) {
                throw new IndexOutOfBoundsException("Index out of bounds: " + i);
            }
            return keys[i];
        }

        public Node<T> getChild(int i) {
            if (i < 0 || i >= children.length) {
                throw new IndexOutOfBoundsException("Index out of bounds: " + i);
            }
            return children[i];
        }

        public boolean isFull() {
            return keys.length == 2 * minimumDegree - 1;
        }

        public boolean isUnderflow(int i) {
            return children[i].keyCount() < minimumDegree - 1;
        }

        public int keyCount() {
            return keys.length;
        }
    }

    private Node<T> root;
    private int minimumDegree;
    private Order<T> order;

    public BTree(int minimumDegree, Order<T> order) {
        if (minimumDegree < 2) {
            throw new IllegalArgumentException("Minimum degree must be at least 2");
        }
        this.minimumDegree = minimumDegree;
        this.order = order;
        root = new Node<>(minimumDegree, (Class<T>) ((T[]) new Object[0]).getClass().getComponentType());
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("Null values are not allowed");
        }
        synchronized (root) {
            if (root.isFull()) {
                Node<T> s = new Node<>(minimumDegree, (Class<T>) ((T[]) new Object[0]).getClass().getComponentType());
                s.children[0] = root;
                s.splitChild(0);
                int i = 0;
                if (order.compare(item, s.keys[0]) > 0) {
                    i++;
                }
                s.children[i].insertNonFull(item, null);
            } else {
                root.insertNonFull(item, null);
            }
        }
        return true;
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("Null values are not allowed");
        }
        synchronized (root) {
            boolean result = root.remove(item);
            if (root.keyCount() == 0 && !root.isLeaf) {
                root = root.children[0];
            }
        }
        return result;
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("Null values are not allowed");
        }
        synchronized (root) {
            return root.search(item);
        }
    }

    public T first() {
        if (root == null || root.keyCount() == 0) {
            throw new NoSuchElementException("Empty B-tree");
        }
        Node<T> current = root;
        while (!current.isLeaf) {
            current = current.getChild(0);
        }
        return current.getKey(0);
    }

    public T last() {
        if (root == null || root.keyCount() == 0) {
            throw new NoSuchElementException("Empty B-tree");
        }
        Node<T> current = root;
        while (!current.isLeaf) {
            current = current.getChild(current.keyCount());
        }
        return current.getKey(current.keyCount() - 1);
    }

    public int size() {
        synchronized (root) {
            int count = 0;
            Node<T> current = root;
            while (!current.isLeaf) {
                count += current.keyCount();
                current = current.getChild(0);
            }
            return count + current.keyCount();
        }
    }

    public Object[] snapshot() {
        synchronized (root) {
            return inOrderTraversal(root);
        }
    }

    private Object[] inOrderTraversal(Node<T> node) {
        Object[] result = new Object[size()];
        int index = 0;
        if (!node.isLeaf) {
            for (int i = 0; i <= node.keyCount(); i++) {
                result[index++] = inOrderTraversal(node.getChild(i));
            }
        } else {
            for (int i = 0; i < node.keyCount(); i++) {
                result[index++] = node.getKey(i);
            }
        }
        return result;
    }
}

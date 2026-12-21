interface Order<T> {
    int compare(T left, T right);
}

@BTree.ThreadSafe
class BTree<T> {
    @interface ThreadSafe {}

    private static class Node {
        T[] keys;
        Node[] children;
        int size;

        Node(int degree, boolean isLeaf) {
            keys = (T[]) new Comparable[2 * degree - 1];
            children = (Node[]) new Node[2 * degree];
            size = 0;
        }

        boolean isLeaf() {
            return children[0] == null;
        }
    }

    private Node root;
    private int degree;
    private Order<T> order;

    public BTree(int minimumDegree, Order<T> order) {
        if (minimumDegree < 2 || 2 * minimumDegree > Integer.MAX_VALUE / 4) {
            throw new IllegalArgumentException("Invalid minimum degree");
        }
        this.degree = minimumDegree;
        this.order = order;
        root = new Node(minimumDegree, true);
    }

    public synchronized boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        Node r = root;
        if (r.size == 2 * degree - 1) {
            Node s = new Node(degree, false);
            s.children[0] = r;
            splitChild(s, 0);
            int i = 0;
            if (order.compare(item, s.keys[0]) > 0) {
                i++;
            }
            s.children[i].add(item);
            root = s;
        } else {
            r.add(item);
        }
        return true;
    }

    private void splitChild(Node x, int i) {
        Node y = x.children[i];
        Node z = new Node(degree, y.isLeaf());
        z.size = degree - 1;
        for (int j = 0; j < degree - 1; j++) {
            z.keys[j] = y.keys[j + degree];
        }
        if (!y.isLeaf()) {
            for (int j = 0; j < degree; j++) {
                z.children[j] = y.children[j + degree];
            }
        }
        y.size = degree - 1;
        for (int j = x.size; j >= i + 1; j--) {
            x.children[j + 1] = x.children[j];
        }
        x.children[i + 1] = z;
        for (int j = x.size - 1; j >= i; j--) {
            x.keys[j + 1] = x.keys[j];
        }
        x.keys[i] = y.keys[degree - 1];
        x.size++;
    }

    private void add(T item, Node x) {
        int i = x.size - 1;
        if (x.isLeaf()) {
            while (i >= 0 && order.compare(item, x.keys[i]) < 0) {
                i--;
            }
            for (int j = x.size; j > i + 1; j--) {
                x.keys[j] = x.keys[j - 1];
            }
            x.keys[i + 1] = item;
            x.size++;
        } else {
            while (i >= 0 && order.compare(item, x.keys[i]) <= 0) {
                i--;
            }
            i++;
            if (x.children[i].size == 2 * degree - 1) {
                splitChild(x, i);
                if (order.compare(item, x.keys[i]) > 0) {
                    i++;
                }
            }
            add(item, x.children[i]);
        }
    }

    public synchronized boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        boolean containsItem = remove(item, root);
        if (containsItem && root.size == 0) {
            root = root.children[0];
        }
        return containsItem;
    }

    private boolean remove(T item, Node x) {
        int i = 0;
        while (i < x.size && order.compare(item, x.keys[i]) > 0) {
            i++;
        }
        boolean containsItem = false;
        if (i < x.size && order.compare(item, x.keys[i]) == 0) {
            containsItem = true;
            if (x.isLeaf()) {
                for (int j = i; j < x.size - 1; j++) {
                    x.keys[j] = x.keys[j + 1];
                }
                x.size--;
            } else {
                Node successor = getSuccessor(x, i + 1);
                x.keys[i] = successor.keys[0];
                remove(successor, successor);
            }
        } else if (!x.isLeaf()) {
            Node child = x.children[i];
            if (child.size < degree) {
                borrowFromSibling(x, i);
                if (x.children[i].size == 0) {
                    mergeChildren(x, i);
                }
                containsItem = remove(item, x.children[i]);
            } else {
                containsItem = remove(item, child);
            }
        }
        return containsItem;
    }

    private Node getSuccessor(Node x, int i) {
        while (!x.children[i].isLeaf()) {
            x = x.children[i];
        }
        return x;
    }

    private void borrowFromSibling(Node x, int i) {
        Node sibling = x.children[i - 1];
        if (i < x.size && sibling.size > degree) {
            for (int j = x.size - 1; j >= 0; j--) {
                x.keys[j + 1] = x.keys[j];
            }
            if (!x.children[i].isLeaf()) {
                for (int j = x.size; j > 0; j--) {
                    x.children[j] = x.children[j - 1];
                }
            }
            x.keys[0] = sibling.keys[sibling.size - 1];
            x.children[0] = sibling.children[sibling.size];
            sibling.size--;
            x.children[i].size++;
        } else if (i < x.size && sibling.size == degree) {
            for (int j = 0; j < sibling.size; j++) {
                sibling.keys[j] = sibling.keys[j + 1];
            }
            if (!sibling.children[sibling.size].isLeaf()) {
                for (int j = 0; j < sibling.size; j++) {
                    sibling.children[j] = sibling.children[j + 1];
                }
            }
            sibling.keys[sibling.size - 1] = x.keys[i - 1];
            if (!sibling.isLeaf()) {
                sibling.children[sibling.size] = x.children[i].children[0];
            }
            x.keys[i - 1] = sibling.keys[sibling.size - 2];
            sibling.size--;
            x.children[i].size++;
        }
    }

    private void mergeChildren(Node x, int i) {
        Node child = x.children[i];
        Node sibling = x.children[i + 1];
        for (int j = 0; j < sibling.size; j++) {
            child.keys[j + degree - 1] = sibling.keys[j];
        }
        if (!sibling.children[sibling.size].isLeaf()) {
            for (int j = 0; j < sibling.size; j++) {
                child.children[j + degree] = sibling.children[j];
            }
        }
        child.keys[2 * degree - 2] = x.keys[i];
        if (!x.isLeaf()) {
            child.children[2 * degree - 1] = sibling.children[sibling.size];
        }
        x.keys[i] = null;
        for (int j = i + 1; j < x.size; j++) {
            x.keys[j - 1] = x.keys[j];
        }
        for (int j = i + 2; j <= x.size; j++) {
            x.children[j - 1] = x.children[j];
        }
        child.size += sibling.size + 1;
        x.size--;
        sibling = null;
    }

    public synchronized boolean contains(T item) {
        return contains(item, root);
    }

    private boolean contains(T item, Node x) {
        int i = 0;
        while (i < x.size && order.compare(item, x.keys[i]) > 0) {
            i++;
        }
        if (i < x.size && order.compare(item, x.keys[i]) == 0) {
            return true;
        } else if (x.isLeaf()) {
            return false;
        }
        return contains(item, x.children[i]);
    }

    public synchronized T first() {
        if (root == null || root.size == 0) {
            throw new IllegalStateException();
        }
        Node current = root;
        while (!current.isLeaf()) {
            current = current.children[0];
        }
        return current.keys[0];
    }

    public synchronized T last() {
        if (root == null || root.size == 0) {
            throw new IllegalStateException();
        }
        Node current = root;
        while (!current.isLeaf()) {
            current = current.children[current.size];
        }
        return current.keys[current.size - 1];
    }

    public synchronized int size() {
        if (root == null) {
            return 0;
        }
        return size(root);
    }

    private int size(Node x) {
        if (x.isLeaf()) {
            return x.size;
        }
        int sum = 0;
        for (int i = 0; i <= x.size; i++) {
            sum += size(x.children[i]);
        }
        return sum;
    }

    public synchronized Object[] snapshot() {
        if (root == null) {
            return new Object[0];
        }
        Object[] result = new Object[size()];
        SnapshotVisitor visitor = new SnapshotVisitor();
        visit(root, visitor);
        return result;
    }

    private class SnapshotVisitor {
        int index = 0;

        void visit(T key) {
            result[index++] = key;
        }
    }

    private void visit(Node x, SnapshotVisitor visitor) {
        if (x.isLeaf()) {
            for (int i = 0; i < x.size; i++) {
                visitor.visit(x.keys[i]);
            }
        } else {
            for (int i = 0; i <= x.size; i++) {
                visit(x.children[i], visitor);
            }
        }
    }
}

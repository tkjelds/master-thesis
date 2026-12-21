@BTree.ThreadSafe
public final class BTree<T> {
    @interface ThreadSafe {}

    public interface Order<T> {
        int compare(T left, T right);
    }

    private static final class Node {
        final Object[] keys;
        final Node[] children;
        final boolean leaf;
        int keyCount;

        Node(boolean leaf, int maximumKeys, int maximumChildren) {
            this.leaf = leaf;
            this.keys = new Object[maximumKeys];
            this.children = new Node[maximumChildren];
        }
    }

    private static final class State {
        final Node root;
        final int size;

        State(Node root, int size) {
            this.root = root;
            this.size = size;
        }
    }

    private final int minimumDegree;
    private final int maximumKeys;
    private final int maximumChildren;
    private final Order<T> order;
    private final Object commitLock = new Object();
    private volatile State state = new State(null, 0);

    public BTree(int minimumDegree, Order<T> order) {
        if (minimumDegree < 2 || minimumDegree > Integer.MAX_VALUE / 2) {
            throw new IllegalArgumentException("Invalid minimum degree");
        }
        if (order == null) {
            throw new NullPointerException();
        }
        this.minimumDegree = minimumDegree;
        this.maximumChildren = 2 * minimumDegree;
        this.maximumKeys = maximumChildren - 1;
        this.order = order;
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        for (;;) {
            State observed = state;
            if (find(observed.root, item)) {
                return false;
            }

            Node newRoot;
            if (observed.root == null) {
                newRoot = newNode(true);
                newRoot.keys[0] = item;
                newRoot.keyCount = 1;
            } else if (observed.root.keyCount == maximumKeys) {
                newRoot = newNode(false);
                newRoot.children[0] = copyNode(observed.root);
                splitChild(newRoot, 0);
                insertNonFull(newRoot, item);
            } else {
                newRoot = copyNode(observed.root);
                insertNonFull(newRoot, item);
            }

            State replacement = new State(newRoot, observed.size + 1);
            synchronized (commitLock) {
                if (state == observed) {
                    state = replacement;
                    return true;
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        for (;;) {
            State observed = state;
            if (!find(observed.root, item)) {
                return false;
            }

            Node newRoot = copyNode(observed.root);
            deleteFrom(newRoot, item);
            if (newRoot.keyCount == 0) {
                newRoot = newRoot.leaf ? null : newRoot.children[0];
            }

            State replacement = new State(newRoot, observed.size - 1);
            synchronized (commitLock) {
                if (state == observed) {
                    state = replacement;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        State observed = state;
        return find(observed.root, item);
    }

    public T first() {
        State observed = state;
        if (observed.root == null) {
            throw new IllegalStateException("Tree is empty");
        }

        Node node = observed.root;
        while (!node.leaf) {
            node = node.children[0];
        }
        return element(node.keys[0]);
    }

    public T last() {
        State observed = state;
        if (observed.root == null) {
            throw new IllegalStateException("Tree is empty");
        }

        Node node = observed.root;
        while (!node.leaf) {
            node = node.children[node.keyCount];
        }
        return element(node.keys[node.keyCount - 1]);
    }

    public int size() {
        State observed = state;
        return observed.size;
    }

    public Object[] snapshot() {
        State observed = state;
        Object[] result = new Object[observed.size];
        writeSnapshot(observed.root, result, 0);
        return result;
    }

    private Node newNode(boolean leaf) {
        return new Node(leaf, maximumKeys, maximumChildren);
    }

    private Node copyNode(Node source) {
        Node copy = newNode(source.leaf);
        copy.keyCount = source.keyCount;
        for (int i = 0; i < source.keyCount; i++) {
            copy.keys[i] = source.keys[i];
        }
        if (!source.leaf) {
            for (int i = 0; i <= source.keyCount; i++) {
                copy.children[i] = source.children[i];
            }
        }
        return copy;
    }

    private boolean find(Node node, T item) {
        while (node != null) {
            int index = 0;
            while (index < node.keyCount
                    && order.compare(item, element(node.keys[index])) > 0) {
                index++;
            }
            if (index < node.keyCount
                    && order.compare(item, element(node.keys[index])) == 0) {
                return true;
            }
            if (node.leaf) {
                return false;
            }
            node = node.children[index];
        }
        return false;
    }

    private void insertNonFull(Node node, T item) {
        int index = node.keyCount - 1;
        if (node.leaf) {
            while (index >= 0
                    && order.compare(item, element(node.keys[index])) < 0) {
                node.keys[index + 1] = node.keys[index];
                index--;
            }
            node.keys[index + 1] = item;
            node.keyCount++;
            return;
        }

        while (index >= 0
                && order.compare(item, element(node.keys[index])) < 0) {
            index--;
        }
        index++;

        if (node.children[index].keyCount == maximumKeys) {
            splitChild(node, index);
            if (order.compare(item, element(node.keys[index])) > 0) {
                index++;
            }
        }

        Node child = copyNode(node.children[index]);
        node.children[index] = child;
        insertNonFull(child, item);
    }

    private void splitChild(Node parent, int index) {
        Node left = copyNode(parent.children[index]);
        Node right = newNode(left.leaf);
        right.keyCount = minimumDegree - 1;

        for (int j = 0; j < minimumDegree - 1; j++) {
            right.keys[j] = left.keys[j + minimumDegree];
            left.keys[j + minimumDegree] = null;
        }
        Object median = left.keys[minimumDegree - 1];
        left.keys[minimumDegree - 1] = null;

        if (!left.leaf) {
            for (int j = 0; j < minimumDegree; j++) {
                right.children[j] = left.children[j + minimumDegree];
                left.children[j + minimumDegree] = null;
            }
        }
        left.keyCount = minimumDegree - 1;

        for (int j = parent.keyCount; j >= index + 1; j--) {
            parent.children[j + 1] = parent.children[j];
        }
        parent.children[index] = left;
        parent.children[index + 1] = right;

        for (int j = parent.keyCount - 1; j >= index; j--) {
            parent.keys[j + 1] = parent.keys[j];
        }
        parent.keys[index] = median;
        parent.keyCount++;
    }

    private void deleteFrom(Node node, T item) {
        int index = 0;
        while (index < node.keyCount
                && order.compare(item, element(node.keys[index])) > 0) {
            index++;
        }

        if (index < node.keyCount
                && order.compare(item, element(node.keys[index])) == 0) {
            if (node.leaf) {
                removeKey(node, index);
            } else if (node.children[index].keyCount >= minimumDegree) {
                Node predecessorNode = node.children[index];
                while (!predecessorNode.leaf) {
                    predecessorNode = predecessorNode.children[predecessorNode.keyCount];
                }
                Object predecessor = predecessorNode.keys[predecessorNode.keyCount - 1];
                node.keys[index] = predecessor;
                Node child = copyNode(node.children[index]);
                node.children[index] = child;
                deleteFrom(child, element(predecessor));
            } else if (node.children[index + 1].keyCount >= minimumDegree) {
                Node successorNode = node.children[index + 1];
                while (!successorNode.leaf) {
                    successorNode = successorNode.children[0];
                }
                Object successor = successorNode.keys[0];
                node.keys[index] = successor;
                Node child = copyNode(node.children[index + 1]);
                node.children[index + 1] = child;
                deleteFrom(child, element(successor));
            } else {
                mergeChildren(node, index);
                deleteFrom(node.children[index], item);
            }
            return;
        }

        if (node.leaf) {
            return;
        }

        if (node.children[index].keyCount == minimumDegree - 1) {
            if (index > 0
                    && node.children[index - 1].keyCount >= minimumDegree) {
                borrowFromPrevious(node, index);
            } else if (index < node.keyCount
                    && node.children[index + 1].keyCount >= minimumDegree) {
                borrowFromNext(node, index);
            } else if (index < node.keyCount) {
                mergeChildren(node, index);
            } else {
                mergeChildren(node, index - 1);
                index--;
            }
        }

        Node child = copyNode(node.children[index]);
        node.children[index] = child;
        deleteFrom(child, item);
    }

    private void removeKey(Node node, int index) {
        for (int i = index; i < node.keyCount - 1; i++) {
            node.keys[i] = node.keys[i + 1];
        }
        node.keys[node.keyCount - 1] = null;
        node.keyCount--;
    }

    private void borrowFromPrevious(Node parent, int index) {
        Node child = copyNode(parent.children[index]);
        Node sibling = copyNode(parent.children[index - 1]);
        parent.children[index] = child;
        parent.children[index - 1] = sibling;

        for (int i = child.keyCount - 1; i >= 0; i--) {
            child.keys[i + 1] = child.keys[i];
        }
        if (!child.leaf) {
            for (int i = child.keyCount; i >= 0; i--) {
                child.children[i + 1] = child.children[i];
            }
            child.children[0] = sibling.children[sibling.keyCount];
            sibling.children[sibling.keyCount] = null;
        }

        child.keys[0] = parent.keys[index - 1];
        parent.keys[index - 1] = sibling.keys[sibling.keyCount - 1];
        sibling.keys[sibling.keyCount - 1] = null;
        child.keyCount++;
        sibling.keyCount--;
    }

    private void borrowFromNext(Node parent, int index) {
        Node child = copyNode(parent.children[index]);
        Node sibling = copyNode(parent.children[index + 1]);
        parent.children[index] = child;
        parent.children[index + 1] = sibling;

        child.keys[child.keyCount] = parent.keys[index];
        if (!child.leaf) {
            child.children[child.keyCount + 1] = sibling.children[0];
            for (int i = 0; i < sibling.keyCount; i++) {
                sibling.children[i] = sibling.children[i + 1];
            }
            sibling.children[sibling.keyCount] = null;
        }

        parent.keys[index] = sibling.keys[0];
        for (int i = 0; i < sibling.keyCount - 1; i++) {
            sibling.keys[i] = sibling.keys[i + 1];
        }
        sibling.keys[sibling.keyCount - 1] = null;
        child.keyCount++;
        sibling.keyCount--;
    }

    private void mergeChildren(Node parent, int index) {
        Node left = copyNode(parent.children[index]);
        Node right = copyNode(parent.children[index + 1]);

        left.keys[left.keyCount] = parent.keys[index];
        for (int i = 0; i < right.keyCount; i++) {
            left.keys[left.keyCount + 1 + i] = right.keys[i];
        }
        if (!left.leaf) {
            for (int i = 0; i <= right.keyCount; i++) {
                left.children[left.keyCount + 1 + i] = right.children[i];
            }
        }
        left.keyCount += right.keyCount + 1;
        parent.children[index] = left;

        for (int i = index; i < parent.keyCount - 1; i++) {
            parent.keys[i] = parent.keys[i + 1];
        }
        parent.keys[parent.keyCount - 1] = null;
        for (int i = index + 1; i < parent.keyCount; i++) {
            parent.children[i] = parent.children[i + 1];
        }
        parent.children[parent.keyCount] = null;
        parent.keyCount--;
    }

    private int writeSnapshot(Node node, Object[] result, int offset) {
        if (node == null) {
            return offset;
        }
        for (int i = 0; i < node.keyCount; i++) {
            if (!node.leaf) {
                offset = writeSnapshot(node.children[i], result, offset);
            }
            result[offset++] = node.keys[i];
        }
        if (!node.leaf) {
            offset = writeSnapshot(node.children[node.keyCount], result, offset);
        }
        return offset;
    }

    @SuppressWarnings("unchecked")
    private T element(Object value) {
        return (T) value;
    }
}

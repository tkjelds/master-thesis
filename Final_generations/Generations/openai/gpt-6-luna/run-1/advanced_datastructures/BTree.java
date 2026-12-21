@BTree.ThreadSafe
public final class BTree<T> {
    @interface ThreadSafe {}

    public interface Order<T> {
        int compare(T left, T right);
    }

    private static final class Node {
        final Object[] keys;
        final Node[] children;

        Node(Object[] keys, Node[] children) {
            this.keys = keys;
            this.children = children;
        }

        boolean isLeaf() {
            return children == null;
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

    private static final class InsertResult {
        final Node node;
        final Node left;
        final Node right;
        final Object promoted;
        final boolean split;
        final boolean changed;

        private InsertResult(Node node, Node left, Object promoted, Node right,
                             boolean split, boolean changed) {
            this.node = node;
            this.left = left;
            this.promoted = promoted;
            this.right = right;
            this.split = split;
            this.changed = changed;
        }

        static InsertResult unchanged(Node node) {
            return new InsertResult(node, null, null, null, false, false);
        }

        static InsertResult node(Node node) {
            return new InsertResult(node, null, null, null, false, true);
        }

        static InsertResult split(Node left, Object promoted, Node right) {
            return new InsertResult(null, left, promoted, right, true, true);
        }
    }

    private final int minimumDegree;
    private final int maximumKeys;
    private final Order<T> order;
    private final Object publicationLock = new Object();
    private volatile State state = new State(null, 0);

    public BTree(int minimumDegree, Order<T> order) {
        if (minimumDegree < 2 || minimumDegree > (Integer.MAX_VALUE - 1) / 2) {
            throw new IllegalArgumentException("Invalid minimum degree");
        }
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.minimumDegree = minimumDegree;
        this.maximumKeys = 2 * minimumDegree - 1;
        this.order = order;
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        for (;;) {
            State observed = state;
            if (find(observed.root, item) >= 0) {
                return false;
            }
            if (observed.size == Integer.MAX_VALUE) {
                throw new IllegalStateException("Tree size exceeds int capacity");
            }

            Node newRoot;
            if (observed.root == null) {
                newRoot = new Node(new Object[] { item }, null);
            } else {
                InsertResult result = insert(observed.root, item);
                if (result.split) {
                    newRoot = new Node(
                            new Object[] { result.promoted },
                            new Node[] { result.left, result.right });
                } else {
                    newRoot = result.node;
                }
            }

            State replacement = new State(newRoot, observed.size + 1);
            synchronized (publicationLock) {
                if (state == observed) {
                    state = replacement;
                    return true;
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        for (;;) {
            State observed = state;
            if (find(observed.root, item) < 0) {
                return false;
            }

            Node newRoot = delete(observed.root, item);
            if (newRoot != null && newRoot.keys.length == 0) {
                newRoot = newRoot.isLeaf() ? null : newRoot.children[0];
            }

            State replacement = new State(newRoot, observed.size - 1);
            synchronized (publicationLock) {
                if (state == observed) {
                    state = replacement;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        State observed = state;
        return find(observed.root, item) >= 0;
    }

    public T first() {
        State observed = state;
        if (observed.root == null) {
            throw new IllegalStateException("Tree is empty");
        }
        Node node = observed.root;
        while (!node.isLeaf()) {
            node = node.children[0];
        }
        return cast(node.keys[0]);
    }

    public T last() {
        State observed = state;
        if (observed.root == null) {
            throw new IllegalStateException("Tree is empty");
        }
        Node node = observed.root;
        while (!node.isLeaf()) {
            node = node.children[node.keys.length];
        }
        return cast(node.keys[node.keys.length - 1]);
    }

    public int size() {
        return state.size;
    }

    public Object[] snapshot() {
        State observed = state;
        Object[] result = new Object[observed.size];
        int[] position = new int[] { 0 };
        writeInOrder(observed.root, result, position);
        return result;
    }

    private int find(Node node, T item) {
        while (node != null) {
            int index = lowerBound(node.keys, item);
            if (index < node.keys.length
                    && order.compare(item, cast(node.keys[index])) == 0) {
                return index;
            }
            if (node.isLeaf()) {
                return -1;
            }
            node = node.children[index];
        }
        return -1;
    }

    private int lowerBound(Object[] keys, T item) {
        int low = 0;
        int high = keys.length;
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (order.compare(cast(keys[middle]), item) < 0) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }

    private InsertResult insert(Node node, T item) {
        int index = lowerBound(node.keys, item);
        if (index < node.keys.length
                && order.compare(item, cast(node.keys[index])) == 0) {
            return InsertResult.unchanged(node);
        }

        if (node.isLeaf()) {
            Object[] expanded = new Object[node.keys.length + 1];
            System.arraycopy(node.keys, 0, expanded, 0, index);
            expanded[index] = item;
            System.arraycopy(node.keys, index, expanded, index + 1,
                    node.keys.length - index);

            if (expanded.length <= maximumKeys) {
                return InsertResult.node(new Node(expanded, null));
            }
            return splitNode(expanded, null);
        }

        InsertResult childResult = insert(node.children[index], item);
        if (!childResult.changed) {
            return InsertResult.unchanged(node);
        }

        Object[] expandedKeys;
        Node[] expandedChildren;
        if (childResult.split) {
            expandedKeys = new Object[node.keys.length + 1];
            System.arraycopy(node.keys, 0, expandedKeys, 0, index);
            expandedKeys[index] = childResult.promoted;
            System.arraycopy(node.keys, index, expandedKeys, index + 1,
                    node.keys.length - index);

            expandedChildren = new Node[node.children.length + 1];
            System.arraycopy(node.children, 0, expandedChildren, 0, index);
            expandedChildren[index] = childResult.left;
            expandedChildren[index + 1] = childResult.right;
            System.arraycopy(node.children, index + 1, expandedChildren,
                    index + 2, node.children.length - index - 1);
        } else {
            expandedKeys = node.keys.clone();
            expandedChildren = node.children.clone();
            expandedChildren[index] = childResult.node;
        }

        if (expandedKeys.length <= maximumKeys) {
            return InsertResult.node(new Node(expandedKeys, expandedChildren));
        }
        return splitNode(expandedKeys, expandedChildren);
    }

    private InsertResult splitNode(Object[] keys, Node[] children) {
        int middle = minimumDegree;
        Object promoted = keys[middle];

        Object[] leftKeys = new Object[middle];
        Object[] rightKeys = new Object[keys.length - middle - 1];
        System.arraycopy(keys, 0, leftKeys, 0, middle);
        System.arraycopy(keys, middle + 1, rightKeys, 0, rightKeys.length);

        if (children == null) {
            return InsertResult.split(new Node(leftKeys, null), promoted,
                    new Node(rightKeys, null));
        }

        Node[] leftChildren = new Node[middle + 1];
        Node[] rightChildren = new Node[children.length - middle - 1];
        System.arraycopy(children, 0, leftChildren, 0, leftChildren.length);
        System.arraycopy(children, middle + 1, rightChildren, 0,
                rightChildren.length);
        return InsertResult.split(new Node(leftKeys, leftChildren), promoted,
                new Node(rightKeys, rightChildren));
    }

    private Node delete(Node node, T item) {
        int index = lowerBound(node.keys, item);
        boolean found = index < node.keys.length
                && order.compare(item, cast(node.keys[index])) == 0;

        if (found) {
            if (node.isLeaf()) {
                return new Node(removeKey(node.keys, index), null);
            }

            Node left = node.children[index];
            Node right = node.children[index + 1];

            if (left.keys.length >= minimumDegree) {
                Object predecessor = maximum(left);
                Object[] keys = node.keys.clone();
                keys[index] = predecessor;
                Node[] children = node.children.clone();
                children[index] = delete(left, cast(predecessor));
                return new Node(keys, children);
            }

            if (right.keys.length >= minimumDegree) {
                Object successor = minimum(right);
                Object[] keys = node.keys.clone();
                keys[index] = successor;
                Node[] children = node.children.clone();
                children[index + 1] = delete(right, cast(successor));
                return new Node(keys, children);
            }

            Node merged = merge(left, node.keys[index], right);
            Node[] children = new Node[node.children.length - 1];
            System.arraycopy(node.children, 0, children, 0, index);
            children[index] = delete(merged, item);
            System.arraycopy(node.children, index + 2, children, index + 1,
                    node.children.length - index - 2);
            return new Node(removeKey(node.keys, index), children);
        }

        if (node.isLeaf()) {
            return node;
        }

        Node parent = node;
        int childIndex = index;
        Node child = parent.children[childIndex];

        if (child.keys.length == minimumDegree - 1) {
            if (childIndex > 0
                    && parent.children[childIndex - 1].keys.length >= minimumDegree) {
                parent = borrowFromLeft(parent, childIndex);
            } else if (childIndex < parent.keys.length
                    && parent.children[childIndex + 1].keys.length >= minimumDegree) {
                parent = borrowFromRight(parent, childIndex);
            } else if (childIndex < parent.keys.length) {
                parent = mergeAt(parent, childIndex);
            } else {
                parent = mergeAt(parent, childIndex - 1);
                childIndex--;
            }
        }

        Node[] children = parent.children.clone();
        children[childIndex] = delete(children[childIndex], item);
        return new Node(parent.keys, children);
    }

    private Node borrowFromLeft(Node parent, int childIndex) {
        int leftIndex = childIndex - 1;
        Node left = parent.children[leftIndex];
        Node child = parent.children[childIndex];

        Object[] leftKeys = removeKey(left.keys, left.keys.length - 1);
        Object[] childKeys = new Object[child.keys.length + 1];
        childKeys[0] = parent.keys[leftIndex];
        System.arraycopy(child.keys, 0, childKeys, 1, child.keys.length);

        Node newLeft;
        Node newChild;
        if (left.isLeaf()) {
            newLeft = new Node(leftKeys, null);
            newChild = new Node(childKeys, null);
        } else {
            Node[] leftChildren = new Node[left.children.length - 1];
            System.arraycopy(left.children, 0, leftChildren, 0,
                    leftChildren.length);
            Node[] childChildren = new Node[child.children.length + 1];
            childChildren[0] = left.children[left.children.length - 1];
            System.arraycopy(child.children, 0, childChildren, 1,
                    child.children.length);
            newLeft = new Node(leftKeys, leftChildren);
            newChild = new Node(childKeys, childChildren);
        }

        Object[] keys = parent.keys.clone();
        keys[leftIndex] = left.keys[left.keys.length - 1];
        Node[] children = parent.children.clone();
        children[leftIndex] = newLeft;
        children[childIndex] = newChild;
        return new Node(keys, children);
    }

    private Node borrowFromRight(Node parent, int childIndex) {
        Node child = parent.children[childIndex];
        Node right = parent.children[childIndex + 1];

        Object[] childKeys = new Object[child.keys.length + 1];
        System.arraycopy(child.keys, 0, childKeys, 0, child.keys.length);
        childKeys[child.keys.length] = parent.keys[childIndex];
        Object[] rightKeys = removeKey(right.keys, 0);

        Node newChild;
        Node newRight;
        if (right.isLeaf()) {
            newChild = new Node(childKeys, null);
            newRight = new Node(rightKeys, null);
        } else {
            Node[] childChildren = new Node[child.children.length + 1];
            System.arraycopy(child.children, 0, childChildren, 0,
                    child.children.length);
            childChildren[child.children.length] = right.children[0];

            Node[] rightChildren = new Node[right.children.length - 1];
            System.arraycopy(right.children, 1, rightChildren, 0,
                    rightChildren.length);
            newChild = new Node(childKeys, childChildren);
            newRight = new Node(rightKeys, rightChildren);
        }

        Object[] keys = parent.keys.clone();
        keys[childIndex] = right.keys[0];
        Node[] children = parent.children.clone();
        children[childIndex] = newChild;
        children[childIndex + 1] = newRight;
        return new Node(keys, children);
    }

    private Node mergeAt(Node parent, int leftIndex) {
        Node merged = merge(parent.children[leftIndex], parent.keys[leftIndex],
                parent.children[leftIndex + 1]);

        Object[] keys = removeKey(parent.keys, leftIndex);
        Node[] children = new Node[parent.children.length - 1];
        System.arraycopy(parent.children, 0, children, 0, leftIndex);
        children[leftIndex] = merged;
        System.arraycopy(parent.children, leftIndex + 2, children, leftIndex + 1,
                parent.children.length - leftIndex - 2);
        return new Node(keys, children);
    }

    private Node merge(Node left, Object separator, Node right) {
        Object[] keys = new Object[left.keys.length + 1 + right.keys.length];
        System.arraycopy(left.keys, 0, keys, 0, left.keys.length);
        keys[left.keys.length] = separator;
        System.arraycopy(right.keys, 0, keys, left.keys.length + 1,
                right.keys.length);

        if (left.isLeaf()) {
            return new Node(keys, null);
        }

        Node[] children = new Node[left.children.length + right.children.length];
        System.arraycopy(left.children, 0, children, 0, left.children.length);
        System.arraycopy(right.children, 0, children, left.children.length,
                right.children.length);
        return new Node(keys, children);
    }

    private Object[] removeKey(Object[] keys, int index) {
        Object[] result = new Object[keys.length - 1];
        System.arraycopy(keys, 0, result, 0, index);
        System.arraycopy(keys, index + 1, result, index,
                keys.length - index - 1);
        return result;
    }

    private Object minimum(Node node) {
        while (!node.isLeaf()) {
            node = node.children[0];
        }
        return node.keys[0];
    }

    private Object maximum(Node node) {
        while (!node.isLeaf()) {
            node = node.children[node.keys.length];
        }
        return node.keys[node.keys.length - 1];
    }

    private void writeInOrder(Node node, Object[] destination, int[] position) {
        if (node == null) {
            return;
        }
        if (node.isLeaf()) {
            System.arraycopy(node.keys, 0, destination, position[0],
                    node.keys.length);
            position[0] += node.keys.length;
            return;
        }

        for (int i = 0; i < node.keys.length; i++) {
            writeInOrder(node.children[i], destination, position);
            destination[position[0]++] = node.keys[i];
        }
        writeInOrder(node.children[node.keys.length], destination, position);
    }

    @SuppressWarnings("unchecked")
    private T cast(Object value) {
        return (T) value;
    }
}

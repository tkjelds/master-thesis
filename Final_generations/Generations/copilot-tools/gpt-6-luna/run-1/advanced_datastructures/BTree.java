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
    }

    private static final class State {
        final Node root;
        final int size;

        State(Node root, int size) {
            this.root = root;
            this.size = size;
        }
    }

    private static final class Change {
        final Node node;
        final Object pivot;
        final Node right;
        final boolean split;
        final boolean changed;

        Change(Node node, Object pivot, Node right, boolean split, boolean changed) {
            this.node = node;
            this.pivot = pivot;
            this.right = right;
            this.split = split;
            this.changed = changed;
        }
    }

    private static final class DeleteResult {
        final Node node;
        final boolean removed;

        DeleteResult(Node node, boolean removed) {
            this.node = node;
            this.removed = removed;
        }
    }

    private final int minimumDegree;
    private final int maximumKeys;
    private final Order<T> order;
    private final Object publication = new Object();
    private volatile State state = new State(null, 0);

    public BTree(int minimumDegree, Order<T> order) {
        if (minimumDegree < 2 || minimumDegree > Integer.MAX_VALUE / 2) {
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
            Change change;

            if (observed.root == null) {
                change = new Change(new Node(new Object[] { item }, null),
                        null, null, false, true);
            } else {
                change = insert(observed.root, item, order, minimumDegree, maximumKeys);
                if (!change.changed) {
                    return false;
                }
                if (change.split) {
                    change = new Change(
                            new Node(new Object[] { change.pivot },
                                    new Node[] { change.node, change.right }),
                            null, null, false, true);
                }
            }

            if (observed.size == Integer.MAX_VALUE) {
                throw new IllegalStateException("Tree size exceeds int capacity");
            }
            State updated = new State(change.node, observed.size + 1);
            synchronized (publication) {
                if (state == observed) {
                    state = updated;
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
            if (observed.root == null) {
                return false;
            }

            DeleteResult result = delete(observed.root, item, order, minimumDegree);
            if (!result.removed) {
                return false;
            }

            Node root = result.node;
            if (root.keys.length == 0) {
                root = root.children == null ? null : root.children[0];
            }
            State updated = new State(root, observed.size - 1);
            synchronized (publication) {
                if (state == observed) {
                    state = updated;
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
        Node node = observed.root;

        while (node != null) {
            int index = lowerBound(node.keys, item, order);
            if (index < node.keys.length
                    && order.compare(item, element(node.keys[index])) == 0) {
                return true;
            }
            if (node.children == null) {
                return false;
            }
            node = node.children[index];
        }
        return false;
    }

    public T first() {
        State observed = state;
        Node node = observed.root;
        if (node == null) {
            throw new IllegalStateException("Tree is empty");
        }
        while (node.children != null) {
            node = node.children[0];
        }
        return element(node.keys[0]);
    }

    public T last() {
        State observed = state;
        Node node = observed.root;
        if (node == null) {
            throw new IllegalStateException("Tree is empty");
        }
        while (node.children != null) {
            node = node.children[node.children.length - 1];
        }
        return element(node.keys[node.keys.length - 1]);
    }

    public int size() {
        return state.size;
    }

    public Object[] snapshot() {
        State observed = state;
        Object[] result = new Object[observed.size];
        collect(observed.root, result, 0);
        return result;
    }

    private static <T> Change insert(Node node, T item, Order<T> order,
            int degree, int maximumKeys) {
        int index = lowerBound(node.keys, item, order);

        if (index < node.keys.length
                && order.compare(item, element(node.keys[index])) == 0) {
            return new Change(node, null, null, false, false);
        }

        if (node.children == null) {
            Object[] keys = insertKey(node.keys, index, item);
            Node expanded = new Node(keys, null);
            if (keys.length <= maximumKeys) {
                return new Change(expanded, null, null, false, true);
            }
            return split(expanded, degree);
        }

        Change childChange = insert(node.children[index], item, order, degree, maximumKeys);
        if (!childChange.changed) {
            return new Change(node, null, null, false, false);
        }

        Object[] keys;
        Node[] children;
        if (childChange.split) {
            keys = insertKey(node.keys, index, childChange.pivot);
            children = new Node[node.children.length + 1];
            for (int i = 0; i < index; i++) {
                children[i] = node.children[i];
            }
            children[index] = childChange.node;
            children[index + 1] = childChange.right;
            for (int i = index + 1; i < node.children.length; i++) {
                children[i + 1] = node.children[i];
            }
        } else {
            keys = node.keys;
            children = copyChildren(node.children);
            children[index] = childChange.node;
        }

        Node expanded = new Node(keys, children);
        if (keys.length <= maximumKeys) {
            return new Change(expanded, null, null, false, true);
        }
        return split(expanded, degree);
    }

    private static Change split(Node node, int degree) {
        int middle = degree;
        Object pivot = node.keys[middle];

        Object[] leftKeys = new Object[middle];
        Object[] rightKeys = new Object[node.keys.length - middle - 1];
        for (int i = 0; i < leftKeys.length; i++) {
            leftKeys[i] = node.keys[i];
        }
        for (int i = 0; i < rightKeys.length; i++) {
            rightKeys[i] = node.keys[middle + 1 + i];
        }

        Node[] leftChildren = null;
        Node[] rightChildren = null;
        if (node.children != null) {
            leftChildren = new Node[middle + 1];
            rightChildren = new Node[node.children.length - middle - 1];
            for (int i = 0; i < leftChildren.length; i++) {
                leftChildren[i] = node.children[i];
            }
            for (int i = 0; i < rightChildren.length; i++) {
                rightChildren[i] = node.children[middle + 1 + i];
            }
        }

        return new Change(new Node(leftKeys, leftChildren), pivot,
                new Node(rightKeys, rightChildren), true, true);
    }

    private static <T> DeleteResult delete(Node node, T item, Order<T> order, int degree) {
        int index = lowerBound(node.keys, item, order);
        boolean found = index < node.keys.length
                && order.compare(item, element(node.keys[index])) == 0;

        if (node.children == null) {
            if (!found) {
                return new DeleteResult(node, false);
            }
            return new DeleteResult(new Node(removeKey(node.keys, index), null), true);
        }

        if (found) {
            Node left = node.children[index];
            Node right = node.children[index + 1];

            if (left.keys.length >= degree) {
                Object predecessor = maximumKey(left);
                DeleteResult result = deleteMaximum(left, degree);
                Object[] keys = replaceKey(node.keys, index, predecessor);
                Node[] children = copyChildren(node.children);
                children[index] = result.node;
                Node updated = new Node(keys, children);
                if (children[index].keys.length < degree - 1) {
                    updated = repairChild(updated, index, degree);
                }
                return new DeleteResult(updated, true);
            }

            if (right.keys.length >= degree) {
                Object successor = minimumKey(right);
                DeleteResult result = deleteMinimum(right, degree);
                Object[] keys = replaceKey(node.keys, index, successor);
                Node[] children = copyChildren(node.children);
                children[index + 1] = result.node;
                Node updated = new Node(keys, children);
                if (children[index + 1].keys.length < degree - 1) {
                    updated = repairChild(updated, index + 1, degree);
                }
                return new DeleteResult(updated, true);
            }

            Node merged = merge(left, node.keys[index], right);
            DeleteResult result = delete(merged, item, order, degree);
            Object[] keys = removeKey(node.keys, index);
            Node[] children = removeChild(node.children, index + 1);
            children[index] = result.node;
            return new DeleteResult(new Node(keys, children), true);
        }

        DeleteResult result = delete(node.children[index], item, order, degree);
        if (!result.removed) {
            return new DeleteResult(node, false);
        }

        Node[] children = copyChildren(node.children);
        children[index] = result.node;
        Node updated = new Node(node.keys, children);
        if (children[index].keys.length < degree - 1) {
            updated = repairChild(updated, index, degree);
        }
        return new DeleteResult(updated, true);
    }

    private static DeleteResult deleteMaximum(Node node, int degree) {
        if (node.children == null) {
            return new DeleteResult(new Node(removeKey(node.keys, node.keys.length - 1), null), true);
        }

        int index = node.children.length - 1;
        DeleteResult result = deleteMaximum(node.children[index], degree);
        Node[] children = copyChildren(node.children);
        children[index] = result.node;
        Node updated = new Node(node.keys, children);
        if (children[index].keys.length < degree - 1) {
            updated = repairChild(updated, index, degree);
        }
        return new DeleteResult(updated, true);
    }

    private static DeleteResult deleteMinimum(Node node, int degree) {
        if (node.children == null) {
            return new DeleteResult(new Node(removeKey(node.keys, 0), null), true);
        }

        DeleteResult result = deleteMinimum(node.children[0], degree);
        Node[] children = copyChildren(node.children);
        children[0] = result.node;
        Node updated = new Node(node.keys, children);
        if (children[0].keys.length < degree - 1) {
            updated = repairChild(updated, 0, degree);
        }
        return new DeleteResult(updated, true);
    }

    private static Node repairChild(Node parent, int index, int degree) {
        Node child = parent.children[index];

        if (index > 0) {
            Node left = parent.children[index - 1];
            if (left.keys.length >= degree) {
                int last = left.keys.length - 1;
                Object[] childKeys = new Object[child.keys.length + 1];
                childKeys[0] = parent.keys[index - 1];
                for (int i = 0; i < child.keys.length; i++) {
                    childKeys[i + 1] = child.keys[i];
                }

                Object[] parentKeys = copyKeys(parent.keys);
                parentKeys[index - 1] = left.keys[last];
                Node[] children = copyChildren(parent.children);
                children[index - 1] = new Node(removeKey(left.keys, last),
                        left.children == null ? null : removeChild(left.children, left.children.length - 1));

                Node[] childChildren = null;
                if (child.children != null) {
                    childChildren = new Node[child.children.length + 1];
                    childChildren[0] = left.children[left.children.length - 1];
                    for (int i = 0; i < child.children.length; i++) {
                        childChildren[i + 1] = child.children[i];
                    }
                }
                children[index] = new Node(childKeys, childChildren);
                return new Node(parentKeys, children);
            }
        }

        if (index + 1 < parent.children.length) {
            Node right = parent.children[index + 1];
            if (right.keys.length >= degree) {
                Object[] childKeys = new Object[child.keys.length + 1];
                for (int i = 0; i < child.keys.length; i++) {
                    childKeys[i] = child.keys[i];
                }
                childKeys[child.keys.length] = parent.keys[index];

                Object[] parentKeys = copyKeys(parent.keys);
                parentKeys[index] = right.keys[0];
                Node[] children = copyChildren(parent.children);

                Node[] childChildren = null;
                Node[] rightChildren = null;
                if (child.children != null) {
                    childChildren = new Node[child.children.length + 1];
                    for (int i = 0; i < child.children.length; i++) {
                        childChildren[i] = child.children[i];
                    }
                    childChildren[child.children.length] = right.children[0];
                    rightChildren = removeChild(right.children, 0);
                }

                children[index] = new Node(childKeys, childChildren);
                children[index + 1] = new Node(removeKey(right.keys, 0), rightChildren);
                return new Node(parentKeys, children);
            }
        }

        if (index > 0) {
            Node left = parent.children[index - 1];
            Node merged = merge(left, parent.keys[index - 1], child);
            Object[] keys = removeKey(parent.keys, index - 1);
            Node[] children = removeChild(parent.children, index);
            children[index - 1] = merged;
            return new Node(keys, children);
        }

        Node right = parent.children[index + 1];
        Node merged = merge(child, parent.keys[index], right);
        Object[] keys = removeKey(parent.keys, index);
        Node[] children = removeChild(parent.children, index + 1);
        children[index] = merged;
        return new Node(keys, children);
    }

    private static Node merge(Node left, Object separator, Node right) {
        Object[] keys = new Object[left.keys.length + 1 + right.keys.length];
        for (int i = 0; i < left.keys.length; i++) {
            keys[i] = left.keys[i];
        }
        keys[left.keys.length] = separator;
        for (int i = 0; i < right.keys.length; i++) {
            keys[left.keys.length + 1 + i] = right.keys[i];
        }

        Node[] children = null;
        if (left.children != null) {
            children = new Node[left.children.length + right.children.length];
            for (int i = 0; i < left.children.length; i++) {
                children[i] = left.children[i];
            }
            for (int i = 0; i < right.children.length; i++) {
                children[left.children.length + i] = right.children[i];
            }
        }
        return new Node(keys, children);
    }

    private static Object maximumKey(Node node) {
        while (node.children != null) {
            node = node.children[node.children.length - 1];
        }
        return node.keys[node.keys.length - 1];
    }

    private static Object minimumKey(Node node) {
        while (node.children != null) {
            node = node.children[0];
        }
        return node.keys[0];
    }

    private static <T> int lowerBound(Object[] keys, T item, Order<T> order) {
        int low = 0;
        int high = keys.length;
        while (low < high) {
            int middle = low + (high - low) / 2;
            if (order.compare(item, element(keys[middle])) > 0) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }

    private static Object[] insertKey(Object[] source, int index, Object value) {
        Object[] result = new Object[source.length + 1];
        for (int i = 0; i < index; i++) {
            result[i] = source[i];
        }
        result[index] = value;
        for (int i = index; i < source.length; i++) {
            result[i + 1] = source[i];
        }
        return result;
    }

    private static Object[] removeKey(Object[] source, int index) {
        Object[] result = new Object[source.length - 1];
        for (int i = 0; i < index; i++) {
            result[i] = source[i];
        }
        for (int i = index + 1; i < source.length; i++) {
            result[i - 1] = source[i];
        }
        return result;
    }

    private static Object[] replaceKey(Object[] source, int index, Object value) {
        Object[] result = copyKeys(source);
        result[index] = value;
        return result;
    }

    private static Object[] copyKeys(Object[] source) {
        Object[] result = new Object[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static Node[] copyChildren(Node[] source) {
        Node[] result = new Node[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static Node[] removeChild(Node[] source, int index) {
        Node[] result = new Node[source.length - 1];
        for (int i = 0; i < index; i++) {
            result[i] = source[i];
        }
        for (int i = index + 1; i < source.length; i++) {
            result[i - 1] = source[i];
        }
        return result;
    }

    private static int collect(Node node, Object[] result, int position) {
        if (node == null) {
            return position;
        }
        if (node.children == null) {
            for (Object key : node.keys) {
                result[position++] = key;
            }
            return position;
        }

        for (int i = 0; i < node.keys.length; i++) {
            position = collect(node.children[i], result, position);
            result[position++] = node.keys[i];
        }
        return collect(node.children[node.keys.length], result, position);
    }

    @SuppressWarnings("unchecked")
    private static <T> T element(Object value) {
        return (T) value;
    }
}

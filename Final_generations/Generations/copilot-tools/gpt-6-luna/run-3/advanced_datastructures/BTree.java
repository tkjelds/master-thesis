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

    private static final class Split {
        final Node parent;
        final Node left;
        final Node right;
        final Object median;

        Split(Node parent, Node left, Node right, Object median) {
            this.parent = parent;
            this.left = left;
            this.right = right;
            this.median = median;
        }
    }

    private final int minimumDegree;
    private final int maximumKeys;
    private final Order<T> order;
    private final Object commitMonitor = new Object();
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
        requireNonNull(item);
        for (;;) {
            State before = state;
            if (find(before.root, item) >= 0) {
                return false;
            }
            if (before.size == Integer.MAX_VALUE) {
                throw new IllegalStateException("BTree size limit reached");
            }

            Node newRoot;
            if (before.root == null) {
                newRoot = new Node(new Object[] { item }, null);
            } else if (before.root.keys.length == maximumKeys) {
                Node root = splitRoot(before.root);
                newRoot = insertNonFull(root, item);
            } else {
                newRoot = insertNonFull(before.root, item);
            }
            State after = new State(newRoot, before.size + 1);

            synchronized (commitMonitor) {
                if (state == before) {
                    state = after;
                    return true;
                }
            }
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);
        for (;;) {
            State before = state;
            if (find(before.root, item) < 0) {
                return false;
            }

            Node newRoot = deleteKnown(before.root, item);
            if (newRoot.keys.length == 0) {
                newRoot = newRoot.isLeaf() ? null : newRoot.children[0];
            }
            State after = new State(newRoot, before.size - 1);

            synchronized (commitMonitor) {
                if (state == before) {
                    state = after;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        State observed = state;
        return find(observed.root, item) >= 0;
    }

    public T first() {
        State observed = state;
        if (observed.root == null) {
            throw new IllegalStateException("BTree is empty");
        }
        Node node = observed.root;
        while (!node.isLeaf()) {
            node = node.children[0];
        }
        return key(node.keys[0]);
    }

    public T last() {
        State observed = state;
        if (observed.root == null) {
            throw new IllegalStateException("BTree is empty");
        }
        Node node = observed.root;
        while (!node.isLeaf()) {
            node = node.children[node.keys.length];
        }
        return key(node.keys[node.keys.length - 1]);
    }

    public int size() {
        State observed = state;
        return observed.size;
    }

    public Object[] snapshot() {
        State observed = state;
        Object[] result = new Object[observed.size];
        int[] position = new int[1];
        writeSnapshot(observed.root, result, position);
        return result;
    }

    private void requireNonNull(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }

    private int compare(Object left, T right) {
        return order.compare(key(left), right);
    }

    @SuppressWarnings("unchecked")
    private T key(Object value) {
        return (T) value;
    }

    private int find(Node node, T item) {
        while (node != null) {
            int index = 0;
            while (index < node.keys.length && compare(node.keys[index], item) < 0) {
                index++;
            }
            if (index < node.keys.length && compare(node.keys[index], item) == 0) {
                return index;
            }
            if (node.isLeaf()) {
                return -1;
            }
            node = node.children[index];
        }
        return -1;
    }

    private Node splitRoot(Node root) {
        int degree = minimumDegree;
        Object median = root.keys[degree - 1];
        Node left = sliceNode(root, 0, degree - 1, 0, degree);
        Node right = sliceNode(root, degree, degree - 1, degree, degree);
        return new Node(new Object[] { median }, new Node[] { left, right });
    }

    private Node insertNonFull(Node node, Object item) {
        int index = 0;
        while (index < node.keys.length && compare(node.keys[index], key(item)) < 0) {
            index++;
        }

        if (node.isLeaf()) {
            Object[] keys = new Object[node.keys.length + 1];
            for (int i = 0; i < index; i++) {
                keys[i] = node.keys[i];
            }
            keys[index] = item;
            for (int i = index; i < node.keys.length; i++) {
                keys[i + 1] = node.keys[i];
            }
            return new Node(keys, null);
        }

        Node parent = node;
        if (parent.children[index].keys.length == maximumKeys) {
            parent = splitChild(parent, index);
            int comparison = compare(item, key(parent.keys[index]));
            if (comparison > 0) {
                index++;
            }
        }
        Node child = insertNonFull(parent.children[index], item);
        return replaceChild(parent, index, child);
    }

    private Node splitChild(Node parent, int index) {
        Node full = parent.children[index];
        int degree = minimumDegree;
        Object median = full.keys[degree - 1];
        Node left = sliceNode(full, 0, degree - 1, 0, degree);
        Node right = sliceNode(full, degree, degree - 1, degree, degree);

        Object[] keys = new Object[parent.keys.length + 1];
        for (int i = 0; i < index; i++) {
            keys[i] = parent.keys[i];
        }
        keys[index] = median;
        for (int i = index; i < parent.keys.length; i++) {
            keys[i + 1] = parent.keys[i];
        }

        Node[] children = new Node[parent.children.length + 1];
        for (int i = 0; i < index; i++) {
            children[i] = parent.children[i];
        }
        children[index] = left;
        children[index + 1] = right;
        for (int i = index + 1; i < parent.children.length; i++) {
            children[i + 1] = parent.children[i];
        }
        return new Node(keys, children);
    }

    private Node sliceNode(Node node, int keyStart, int keyCount, int childStart, int childCount) {
        Object[] keys = new Object[keyCount];
        for (int i = 0; i < keyCount; i++) {
            keys[i] = node.keys[keyStart + i];
        }
        if (node.isLeaf()) {
            return new Node(keys, null);
        }
        Node[] children = new Node[childCount];
        for (int i = 0; i < childCount; i++) {
            children[i] = node.children[childStart + i];
        }
        return new Node(keys, children);
    }

    private Node replaceChild(Node node, int index, Node child) {
        Node[] children = new Node[node.children.length];
        for (int i = 0; i < children.length; i++) {
            children[i] = i == index ? child : node.children[i];
        }
        return new Node(node.keys, children);
    }

    private Node deleteKnown(Node node, T item) {
        int index = 0;
        while (index < node.keys.length && compare(node.keys[index], item) < 0) {
            index++;
        }

        if (index < node.keys.length && compare(node.keys[index], item) == 0) {
            if (node.isLeaf()) {
                return removeLeafKey(node, index);
            }

            Node left = node.children[index];
            Node right = node.children[index + 1];
            if (left.keys.length >= minimumDegree) {
                Object predecessor = maximumKey(left);
                Node replaced = replaceKey(node, index, predecessor);
                return replaceChild(replaced, index, deleteKnown(left, key(predecessor)));
            }
            if (right.keys.length >= minimumDegree) {
                Object successor = minimumKey(right);
                Node replaced = replaceKey(node, index, successor);
                return replaceChild(replaced, index + 1, deleteKnown(right, key(successor)));
            }
            Node merged = mergeAt(node, index);
            return replaceChild(merged, index, deleteKnown(merged.children[index], item));
        }

        if (node.isLeaf()) {
            return node;
        }

        Node parent = node;
        int childIndex = index;
        if (parent.children[childIndex].keys.length == minimumDegree - 1) {
            if (childIndex > 0 &&
                    parent.children[childIndex - 1].keys.length >= minimumDegree) {
                parent = borrowFromPrevious(parent, childIndex);
            } else if (childIndex < parent.keys.length &&
                    parent.children[childIndex + 1].keys.length >= minimumDegree) {
                parent = borrowFromNext(parent, childIndex);
            } else if (childIndex < parent.keys.length) {
                parent = mergeAt(parent, childIndex);
            } else {
                parent = mergeAt(parent, childIndex - 1);
                childIndex--;
            }
        }

        Node child = deleteKnown(parent.children[childIndex], item);
        return replaceChild(parent, childIndex, child);
    }

    private Node removeLeafKey(Node node, int index) {
        Object[] keys = new Object[node.keys.length - 1];
        for (int i = 0, j = 0; i < node.keys.length; i++) {
            if (i != index) {
                keys[j++] = node.keys[i];
            }
        }
        return new Node(keys, null);
    }

    private Node replaceKey(Node node, int index, Object value) {
        Object[] keys = new Object[node.keys.length];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = i == index ? value : node.keys[i];
        }
        return new Node(keys, node.children);
    }

    private Object minimumKey(Node node) {
        while (!node.isLeaf()) {
            node = node.children[0];
        }
        return node.keys[0];
    }

    private Object maximumKey(Node node) {
        while (!node.isLeaf()) {
            node = node.children[node.keys.length];
        }
        return node.keys[node.keys.length - 1];
    }

    private Node borrowFromPrevious(Node parent, int childIndex) {
        Node sibling = parent.children[childIndex - 1];
        Node child = parent.children[childIndex];

        Object[] siblingKeys = new Object[sibling.keys.length - 1];
        for (int i = 0; i < siblingKeys.length; i++) {
            siblingKeys[i] = sibling.keys[i];
        }

        Object[] childKeys = new Object[child.keys.length + 1];
        childKeys[0] = parent.keys[childIndex - 1];
        for (int i = 0; i < child.keys.length; i++) {
            childKeys[i + 1] = child.keys[i];
        }

        Node newSibling;
        Node newChild;
        if (sibling.isLeaf()) {
            newSibling = new Node(siblingKeys, null);
            newChild = new Node(childKeys, null);
        } else {
            Node[] siblingChildren = new Node[sibling.children.length - 1];
            for (int i = 0; i < siblingChildren.length; i++) {
                siblingChildren[i] = sibling.children[i];
            }
            Node[] childChildren = new Node[child.children.length + 1];
            childChildren[0] = sibling.children[sibling.children.length - 1];
            for (int i = 0; i < child.children.length; i++) {
                childChildren[i + 1] = child.children[i];
            }
            newSibling = new Node(siblingKeys, siblingChildren);
            newChild = new Node(childKeys, childChildren);
        }

        Object[] keys = new Object[parent.keys.length];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = i == childIndex - 1
                    ? sibling.keys[sibling.keys.length - 1] : parent.keys[i];
        }
        Node[] children = copyChildren(parent.children);
        children[childIndex - 1] = newSibling;
        children[childIndex] = newChild;
        return new Node(keys, children);
    }

    private Node borrowFromNext(Node parent, int childIndex) {
        Node child = parent.children[childIndex];
        Node sibling = parent.children[childIndex + 1];

        Object[] siblingKeys = new Object[sibling.keys.length - 1];
        for (int i = 0; i < siblingKeys.length; i++) {
            siblingKeys[i] = sibling.keys[i + 1];
        }

        Object[] childKeys = new Object[child.keys.length + 1];
        for (int i = 0; i < child.keys.length; i++) {
            childKeys[i] = child.keys[i];
        }
        childKeys[child.keys.length] = parent.keys[childIndex];

        Node newChild;
        Node newSibling;
        if (sibling.isLeaf()) {
            newChild = new Node(childKeys, null);
            newSibling = new Node(siblingKeys, null);
        } else {
            Node[] childChildren = new Node[child.children.length + 1];
            for (int i = 0; i < child.children.length; i++) {
                childChildren[i] = child.children[i];
            }
            childChildren[child.children.length] = sibling.children[0];

            Node[] siblingChildren = new Node[sibling.children.length - 1];
            for (int i = 0; i < siblingChildren.length; i++) {
                siblingChildren[i] = sibling.children[i + 1];
            }
            newChild = new Node(childKeys, childChildren);
            newSibling = new Node(siblingKeys, siblingChildren);
        }

        Object[] keys = new Object[parent.keys.length];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = i == childIndex
                    ? sibling.keys[0] : parent.keys[i];
        }
        Node[] children = copyChildren(parent.children);
        children[childIndex] = newChild;
        children[childIndex + 1] = newSibling;
        return new Node(keys, children);
    }

    private Node mergeAt(Node parent, int index) {
        Node left = parent.children[index];
        Node right = parent.children[index + 1];

        Object[] mergedKeys = new Object[left.keys.length + 1 + right.keys.length];
        for (int i = 0; i < left.keys.length; i++) {
            mergedKeys[i] = left.keys[i];
        }
        mergedKeys[left.keys.length] = parent.keys[index];
        for (int i = 0; i < right.keys.length; i++) {
            mergedKeys[left.keys.length + 1 + i] = right.keys[i];
        }

        Node merged;
        if (left.isLeaf()) {
            merged = new Node(mergedKeys, null);
        } else {
            Node[] mergedChildren = new Node[left.children.length + right.children.length];
            for (int i = 0; i < left.children.length; i++) {
                mergedChildren[i] = left.children[i];
            }
            for (int i = 0; i < right.children.length; i++) {
                mergedChildren[left.children.length + i] = right.children[i];
            }
            merged = new Node(mergedKeys, mergedChildren);
        }

        Object[] keys = new Object[parent.keys.length - 1];
        for (int i = 0, j = 0; i < parent.keys.length; i++) {
            if (i != index) {
                keys[j++] = parent.keys[i];
            }
        }

        Node[] children = new Node[parent.children.length - 1];
        for (int i = 0, j = 0; i < parent.children.length; i++) {
            if (i == index) {
                children[j++] = merged;
            } else if (i != index + 1) {
                children[j++] = parent.children[i];
            }
        }
        return new Node(keys, children);
    }

    private Node[] copyChildren(Node[] children) {
        Node[] copy = new Node[children.length];
        for (int i = 0; i < children.length; i++) {
            copy[i] = children[i];
        }
        return copy;
    }

    private void writeSnapshot(Node node, Object[] result, int[] position) {
        if (node == null) {
            return;
        }
        for (int i = 0; i < node.keys.length; i++) {
            if (!node.isLeaf()) {
                writeSnapshot(node.children[i], result, position);
            }
            result[position[0]++] = node.keys[i];
        }
        if (!node.isLeaf()) {
            writeSnapshot(node.children[node.keys.length], result, position);
        }
    }
}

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

        int keyCount() {
            return keys.length;
        }

        boolean isLeaf() {
            return children == null;
        }
    }

    private static final class Version {
        final Node root;
        final int size;

        Version(Node root, int size) {
            this.root = root;
            this.size = size;
        }
    }

    private static final class InsertResult {
        final Node node;
        final Object promotedKey;
        final Node right;

        InsertResult(Node node, Object promotedKey, Node right) {
            this.node = node;
            this.promotedKey = promotedKey;
            this.right = right;
        }

        boolean split() {
            return right != null;
        }
    }

    private static final class Work {
        Object[] keys;
        Node[] children;
        int count;

        Work(Node node) {
            count = node.keyCount();
            keys = new Object[count + 1];
            System.arraycopy(node.keys, 0, keys, 0, count);
            if (!node.isLeaf()) {
                children = new Node[count + 2];
                System.arraycopy(node.children, 0, children, 0, count + 1);
            }
        }

        void ensureKeys(int capacity) {
            if (keys.length < capacity) {
                Object[] next = new Object[capacity];
                System.arraycopy(keys, 0, next, 0, count);
                keys = next;
            }
        }

        void ensureChildren(int capacity) {
            if (children != null && children.length < capacity) {
                Node[] next = new Node[capacity];
                System.arraycopy(children, 0, next, 0, count + 1);
                children = next;
            }
        }

        Node freeze() {
            Object[] frozenKeys = new Object[count];
            System.arraycopy(keys, 0, frozenKeys, 0, count);
            if (children == null) {
                return new Node(frozenKeys, null);
            }
            Node[] frozenChildren = new Node[count + 1];
            System.arraycopy(children, 0, frozenChildren, 0, count + 1);
            return new Node(frozenKeys, frozenChildren);
        }
    }

    private static final class Found {
        boolean value;
    }

    private final int minimumDegree;
    private final int maximumKeys;
    private final Order<T> order;
    private volatile Version current;

    public BTree(int minimumDegree, Order<T> order) {
        if (minimumDegree < 2 || minimumDegree > Integer.MAX_VALUE / 2) {
            throw new IllegalArgumentException("Invalid minimum degree");
        }
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.minimumDegree = minimumDegree;
        this.maximumKeys = minimumDegree * 2 - 1;
        this.order = order;
        this.current = new Version(null, 0);
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        for (;;) {
            Version observed = current;
            if (find(observed.root, item) >= 0) {
                return false;
            }
            if (observed.size == Integer.MAX_VALUE) {
                throw new IllegalStateException("B-tree size exceeds int capacity");
            }

            InsertResult result = insert(observed.root, item);
            Node newRoot;
            if (result.split()) {
                Object[] keys = new Object[] { result.promotedKey };
                Node[] children = new Node[] { result.node, result.right };
                newRoot = new Node(keys, children);
            } else {
                newRoot = result.node;
            }

            Version updated = new Version(newRoot, observed.size + 1);
            synchronized (observed) {
                if (current == observed) {
                    current = updated;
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
            Version observed = current;
            if (find(observed.root, item) < 0) {
                return false;
            }

            Found found = new Found();
            Node newRoot = delete(observed.root, item, found);
            if (newRoot != null && newRoot.keyCount() == 0) {
                newRoot = newRoot.isLeaf() ? null : newRoot.children[0];
            }

            Version updated = new Version(newRoot, observed.size - 1);
            synchronized (observed) {
                if (current == observed) {
                    current = updated;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        Version observed = current;
        return find(observed.root, item) >= 0;
    }

    public T first() {
        Version observed = current;
        Node node = observed.root;
        if (node == null) {
            throw new IllegalStateException("B-tree is empty");
        }
        while (!node.isLeaf()) {
            node = node.children[0];
        }
        return element(node.keys[0]);
    }

    public T last() {
        Version observed = current;
        Node node = observed.root;
        if (node == null) {
            throw new IllegalStateException("B-tree is empty");
        }
        while (!node.isLeaf()) {
            node = node.children[node.keyCount()];
        }
        return element(node.keys[node.keyCount() - 1]);
    }

    public int size() {
        return current.size;
    }

    public Object[] snapshot() {
        Version observed = current;
        Object[] result = new Object[observed.size];
        int[] position = new int[] { 0 };
        copyInOrder(observed.root, result, position);
        return result;
    }

    private int find(Node node, T item) {
        while (node != null) {
            int index = lowerBound(node, item);
            if (index < node.keyCount()
                    && order.compare(item, element(node.keys[index])) == 0) {
                return index;
            }
            if (node.isLeaf()) {
                return -1;
            }
            node = node.children[index];
        }
        return -1;
    }

    private int lowerBound(Node node, T item) {
        int low = 0;
        int high = node.keyCount();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (order.compare(element(node.keys[middle]), item) < 0) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }

    private InsertResult insert(Node node, T item) {
        if (node == null) {
            return new InsertResult(
                    new Node(new Object[] { item }, null), null, null);
        }

        int index = lowerBound(node, item);
        if (node.isLeaf()) {
            Object[] keys = new Object[node.keyCount() + 1];
            System.arraycopy(node.keys, 0, keys, 0, index);
            keys[index] = item;
            System.arraycopy(node.keys, index, keys, index + 1,
                    node.keyCount() - index);
            return splitIfNeeded(keys, null);
        }

        InsertResult childResult = insert(node.children[index], item);
        Object[] keys;
        Node[] children;

        if (!childResult.split()) {
            keys = node.keys.clone();
            children = node.children.clone();
            children[index] = childResult.node;
        } else {
            keys = new Object[node.keyCount() + 1];
            System.arraycopy(node.keys, 0, keys, 0, index);
            keys[index] = childResult.promotedKey;
            System.arraycopy(node.keys, index, keys, index + 1,
                    node.keyCount() - index);

            children = new Node[node.keyCount() + 2];
            System.arraycopy(node.children, 0, children, 0, index);
            children[index] = childResult.node;
            children[index + 1] = childResult.right;
            System.arraycopy(node.children, index + 1, children, index + 2,
                    node.keyCount() - index);
        }
        return splitIfNeeded(keys, children);
    }

    private InsertResult splitIfNeeded(Object[] keys, Node[] children) {
        if (keys.length <= maximumKeys) {
            return new InsertResult(new Node(keys, children), null, null);
        }

        int middle = minimumDegree;
        Object promoted = keys[middle];

        Object[] leftKeys = new Object[middle];
        System.arraycopy(keys, 0, leftKeys, 0, middle);
        Object[] rightKeys = new Object[keys.length - middle - 1];
        System.arraycopy(keys, middle + 1, rightKeys, 0, rightKeys.length);

        Node[] leftChildren = null;
        Node[] rightChildren = null;
        if (children != null) {
            leftChildren = new Node[middle + 1];
            System.arraycopy(children, 0, leftChildren, 0, middle + 1);
            rightChildren = new Node[rightKeys.length + 1];
            System.arraycopy(children, middle + 1, rightChildren, 0,
                    rightChildren.length);
        }

        return new InsertResult(
                new Node(leftKeys, leftChildren),
                promoted,
                new Node(rightKeys, rightChildren));
    }

    private Node delete(Node node, T item, Found found) {
        Work parent = new Work(node);
        int index = lowerBound(node, item);
        boolean matches = index < node.keyCount()
                && order.compare(item, element(node.keys[index])) == 0;

        if (matches) {
            found.value = true;
            if (node.isLeaf()) {
                removeKey(parent, index);
                return parent.freeze();
            }

            Node left = parent.children[index];
            Node right = parent.children[index + 1];
            if (left.keyCount() >= minimumDegree) {
                Object predecessor = maximumKey(left);
                parent.keys[index] = predecessor;
                parent.children[index] = delete(left, element(predecessor), found);
                return parent.freeze();
            }
            if (right.keyCount() >= minimumDegree) {
                Object successor = minimumKey(right);
                parent.keys[index] = successor;
                parent.children[index + 1] = delete(right, element(successor), found);
                return parent.freeze();
            }

            Node merged = merge(left, parent.keys[index], right);
            Node deleted = delete(merged, item, found);
            removeKey(parent, index);
            removeChild(parent, index + 1);
            parent.children[index] = deleted;
            return parent.freeze();
        }

        if (node.isLeaf()) {
            return node;
        }

        int childIndex = index;
        Node child = parent.children[childIndex];
        if (child.keyCount() == minimumDegree - 1) {
            if (childIndex > 0
                    && parent.children[childIndex - 1].keyCount() >= minimumDegree) {
                borrowFromPrevious(parent, childIndex);
            } else if (childIndex < parent.count
                    && parent.children[childIndex + 1].keyCount() >= minimumDegree) {
                borrowFromNext(parent, childIndex);
            } else if (childIndex > 0) {
                Node merged = merge(parent.children[childIndex - 1],
                        parent.keys[childIndex - 1], child);
                removeKey(parent, childIndex - 1);
                removeChild(parent, childIndex);
                parent.children[childIndex - 1] = merged;
                childIndex--;
            } else {
                Node merged = merge(child, parent.keys[childIndex],
                        parent.children[childIndex + 1]);
                removeKey(parent, childIndex);
                removeChild(parent, childIndex + 1);
                parent.children[childIndex] = merged;
            }
        }

        parent.children[childIndex] = delete(parent.children[childIndex], item, found);
        return parent.freeze();
    }

    private void borrowFromPrevious(Work parent, int childIndex) {
        Work child = new Work(parent.children[childIndex]);
        Work sibling = new Work(parent.children[childIndex - 1]);

        child.ensureKeys(child.count + 1);
        System.arraycopy(child.keys, 0, child.keys, 1, child.count);
        child.keys[0] = parent.keys[childIndex - 1];
        child.count++;

        parent.keys[childIndex - 1] = sibling.keys[sibling.count - 1];
        sibling.count--;

        if (child.children != null) {
            child.ensureChildren(child.count + 1);
            sibling.ensureChildren(sibling.count + 1);
            System.arraycopy(child.children, 0, child.children, 1, child.count);
            child.children[0] = sibling.children[sibling.count + 1];
        }

        parent.children[childIndex] = child.freeze();
        parent.children[childIndex - 1] = sibling.freeze();
    }

    private void borrowFromNext(Work parent, int childIndex) {
        Work child = new Work(parent.children[childIndex]);
        Work sibling = new Work(parent.children[childIndex + 1]);

        child.ensureKeys(child.count + 1);
        child.keys[child.count] = parent.keys[childIndex];
        parent.keys[childIndex] = sibling.keys[0];
        child.count++;

        System.arraycopy(sibling.keys, 1, sibling.keys, 0, sibling.count - 1);
        sibling.count--;

        if (child.children != null) {
            child.ensureChildren(child.count + 1);
            child.children[child.count] = sibling.children[0];
            System.arraycopy(sibling.children, 1, sibling.children, 0,
                    sibling.count);
        }

        parent.children[childIndex] = child.freeze();
        parent.children[childIndex + 1] = sibling.freeze();
    }

    private Node merge(Node left, Object separator, Node right) {
        Work merged = new Work(left);
        merged.ensureKeys(left.keyCount() + right.keyCount() + 1);
        merged.keys[merged.count++] = separator;
        System.arraycopy(right.keys, 0, merged.keys, merged.count, right.keyCount());
        merged.count += right.keyCount();

        if (!left.isLeaf()) {
            merged.ensureChildren(merged.count + 1);
            System.arraycopy(right.children, 0, merged.children,
                    left.keyCount() + 1, right.keyCount() + 1);
        }
        return merged.freeze();
    }

    private void removeKey(Work node, int index) {
        System.arraycopy(node.keys, index + 1, node.keys, index,
                node.count - index - 1);
        node.count--;
    }

    private void removeChild(Work node, int index) {
        System.arraycopy(node.children, index + 1, node.children, index,
                node.count - index);
    }

    private Object minimumKey(Node node) {
        while (!node.isLeaf()) {
            node = node.children[0];
        }
        return node.keys[0];
    }

    private Object maximumKey(Node node) {
        while (!node.isLeaf()) {
            node = node.children[node.keyCount()];
        }
        return node.keys[node.keyCount() - 1];
    }

    private void copyInOrder(Node node, Object[] output, int[] position) {
        if (node == null) {
            return;
        }
        for (int i = 0; i < node.keyCount(); i++) {
            if (!node.isLeaf()) {
                copyInOrder(node.children[i], output, position);
            }
            output[position[0]++] = node.keys[i];
        }
        if (!node.isLeaf()) {
            copyInOrder(node.children[node.keyCount()], output, position);
        }
    }

    @SuppressWarnings("unchecked")
    private T element(Object value) {
        return (T) value;
    }
}

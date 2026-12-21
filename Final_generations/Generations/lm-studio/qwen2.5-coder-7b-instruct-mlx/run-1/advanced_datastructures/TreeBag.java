import java.util.NoSuchElementException;

interface Order<T> {
    int compare(T left, T right);
}

@Node.ThreadSafe
class Node<T> {
    @interface ThreadSafe {}

    final T item;
    int count;
    Node<T> left, right;
    boolean color;

    Node(T item) {
        this.item = item;
        this.count = 1;
        this.left = nil();
        this.right = nil();
        this.color = true; // true for black
    }

    static <T> Node<T> nil() {
        return new Node<>(null) {{
            color = false; // false for null leaf
        }};
    }

    boolean isNil() {
        return item == null;
    }
}

@Snapshot.ThreadSafe
class Snapshot<T> {
    @interface ThreadSafe {}

    private final int size, distinctSize;
    private final Node<T> root;

    Snapshot(int size, int distinctSize, Node<T> root) {
        this.size = size;
        this.distinctSize = distinctSize;
        this.root = root;
    }

    int size() {
        return size;
    }

    int distinctSize() {
        return distinctSize;
    }

    int count(T item) {
        Node<T> node = root;
        while (!node.isNil()) {
            int cmp = cmp(item, node.item);
            if (cmp < 0) node = node.left;
            else if (cmp > 0) node = node.right;
            else return node.count;
        }
        return 0;
    }

    T get(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
        Node<T> node = root;
        while (!node.isNil()) {
            int leftCount = !node.left.isNil() ? node.left.count : 0;
            if (index < leftCount) node = node.left;
            else if (index == leftCount) return node.item;
            else {
                index -= leftCount + 1;
                node = node.right;
            }
        }
        throw new NoSuchElementException();
    }

    int rank(T item) {
        Node<T> node = root;
        int rank = 0;
        while (!node.isNil()) {
            int cmp = cmp(item, node.item);
            if (cmp < 0) node = node.left;
            else {
                rank += !node.left.isNil() ? node.left.count : 0;
                if (cmp > 0) rank += 1;
                node = node.right;
            }
        }
        return rank;
    }

    private int cmp(T a, T b) {
        // This method should be implemented according to the Order<T> instance
        throw new UnsupportedOperationException("Order interface not implemented");
    }
}

@TreeBag.ThreadSafe
class TreeBag<T> {
    @interface ThreadSafe {}

    private final Order<T> order;
    private Node<T> root = Node.nil();
    private int size, distinctSize;

    TreeBag(Order<T> order) {
        if (order == null) throw new NullPointerException("Order cannot be null");
        this.order = order;
    }

    synchronized void add(T item) {
        if (item == null) throw new NullPointerException("Item cannot be null");
        root = add(root, item);
        distinctSize += (root.count == 1) ? 1 : 0;
        if ((Integer.MAX_VALUE - root.count) < size) throw new IllegalStateException("Size overflow");
    }

    private Node<T> add(Node<T> node, T item) {
        if (node.isNil()) return new Node<>(item);
        int cmp = order.compare(item, node.item);
        if (cmp < 0) node.left = add(node.left, item);
        else if (cmp > 0) node.right = add(node.right, item);
        return balance(node);
    }

    private Node<T> balance(Node<T> node) {
        if (isRed(node.right) && !isRed(node.left)) node = rotateLeft(node);
        if (isRed(node.left) && isRed(node.left.left)) node = rotateRight(node);
        if (isRed(node.left) && isRed(node.right)) {
            node.color = false;
            node.left.color = true;
            node.right.color = true;
        }
        return node;
    }

    synchronized boolean remove(T item) {
        if (item == null) throw new NullPointerException("Item cannot be null");
        boolean result = remove(root, item);
        if (result) distinctSize -= (root.count == 0) ? 1 : 0;
        return result;
    }

    private boolean remove(Node<T> node, T item) {
        if (node.isNil()) return false;
        int cmp = order.compare(item, node.item);
        if (cmp < 0) return remove(node.left, item);
        else if (cmp > 0) return remove(node.right, item);
        node.count -= 1;
        if (node.count == 0) return true;
        return false;
    }

    synchronized int count(T item) {
        if (item == null) throw new NullPointerException("Item cannot be null");
        Node<T> node = root;
        while (!node.isNil()) {
            int cmp = order.compare(item, node.item);
            if (cmp < 0) node = node.left;
            else if (cmp > 0) node = node.right;
            else return node.count;
        }
        return 0;
    }

    synchronized int size() {
        return size;
    }

    synchronized int distinctSize() {
        return distinctSize;
    }

    synchronized T get(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
        Node<T> node = root;
        while (!node.isNil()) {
            int leftCount = !node.left.isNil() ? node.left.count : 0;
            if (index < leftCount) node = node.left;
            else if (index == leftCount) return node.item;
            else {
                index -= leftCount + 1;
                node = node.right;
            }
        }
        throw new NoSuchElementException();
    }

    synchronized int rank(T item) {
        Node<T> node = root;
        int rank = 0;
        while (!node.isNil()) {
            int cmp = order.compare(item, node.item);
            if (cmp < 0) node = node.left;
            else {
                rank += !node.left.isNil() ? node.left.count : 0;
                if (cmp > 0) rank += 1;
                node = node.right;
            }
        }
        return rank;
    }

    private boolean isRed(Node<T> node) {
        return !node.isNil() && !node.color;
    }

    private Node<T> rotateLeft(Node<T> node) {
        Node<T> x = node.right;
        node.right = x.left;
        x.left = node;
        x.color = node.color;
        node.color = false;
        return x;
    }

    private Node<T> rotateRight(Node<T> node) {
        Node<T> x = node.left;
        node.left = x.right;
        x.right = node;
        x.color = node.color;
        node.color = false;
        return x;
    }

    synchronized Snapshot<T> snapshot() {
        return new Snapshot<>(size, distinctSize, root);
    }
}

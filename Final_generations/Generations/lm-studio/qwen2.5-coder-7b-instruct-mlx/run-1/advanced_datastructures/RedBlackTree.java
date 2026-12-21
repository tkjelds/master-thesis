
interface Order<T> {
    int compare(T left, T right);
}

@RedBlackTree.ThreadSafe
public class RedBlackTree<T> {
    @interface ThreadSafe {}

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private Node<T> root;
    private Order<T> order;
    private int size;

    public RedBlackTree(Order<T> order) {
        if (order == null) throw new NullPointerException();
        this.order = order;
    }

    private static class Node<T> {
        T item;
        boolean color;
        Node<T> left, right, parent;

        Node(T item) {
            this.item = item;
            color = RED;
            left = null;
            right = null;
            parent = null;
        }
    }

    private boolean isRed(Node<T> x) {
        return x != null && x.color == RED;
    }

    private void flipColors(Node<T> h) {
        h.color = !h.color;
        h.left.color = !h.left.color;
        h.right.color = !h.right.color;
    }

    private Node<T> rotateLeft(Node<T> h) {
        if (h == null || h.right == null) return null;
        Node<T> x = h.right;
        h.right = x.left;
        if (x.left != null) x.left.parent = h;
        x.parent = h.parent;
        if (h.parent == null) root = x;
        else if (h == h.parent.left) h.parent.left = x;
        else h.parent.right = x;
        x.left = h;
        h.parent = x;
        h.color = RED;
        x.color = BLACK;
        return x;
    }

    private Node<T> rotateRight(Node<T> h) {
        if (h == null || h.left == null) return null;
        Node<T> x = h.left;
        h.left = x.right;
        if (x.right != null) x.right.parent = h;
        x.parent = h.parent;
        if (h.parent == null) root = x;
        else if (h == h.parent.right) h.parent.right = x;
        else h.parent.left = x;
        x.right = h;
        h.parent = x;
        h.color = RED;
        x.color = BLACK;
        return x;
    }

    public boolean add(T item) {
        if (item == null) throw new NullPointerException();
        synchronized (this) {
            root = add(root, item);
            root.color = BLACK;
            size++;
            return true;
        }
    }

    private Node<T> add(Node<T> h, T item) {
        if (h == null) return new Node<>(item);
        int cmp = order.compare(item, h.item);
        if (cmp < 0) h.left = add(h.left, item);
        else if (cmp > 0) h.right = add(h.right, item);
        else return h; // Duplicate item

        if (isRed(h.right) && !isRed(h.left)) h = rotateLeft(h);
        if (isRed(h.left) && isRed(h.left.left)) h = rotateRight(h);
        if (isRed(h.left) && isRed(h.right)) flipColors(h);

        return h;
    }

    public boolean remove(T item) {
        if (item == null) throw new NullPointerException();
        synchronized (this) {
            root = remove(root, item);
            if (root != null) root.color = BLACK;
            size--;
            return true;
        }
    }

    private Node<T> remove(Node<T> h, T item) {
        if (h == null) return null;
        int cmp = order.compare(item, h.item);
        if (cmp < 0) h.left = remove(h.left, item);
        else if (cmp > 0) h.right = remove(h.right, item);
        else {
            if (h.left == null) return h.right;
            if (h.right == null) return h.left;
            Node<T> x = min(h.right);
            h.item = x.item;
            h.right = deleteMin(h.right);
        }

        if (h == null) return null;
        if (!isRed(h.left) && !isRed(h.right)) h = moveRedLeft(h);
        if (cmp < 0) {
            h.left = remove(h.left, item);
        } else {
            h.right = remove(h.right, item);
        }
        return balance(h);
    }

    private Node<T> min(Node<T> h) {
        if (h.left == null) return h;
        else return min(h.left);
    }

    private Node<T> deleteMin(Node<T> h) {
        if (h.left == null) return null;
        if (!isRed(h.left) && !isRed(h.left.left)) h = moveRedLeft(h);
        h.left = deleteMin(h.left);
        return balance(h);
    }

    private Node<T> moveRedLeft(Node<T> h) {
        assert (h != null);
        assert (!isRed(h) && !isRed(h.left));
        if (isRed(h.right)) h = rotateLeft(h);
        if (h.left != null && isRed(h.left.left)) {
            h = rotateRight(h);
        }
        return h;
    }

    private Node<T> balance(Node<T> h) {
        assert (h != null);
        if (isRed(h.right)) h = rotateLeft(h);
        if (h.left != null && isRed(h.left) && isRed(h.left.left)) h = rotateRight(h);
        if (isRed(h.left) && isRed(h.right)) flipColors(h);
        return h;
    }

    public boolean contains(T item) {
        if (item == null) throw new NullPointerException();
        synchronized (this) {
            return find(root, item);
        }
    }

    private boolean find(Node<T> h, T item) {
        if (h == null) return false;
        int cmp = order.compare(item, h.item);
        if (cmp < 0) return find(h.left, item);
        else if (cmp > 0) return find(h.right, item);
        else return true;
    }

    public T first() {
        synchronized (this) {
            if (root == null) throw new IllegalStateException();
            Node<T> x = root;
            while (x.left != null) x = x.left;
            return x.item;
        }
    }

    public T last() {
        synchronized (this) {
            if (root == null) throw new IllegalStateException();
            Node<T> x = root;
            while (x.right != null) x = x.right;
            return x.item;
        }
    }

    public int size() {
        synchronized (this) {
            return size;
        }
    }

    public Object[] snapshot() {
        synchronized (this) {
            return toArray(root);
        }
    }

    private Object[] toArray(Node<T> h) {
        if (h == null) return new Object[0];
        Object[] left = toArray(h.left);
        Object[] right = toArray(h.right);
        Object[] middle = new Object[]{h.item};
        return concatenate(concatenate(left, middle), right);
    }

    private Object[] concatenate(Object[] a, Object[] b) {
        Object[] res = new Object[a.length + b.length];
        System.arraycopy(a, 0, res, 0, a.length);
        System.arraycopy(b, 0, res, a.length, b.length);
        return res;
    }
}

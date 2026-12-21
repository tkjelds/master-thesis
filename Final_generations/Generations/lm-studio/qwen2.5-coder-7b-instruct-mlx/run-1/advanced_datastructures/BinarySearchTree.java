import java.util.concurrent.atomic.AtomicReference;

@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}

    private static class Node<T> {
        T item;
        AtomicReference<Node<T>> left, right;

        Node(T item) {
            this.item = item;
            left = new AtomicReference<>(null);
            right = new AtomicReference<>(null);
        }
    }

    private static class Order<T> {
        int compare(T left, T right);
    }

    private final Order<T> order;
    private AtomicReference<Node<T>> root = new AtomicReference<>(null);
    private volatile int size = 0;

    public BinarySearchTree(Order<T> order) {
        if (order == null) throw new NullPointerException();
        this.order = order;
    }

    public boolean add(T item) {
        if (item == null) throw new NullPointerException();
        while (true) {
            Node<T> current = root.get();
            if (current == null) {
                Node<T> newNode = new Node<>(item);
                if (root.compareAndSet(null, newNode)) {
                    size++;
                    return true;
                }
            } else {
                int cmp = order.compare(item, current.item);
                if (cmp < 0) {
                    Node<T> left = current.left.get();
                    if (left == null && current.left.compareAndSet(null, new Node<>(item))) {
                        size++;
                        return true;
                    }
                } else if (cmp > 0) {
                    Node<T> right = current.right.get();
                    if (right == null && current.right.compareAndSet(null, new Node<>(item))) {
                        size++;
                        return true;
                    }
                } else {
                    return false; // Element already exists
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) throw new NullPointerException();
        while (true) {
            Node<T> current = root.get();
            if (current == null) return false;
            int cmp = order.compare(item, current.item);
            if (cmp < 0) {
                Node<T> left = current.left.get();
                if (left != null && order.compare(item, left.item) == 0) {
                    if (current.left.compareAndSet(left, null)) {
                        size--;
                        return true;
                    }
                } else if (left != null) {
                    current = left;
                }
            } else if (cmp > 0) {
                Node<T> right = current.right.get();
                if (right != null && order.compare(item, right.item) == 0) {
                    if (current.right.compareAndSet(right, null)) {
                        size--;
                        return true;
                    }
                } else if (right != null) {
                    current = right;
                }
            } else {
                Node<T> replaceWith = null;
                if (current.left.get() == null) {
                    replaceWith = current.right.get();
                } else if (current.right.get() == null) {
                    replaceWith = current.left.get();
                } else {
                    Node<T> successor = current.right.get();
                    while (successor.left.get() != null) {
                        successor = successor.left.get();
                    }
                    int succValue = order.compare(item, successor.item);
                    if (succValue != 0) {
                        return false; // Element not found
                    }
                    if (successor.right.compareAndSet(successor, null)) {
                        successor.left.compareAndSet(current.left.get(), null);
                        successor.right.compareAndSet(current.right.get(), null);
                        replaceWith = successor;
                    }
                }
                if (current == root.get() && current.left.compareAndSet(current, replaceWith)) {
                    size--;
                    return true;
                } else if (order.compare(item, current.item) < 0) {
                    Node<T> parent = root.get();
                    while (parent.left.compareAndSet(current, replaceWith)) {
                        current = parent;
                        parent = root.get();
                    }
                } else {
                    Node<T> parent = root.get();
                    while (parent.right.compareAndSet(current, replaceWith)) {
                        current = parent;
                        parent = root.get();
                    }
                }
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) throw new NullPointerException();
        Node<T> current = root.get();
        while (current != null) {
            int cmp = order.compare(item, current.item);
            if (cmp < 0) {
                current = current.left.get();
            } else if (cmp > 0) {
                current = current.right.get();
            } else {
                return true;
            }
        }
        return false;
    }

    public T first() {
        Node<T> current = root.get();
        if (current == null) throw new IllegalStateException();
        while (current.left.get() != null) {
            current = current.left.get();
        }
        return current.item;
    }

    public T last() {
        Node<T> current = root.get();
        if (current == null) throw new IllegalStateException();
        while (current.right.get() != null) {
            current = current.right.get();
        }
        return current.item;
    }

    public int size() {
        return size;
    }

    @SuppressWarnings("unchecked")
    public Object[] snapshot() {
        Node<T> current = root.get();
        Object[] result = new Object[size()];
        int index = 0;
        while (current != null) {
            if (current.left.get() == null) {
                result[index++] = current.item;
                current = current.right.get();
            } else {
                Node<T> pre = current.left.get();
                while (pre.right.get() != null && pre.right.get() != current) {
                    pre = pre.right.get();
                }
                if (pre.right.get() == null) {
                    pre.right.compareAndSet(null, current);
                    current = current.left.get();
                } else {
                    pre.right.compareAndSet(current, null);
                    result[index++] = current.item;
                    current = current.right.get();
                }
            }
        }
        return result;
    }
}

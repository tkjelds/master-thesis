import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

interface Order<T> {
    int compare(T left, T right);
}

@Node.ThreadSafe
class Node<T> {
    @interface ThreadSafe {}

    T item;
    boolean color; // Black false, Red true
    Node<T> left, right, parent;

    Node(T item) {
        this.item = item;
        color = true; // New nodes are red
    }
}

@RedBlackTree.ThreadSafe
public class RedBlackTree<T> {
    @interface ThreadSafe {}

    private final Order<T> order;
    private Node<T> root;
    private int size;
    private final Lock lock = new ReentrantLock();
    private final Condition condition = lock.newCondition();

    public RedBlackTree(Order<T> order) {
        this.order = order;
    }

    private void addFixup(Node<T> z) {
        while (z.parent != null && z.parent.color) {
            if (z.parent == z.parent.parent.left) {
                Node<T> y = z.parent.parent.right;
                if (y != null && y.color) {
                    y.color = false;
                    z.parent.color = false;
                    z.parent.parent.color = true;
                    z = z.parent.parent;
                } else {
                    if (z == z.parent.right) {
                        z = z.parent;
                        leftRotate(z);
                    }
                    z.parent.color = false;
                    z.parent.parent.color = true;
                    rightRotate(z.parent.parent);
                }
            } else {
                Node<T> y = z.parent.parent.left;
                if (y != null && y.color) {
                    y.color = false;
                    z.parent.color = false;
                    z.parent.parent.color = true;
                    z = z.parent.parent;
                } else {
                    if (z == z.parent.left) {
                        z = z.parent;
                        rightRotate(z);
                    }
                    z.parent.color = false;
                    z.parent.parent.color = true;
                    leftRotate(z.parent.parent);
                }
            }
        }
        root.color = false;
    }

    private void removeFixup(Node<T> x) {
        while (x != root && !x.color) {
            if (x == x.parent.left) {
                Node<T> w = x.parent.right;
                if (w.color) {
                    w.color = false;
                    x.parent.color = true;
                    leftRotate(x.parent);
                    w = x.parent.right;
                }
                if (!w.left.color && !w.right.color) {
                    w.color = true;
                    x = x.parent;
                } else {
                    if (!w.right.color) {
                        w.left.color = false;
                        w.color = true;
                        rightRotate(w);
                        w = x.parent.right;
                    }
                    w.color = x.parent.color;
                    x.parent.color = false;
                    w.right.color = false;
                    leftRotate(x.parent);
                    x = root;
                }
            } else {
                Node<T> w = x.parent.left;
                if (w.color) {
                    w.color = false;
                    x.parent.color = true;
                    rightRotate(x.parent);
                    w = x.parent.left;
                }
                if (!w.right.color && !w.left.color) {
                    w.color = true;
                    x = x.parent;
                } else {
                    if (!w.left.color) {
                        w.right.color = false;
                        w.color = true;
                        leftRotate(w);
                        w = x.parent.left;
                    }
                    w.color = x.parent.color;
                    x.parent.color = false;
                    w.left.color = false;
                    rightRotate(x.parent);
                    x = root;
                }
            }
        }
        x.color = false;
    }

    private void leftRotate(Node<T> x) {
        Node<T> y = x.right;
        x.right = y.left;
        if (y.left != null) {
            y.left.parent = x;
        }
        y.parent = x.parent;
        if (x.parent == null) {
            root = y;
        } else if (x == x.parent.left) {
            x.parent.left = y;
        } else {
            x.parent.right = y;
        }
        y.left = x;
        x.parent = y;
    }

    private void rightRotate(Node<T> y) {
        Node<T> x = y.left;
        y.left = x.right;
        if (x.right != null) {
            x.right.parent = y;
        }
        x.parent = y.parent;
        if (y.parent == null) {
            root = x;
        } else if (y == y.parent.right) {
            y.parent.right = x;
        } else {
            y.parent.left = x;
        }
        x.right = y;
        y.parent = x;
    }

    public boolean add(T item) {
        lock.lock();
        try {
            if (item == null) throw new NullPointerException();
            Node<T> z = new Node<>(item);
            Node<T> y = null;
            Node<T> x = root;

            while (x != null) {
                y = x;
                if (order.compare(z.item, x.item) < 0) {
                    x = x.left;
                } else if (order.compare(z.item, x.item) > 0) {
                    x = x.right;
                } else {
                    lock.unlock();
                    return false;
                }
            }

            z.parent = y;
            if (y == null) {
                root = z;
            } else if (order.compare(z.item, y.item) < 0) {
                y.left = z;
            } else {
                y.right = z;
            }

            z.left = null;
            z.right = null;
            z.color = true;

            addFixup(z);
            size++;
            return true;
        } finally {
            lock.unlock();
        }
    }

    public boolean remove(T item) {
        lock.lock();
        try {
            if (item == null) throw new NullPointerException();
            Node<T> z = find(item);
            if (z == null) return false;

            Node<T> y = z;
            boolean yOriginalColor = y.color;

            if (z.left == null) {
                Node<T> x = z.right;
                transplant(z, z.right);
            } else if (z.right == null) {
                Node<T> x = z.left;
                transplant(z, z.left);
            } else {
                y = minNode(z.right);
                yOriginalColor = y.color;
                x = y.right;
                if (y.parent == z) {
                    x.parent = y;
                } else {
                    transplant(y, y.right);
                    y.right = z.right;
                    y.right.parent = y;
                }
                transplant(z, y);
                y.left = z.left;
                y.left.parent = y;
                y.color = z.color;
            }

            if (yOriginalColor) removeFixup(x);
            size--;
            return true;
        } finally {
            lock.unlock();
        }
    }

    private Node<T> find(T item) {
        Node<T> current = root;
        while (current != null) {
            int cmp = order.compare(item, current.item);
            if (cmp < 0) {
                current = current.left;
            } else if (cmp > 0) {
                current = current.right;
            } else {
                return current;
            }
        }
        return null;
    }

    private Node<T> minNode(Node<T> node) {
        while (node.left != null) {
            node = node.left;
        }
        return node;
    }

    private void transplant(Node<T> u, Node<T> v) {
        if (u.parent == null) {
            root = v;
        } else if (u == u.parent.left) {
            u.parent.left = v;
        } else {
            u.parent.right = v;
        }
        if (v != null) {
            v.parent = u.parent;
        }
    }

    public boolean contains(T item) {
        lock.lock();
        try {
            return find(item) != null;
        } finally {
            lock.unlock();
        }
    }

    public T first() {
        lock.lock();
        try {
            if (root == null) throw new IllegalStateException();
            return minNode(root).item;
        } finally {
            lock.unlock();
        }
    }

    public T last() {
        lock.lock();
        try {
            if (root == null) throw new IllegalStateException();
            Node<T> current = root;
            while (current.right != null) {
                current = current.right;
            }
            return current.item;
        } finally {
            lock.unlock();
        }
    }

    public int size() {
        return size;
    }

    @SuppressWarnings("unchecked")
    public Object[] snapshot() {
        lock.lock();
        try {
            T[] result = (T[]) new Object[size];
            int index = 0;
            inOrderTraversal(root, result, index);
            return result;
        } finally {
            lock.unlock();
        }
    }

    private int inOrderTraversal(Node<T> node, T[] result, int index) {
        if (node != null) {
            index = inOrderTraversal(node.left, result, index);
            result[index++] = node.item;
            index = inOrderTraversal(node.right, result, index);
        }
        return index;
    }
}

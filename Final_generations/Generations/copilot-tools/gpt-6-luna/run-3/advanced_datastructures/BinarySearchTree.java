interface Order<T> {
    int compare(T left, T right);
}

@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        E element;
        Node<E> left;
        Node<E> right;

        Node(E element) {
            this.element = element;
        }
    }

    private final Order<T> order;
    private final Node<T> anchor = new Node<T>(null);
    private final Object gate = new Object();
    private final Object sizeLock = new Object();

    private int activeShared;
    private int waitingWriters;
    private boolean exclusive;
    private int elementCount;

    public BinarySearchTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        enterShared();
        try {
            synchronized (anchor) {
                if (anchor.left == null) {
                    synchronized (sizeLock) {
                        anchor.left = new Node<T>(item);
                        elementCount++;
                    }
                    return true;
                }
                return insert(anchor.left, item);
            }
        } finally {
            leaveShared();
        }
    }

    private boolean insert(Node<T> node, T item) {
        synchronized (node) {
            int comparison = order.compare(item, node.element);
            if (comparison == 0) {
                return false;
            }

            if (comparison < 0) {
                if (node.left == null) {
                    synchronized (sizeLock) {
                        node.left = new Node<T>(item);
                        elementCount++;
                    }
                    return true;
                }
                return insert(node.left, item);
            }

            if (node.right == null) {
                synchronized (sizeLock) {
                    node.right = new Node<T>(item);
                    elementCount++;
                }
                return true;
            }
            return insert(node.right, item);
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        enterExclusive();
        try {
            return removeAt(anchor, true, item);
        } finally {
            leaveExclusive();
        }
    }

    private boolean removeAt(Node<T> parent, boolean leftChild, T item) {
        synchronized (parent) {
            Node<T> target = leftChild ? parent.left : parent.right;
            if (target == null) {
                return false;
            }

            int comparison = order.compare(item, target.element);
            if (comparison < 0) {
                return removeAt(target, true, item);
            }
            if (comparison > 0) {
                return removeAt(target, false, item);
            }

            synchronized (target) {
                synchronized (sizeLock) {
                    if (target.left == null) {
                        setChild(parent, leftChild, target.right);
                    } else if (target.right == null) {
                        setChild(parent, leftChild, target.left);
                    } else {
                        Node<T> successorParent = target;
                        Node<T> successor = target.right;
                        while (successor.left != null) {
                            successorParent = successor;
                            successor = successor.left;
                        }

                        target.element = successor.element;
                        if (successorParent == target) {
                            target.right = successor.right;
                        } else {
                            successorParent.left = successor.right;
                        }
                    }
                    elementCount--;
                }
            }
            return true;
        }
    }

    private void setChild(Node<T> parent, boolean leftChild, Node<T> child) {
        if (leftChild) {
            parent.left = child;
        } else {
            parent.right = child;
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        enterShared();
        try {
            synchronized (anchor) {
                return anchor.left != null && containsFrom(anchor.left, item);
            }
        } finally {
            leaveShared();
        }
    }

    private boolean containsFrom(Node<T> node, T item) {
        synchronized (node) {
            int comparison = order.compare(item, node.element);
            if (comparison == 0) {
                return true;
            }
            Node<T> child = comparison < 0 ? node.left : node.right;
            return child != null && containsFrom(child, item);
        }
    }

    public T first() {
        enterShared();
        try {
            synchronized (anchor) {
                if (anchor.left == null) {
                    throw new IllegalStateException("Tree is empty");
                }
                return extremum(anchor.left, true);
            }
        } finally {
            leaveShared();
        }
    }

    public T last() {
        enterShared();
        try {
            synchronized (anchor) {
                if (anchor.left == null) {
                    throw new IllegalStateException("Tree is empty");
                }
                return extremum(anchor.left, false);
            }
        } finally {
            leaveShared();
        }
    }

    private T extremum(Node<T> node, boolean smallest) {
        synchronized (node) {
            Node<T> next = smallest ? node.left : node.right;
            return next == null ? node.element : extremum(next, smallest);
        }
    }

    public int size() {
        enterShared();
        try {
            synchronized (sizeLock) {
                return elementCount;
            }
        } finally {
            leaveShared();
        }
    }

    public Object[] snapshot() {
        enterExclusive();
        try {
            int count;
            synchronized (sizeLock) {
                count = elementCount;
            }
            Object[] result = new Object[count];
            int[] index = new int[] { 0 };
            copyInOrder(anchor.left, result, index);
            return result;
        } finally {
            leaveExclusive();
        }
    }

    private void copyInOrder(Node<T> node, Object[] result, int[] index) {
        if (node == null) {
            return;
        }
        copyInOrder(node.left, result, index);
        result[index[0]++] = node.element;
        copyInOrder(node.right, result, index);
    }

    private void enterShared() {
        boolean interrupted = false;
        synchronized (gate) {
            while (exclusive || waitingWriters > 0) {
                try {
                    gate.wait();
                } catch (InterruptedException exception) {
                    interrupted = true;
                }
            }
            activeShared++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveShared() {
        synchronized (gate) {
            activeShared--;
            if (activeShared == 0) {
                gate.notifyAll();
            }
        }
    }

    private void enterExclusive() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            try {
                while (exclusive || activeShared > 0) {
                    try {
                        gate.wait();
                    } catch (InterruptedException exception) {
                        interrupted = true;
                    }
                }
                exclusive = true;
            } finally {
                waitingWriters--;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveExclusive() {
        synchronized (gate) {
            exclusive = false;
            gate.notifyAll();
        }
    }
}

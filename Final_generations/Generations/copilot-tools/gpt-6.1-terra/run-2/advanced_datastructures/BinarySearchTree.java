interface Order<T> {
    int compare(T left, T right);
}

@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        E item;
        Node<E> left;
        Node<E> right;
        private boolean locked;

        Node(E item) {
            this.item = item;
        }

        void lock() {
            boolean interrupted = false;
            synchronized (this) {
                while (locked) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                locked = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void unlock() {
            synchronized (this) {
                locked = false;
                notifyAll();
            }
        }
    }

    private final Order<T> order;
    private final Node<T> header = new Node<T>(null);
    private final Object countLock = new Object();
    private int count;

    // The gate excludes snapshots, but permits ordinary operations to overlap.
    private final Object gate = new Object();
    private int activeOperations;
    private int waitingSnapshots;
    private boolean snapshotActive;

    public BinarySearchTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    private void enterOperation() {
        boolean interrupted = false;
        synchronized (gate) {
            while (snapshotActive || waitingSnapshots != 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            activeOperations++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveOperation() {
        synchronized (gate) {
            activeOperations--;
            if (activeOperations == 0) {
                gate.notifyAll();
            }
        }
    }

    private void enterSnapshot() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingSnapshots++;
            while (snapshotActive || activeOperations != 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingSnapshots--;
            snapshotActive = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveSnapshot() {
        synchronized (gate) {
            snapshotActive = false;
            gate.notifyAll();
        }
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        enterOperation();
        try {
            Node<T> node = header;
            node.lock();
            try {
                if (node.left == null) {
                    Node<T> added = new Node<T>(item);
                    synchronized (countLock) {
                        node.left = added;
                        count++;
                    }
                    return true;
                }
                Node<T> next = node.left;
                next.lock();
                node.unlock();
                node = next;
                while (true) {
                    int comparison = order.compare(item, node.item);
                    if (comparison == 0) {
                        return false;
                    }
                    next = comparison < 0 ? node.left : node.right;
                    if (next == null) {
                        Node<T> added = new Node<T>(item);
                        synchronized (countLock) {
                            if (comparison < 0) {
                                node.left = added;
                            } else {
                                node.right = added;
                            }
                            count++;
                        }
                        return true;
                    }
                    next.lock();
                    node.unlock();
                    node = next;
                }
            } finally {
                node.unlock();
            }
        } finally {
            leaveOperation();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        enterOperation();
        try {
            Node<T> node = header;
            node.lock();
            try {
                Node<T> next = node.left;
                if (next == null) {
                    return false;
                }
                next.lock();
                node.unlock();
                node = next;
                while (true) {
                    int comparison = order.compare(item, node.item);
                    if (comparison == 0) {
                        return true;
                    }
                    next = comparison < 0 ? node.left : node.right;
                    if (next == null) {
                        return false;
                    }
                    next.lock();
                    node.unlock();
                    node = next;
                }
            } finally {
                node.unlock();
            }
        } finally {
            leaveOperation();
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        enterOperation();
        try {
            Node<T> parent = header;
            parent.lock();
            Node<T> node = null;
            try {
                node = parent.left;
                if (node == null) {
                    return false;
                }
                node.lock();
                while (true) {
                    int comparison = order.compare(item, node.item);
                    if (comparison == 0) {
                        break;
                    }
                    Node<T> next = comparison < 0 ? node.left : node.right;
                    if (next == null) {
                        return false;
                    }
                    next.lock();
                    parent.unlock();
                    parent = node;
                    node = next;
                }
                if (node.left == null || node.right == null) {
                    Node<T> child = node.left != null ? node.left : node.right;
                    synchronized (countLock) {
                        if (parent.left == node) {
                            parent.left = child;
                        } else {
                            parent.right = child;
                        }
                        count--;
                    }
                } else {
                    removeWithTwoChildren(node);
                }
                return true;
            } finally {
                if (node != null) {
                    node.unlock();
                }
                parent.unlock();
            }
        } finally {
            leaveOperation();
        }
    }

    private void removeWithTwoChildren(Node<T> node) {
        Node<T> successorParent = node;
        Node<T> successor = node.right;
        successor.lock();
        try {
            while (successor.left != null) {
                Node<T> next = successor.left;
                next.lock();
                if (successorParent != node) {
                    successorParent.unlock();
                }
                successorParent = successor;
                successor = next;
            }
            synchronized (countLock) {
                node.item = successor.item;
                if (successorParent == node) {
                    node.right = successor.right;
                } else {
                    successorParent.left = successor.right;
                }
                count--;
            }
        } finally {
            successor.unlock();
            if (successorParent != node) {
                successorParent.unlock();
            }
        }
    }

    public T first() {
        return extreme(true);
    }

    public T last() {
        return extreme(false);
    }

    private T extreme(boolean first) {
        enterOperation();
        try {
            Node<T> node = header;
            node.lock();
            try {
                Node<T> next = node.left;
                if (next == null) {
                    throw new IllegalStateException();
                }
                next.lock();
                node.unlock();
                node = next;
                while (true) {
                    next = first ? node.left : node.right;
                    if (next == null) {
                        return node.item;
                    }
                    next.lock();
                    node.unlock();
                    node = next;
                }
            } finally {
                node.unlock();
            }
        } finally {
            leaveOperation();
        }
    }

    public int size() {
        enterOperation();
        try {
            synchronized (countLock) {
                return count;
            }
        } finally {
            leaveOperation();
        }
    }

    public Object[] snapshot() {
        enterSnapshot();
        try {
            Object[] result = new Object[count];
            Node<?>[] stack = new Node<?>[count];
            int depth = 0;
            int index = 0;
            Node<?> node = header.left;
            while (node != null || depth != 0) {
                while (node != null) {
                    stack[depth++] = node;
                    node = node.left;
                }
                node = stack[--depth];
                result[index++] = node.item;
                node = node.right;
            }
            return result;
        } finally {
            leaveSnapshot();
        }
    }
}

interface Order<T> {
    int compare(T left, T right);
}

@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}

    private static final class Mutex {
        private boolean held;

        void acquire() {
            boolean interrupted = false;
            synchronized (this) {
                while (held) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                held = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void release() {
            synchronized (this) {
                held = false;
                notifyAll();
            }
        }
    }

    private static final class Node<E> {
        E item;
        Node<E> left;
        Node<E> right;
        final Mutex mutex = new Mutex();

        Node(E item) {
            this.item = item;
        }
    }

    private final Order<T> order;
    private final Node<T> anchor = new Node<T>(null);
    private final Object countLock = new Object();
    private int count;

    private final Object gate = new Object();
    private int active;
    private int waitingSnapshots;
    private boolean snapshotActive;

    public BinarySearchTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    private void enter() {
        boolean interrupted = false;
        synchronized (gate) {
            while (snapshotActive || waitingSnapshots != 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            active++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leave() {
        synchronized (gate) {
            active--;
            if (active == 0) {
                gate.notifyAll();
            }
        }
    }

    private void enterSnapshot() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingSnapshots++;
            while (snapshotActive || active != 0) {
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

    private boolean findOrAdd(T item, boolean insert) {
        Node<T> current = anchor;
        current.mutex.acquire();
        try {
            for (;;) {
                int comparison = current == anchor ? -1 : order.compare(item, current.item);
                if (comparison == 0) {
                    return !insert;
                }
                Node<T> next = comparison < 0 ? current.left : current.right;
                if (next == null) {
                    if (!insert) {
                        return false;
                    }
                    Node<T> added = new Node<T>(item);
                    synchronized (countLock) {
                        if (comparison < 0) {
                            current.left = added;
                        } else {
                            current.right = added;
                        }
                        count++;
                    }
                    return true;
                }
                next.mutex.acquire();
                current.mutex.release();
                current = next;
            }
        } finally {
            current.mutex.release();
        }
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        enter();
        try {
            return findOrAdd(item, true);
        } finally {
            leave();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        enter();
        try {
            return findOrAdd(item, false);
        } finally {
            leave();
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        enter();
        try {
            Node<T> parent = anchor;
            parent.mutex.acquire();
            Node<T> current = null;
            try {
                current = parent.left;
                if (current == null) {
                    return false;
                }
                current.mutex.acquire();
                for (;;) {
                    int comparison = order.compare(item, current.item);
                    if (comparison == 0) {
                        if (current.left != null && current.right != null) {
                            removeWithTwoChildren(current);
                        } else {
                            Node<T> replacement =
                                    current.left != null ? current.left : current.right;
                            synchronized (countLock) {
                                if (parent.left == current) {
                                    parent.left = replacement;
                                } else {
                                    parent.right = replacement;
                                }
                                count--;
                            }
                        }
                        return true;
                    }
                    Node<T> next = comparison < 0 ? current.left : current.right;
                    if (next == null) {
                        return false;
                    }
                    next.mutex.acquire();
                    parent.mutex.release();
                    parent = current;
                    current = next;
                }
            } finally {
                if (current != null) {
                    current.mutex.release();
                }
                parent.mutex.release();
            }
        } finally {
            leave();
        }
    }

    private void removeWithTwoChildren(Node<T> target) {
        Node<T> parent = target;
        Node<T> successor = target.right;
        successor.mutex.acquire();
        try {
            while (successor.left != null) {
                Node<T> next = successor.left;
                next.mutex.acquire();
                if (parent != target) {
                    parent.mutex.release();
                }
                parent = successor;
                successor = next;
            }
            synchronized (countLock) {
                target.item = successor.item;
                if (parent == target) {
                    parent.right = successor.right;
                } else {
                    parent.left = successor.right;
                }
                count--;
            }
        } finally {
            successor.mutex.release();
            if (parent != target) {
                parent.mutex.release();
            }
        }
    }

    private T extremum(boolean smallest) {
        Node<T> current = anchor;
        current.mutex.acquire();
        try {
            Node<T> next = current.left;
            if (next == null) {
                throw new IllegalStateException();
            }
            next.mutex.acquire();
            current.mutex.release();
            current = next;
            for (;;) {
                next = smallest ? current.left : current.right;
                if (next == null) {
                    return current.item;
                }
                next.mutex.acquire();
                current.mutex.release();
                current = next;
            }
        } finally {
            current.mutex.release();
        }
    }

    public T first() {
        enter();
        try {
            return extremum(true);
        } finally {
            leave();
        }
    }

    public T last() {
        enter();
        try {
            return extremum(false);
        } finally {
            leave();
        }
    }

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public Object[] snapshot() {
        enterSnapshot();
        try {
            int length;
            synchronized (countLock) {
                length = count;
            }
            Object[] result = new Object[length];
            Node<?>[] stack = new Node<?>[length];
            int depth = 0;
            int index = 0;
            Node<?> current = anchor.left;
            while (current != null || depth != 0) {
                while (current != null) {
                    stack[depth++] = current;
                    current = current.left;
                }
                current = stack[--depth];
                result[index++] = current.item;
                current = current.right;
            }
            return result;
        } finally {
            leaveSnapshot();
        }
    }
}

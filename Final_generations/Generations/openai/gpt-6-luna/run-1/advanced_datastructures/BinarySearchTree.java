interface Order<T> {
    int compare(T left, T right);
}

@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final Lock lock = new Lock();
        E element;
        Node<E> left;
        Node<E> right;

        Node(E element) {
            this.element = element;
        }
    }

    private static final class Lock {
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

    private static final class OperationGate {
        private int activeOperations;
        private int waitingExclusive;
        private boolean exclusive;

        void enterShared() {
            boolean interrupted = false;
            synchronized (this) {
                while (exclusive || waitingExclusive != 0) {
                    try {
                        wait();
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

        void leaveShared() {
            synchronized (this) {
                activeOperations--;
                if (activeOperations == 0) {
                    notifyAll();
                }
            }
        }

        void enterExclusive() {
            boolean interrupted = false;
            synchronized (this) {
                waitingExclusive++;
                while (exclusive || activeOperations != 0) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                waitingExclusive--;
                exclusive = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void leaveExclusive() {
            synchronized (this) {
                exclusive = false;
                notifyAll();
            }
        }
    }

    private final Order<T> order;
    private final OperationGate operationGate = new OperationGate();
    private final Lock emptyRootLock = new Lock();
    private final Object countLock = new Object();

    private volatile Node<T> root;
    private int elementCount;

    public BinarySearchTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        operationGate.enterShared();
        try {
            for (;;) {
                Node<T> current = root;
                if (current == null) {
                    emptyRootLock.acquire();
                    if (root == null) {
                        root = new Node<T>(item);
                        incrementCount();
                        emptyRootLock.release();
                        return true;
                    }
                    emptyRootLock.release();
                    continue;
                }

                current.lock.acquire();
                if (root != current) {
                    current.lock.release();
                    continue;
                }

                for (;;) {
                    int comparison = order.compare(item, current.element);
                    if (comparison == 0) {
                        current.lock.release();
                        return false;
                    }

                    Node<T> next = comparison < 0 ? current.left : current.right;
                    if (next == null) {
                        if (comparison < 0) {
                            current.left = new Node<T>(item);
                        } else {
                            current.right = new Node<T>(item);
                        }
                        incrementCount();
                        current.lock.release();
                        return true;
                    }

                    next.lock.acquire();
                    current.lock.release();
                    current = next;
                }
            }
        } finally {
            operationGate.leaveShared();
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        operationGate.enterShared();
        try {
            for (;;) {
                Node<T> current = root;
                if (current == null) {
                    return false;
                }

                current.lock.acquire();
                if (root != current) {
                    current.lock.release();
                    continue;
                }

                Node<T> parent = null;
                boolean currentIsLeftChild = false;

                for (;;) {
                    int comparison = order.compare(item, current.element);
                    if (comparison == 0) {
                        break;
                    }

                    Node<T> next = comparison < 0 ? current.left : current.right;
                    if (next == null) {
                        current.lock.release();
                        if (parent != null) {
                            parent.lock.release();
                        }
                        return false;
                    }

                    next.lock.acquire();
                    if (parent != null) {
                        parent.lock.release();
                    }
                    parent = current;
                    currentIsLeftChild = comparison < 0;
                    current = next;
                }

                if (current.left == null || current.right == null) {
                    Node<T> replacement =
                            current.left != null ? current.left : current.right;

                    if (parent == null) {
                        root = replacement;
                    } else if (currentIsLeftChild) {
                        parent.left = replacement;
                    } else {
                        parent.right = replacement;
                    }

                    decrementCount();
                    current.lock.release();
                    if (parent != null) {
                        parent.lock.release();
                    }
                    return true;
                }

                // Find and unlink the in-order successor while retaining the
                // target lock, so no operation can observe an intermediate tree.
                Node<T> successorParent = current;
                Node<T> successor = current.right;
                successor.lock.acquire();

                while (successor.left != null) {
                    Node<T> next = successor.left;
                    next.lock.acquire();
                    if (successorParent != current) {
                        successorParent.lock.release();
                    }
                    successorParent = successor;
                    successor = next;
                }

                current.element = successor.element;
                if (successorParent == current) {
                    successorParent.right = successor.right;
                } else {
                    successorParent.left = successor.right;
                }

                decrementCount();
                successor.lock.release();
                if (successorParent != current) {
                    successorParent.lock.release();
                }
                current.lock.release();
                if (parent != null) {
                    parent.lock.release();
                }
                return true;
            }
        } finally {
            operationGate.leaveShared();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        operationGate.enterShared();
        try {
            Node<T> current = root;
            if (current == null) {
                return false;
            }

            current.lock.acquire();
            if (root != current) {
                current.lock.release();
                return contains(item);
            }

            for (;;) {
                int comparison = order.compare(item, current.element);
                if (comparison == 0) {
                    current.lock.release();
                    return true;
                }

                Node<T> next = comparison < 0 ? current.left : current.right;
                if (next == null) {
                    current.lock.release();
                    return false;
                }

                next.lock.acquire();
                current.lock.release();
                current = next;
            }
        } finally {
            operationGate.leaveShared();
        }
    }

    public T first() {
        operationGate.enterShared();
        try {
            Node<T> current = root;
            if (current == null) {
                throw new IllegalStateException();
            }

            current.lock.acquire();
            if (root != current) {
                current.lock.release();
                return first();
            }

            while (current.left != null) {
                Node<T> next = current.left;
                next.lock.acquire();
                current.lock.release();
                current = next;
            }

            T result = current.element;
            current.lock.release();
            return result;
        } finally {
            operationGate.leaveShared();
        }
    }

    public T last() {
        operationGate.enterShared();
        try {
            Node<T> current = root;
            if (current == null) {
                throw new IllegalStateException();
            }

            current.lock.acquire();
            if (root != current) {
                current.lock.release();
                return last();
            }

            while (current.right != null) {
                Node<T> next = current.right;
                next.lock.acquire();
                current.lock.release();
                current = next;
            }

            T result = current.element;
            current.lock.release();
            return result;
        } finally {
            operationGate.leaveShared();
        }
    }

    public int size() {
        operationGate.enterExclusive();
        try {
            return elementCount;
        } finally {
            operationGate.leaveExclusive();
        }
    }

    public Object[] snapshot() {
        operationGate.enterExclusive();
        try {
            Object[] result = new Object[elementCount];
            if (elementCount == 0) {
                return result;
            }

            Node<T>[] stack = new Node[elementCount];
            int stackSize = 0;
            int outputIndex = 0;
            Node<T> current = root;

            while (current != null || stackSize != 0) {
                while (current != null) {
                    stack[stackSize++] = current;
                    current = current.left;
                }

                current = stack[--stackSize];
                result[outputIndex++] = current.element;
                current = current.right;
            }

            return result;
        } finally {
            operationGate.leaveExclusive();
        }
    }

    private void incrementCount() {
        synchronized (countLock) {
            elementCount++;
        }
    }

    private void decrementCount() {
        synchronized (countLock) {
            elementCount--;
        }
    }
}

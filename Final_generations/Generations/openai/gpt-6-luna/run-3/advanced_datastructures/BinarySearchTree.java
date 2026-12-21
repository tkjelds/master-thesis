interface Order<T> {
    int compare(T left, T right);
}

@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}

    private static final class Mutex {
        private boolean held;
        private Thread owner;

        void lock() {
            boolean interrupted = false;
            Thread thread = Thread.currentThread();

            synchronized (this) {
                while (held) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                held = true;
                owner = thread;
            }

            if (interrupted) {
                thread.interrupt();
            }
        }

        void unlock() {
            synchronized (this) {
                if (!held || owner != Thread.currentThread()) {
                    throw new IllegalMonitorStateException();
                }
                held = false;
                owner = null;
                notifyAll();
            }
        }
    }

    private static final class Node<E> {
        E item;
        Node<E> left;
        Node<E> right;
        final Mutex lock = new Mutex();

        Node(E item) {
            this.item = item;
        }
    }

    private final Order<T> order;
    private final Mutex rootLock = new Mutex();
    private final Mutex countLock = new Mutex();
    private volatile Node<T> root;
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

        while (true) {
            Node<T> current = lockCurrentRoot();
            if (current == null) {
                if (installRootIfEmpty(item)) {
                    return true;
                }
                continue;
            }
            return addFromLockedRoot(current, item);
        }
    }

    private boolean installRootIfEmpty(T item) {
        countLock.lock();
        try {
            rootLock.lock();
            try {
                if (root != null) {
                    return false;
                }
                root = new Node<T>(item);
                elementCount++;
                return true;
            } finally {
                rootLock.unlock();
            }
        } finally {
            countLock.unlock();
        }
    }

    private boolean addFromLockedRoot(Node<T> current, T item) {
        Node<T> parent = null;
        try {
            while (true) {
                int comparison = order.compare(item, current.item);
                if (comparison == 0) {
                    return false;
                }

                boolean goLeft = comparison < 0;
                Node<T> child = goLeft ? current.left : current.right;
                if (child == null) {
                    countLock.lock();
                    try {
                        if (goLeft) {
                            current.left = new Node<T>(item);
                        } else {
                            current.right = new Node<T>(item);
                        }
                        elementCount++;
                    } finally {
                        countLock.unlock();
                    }
                    return true;
                }

                child.lock.lock();
                if (parent != null) {
                    parent.lock.unlock();
                }
                parent = current;
                current = child;
            }
        } finally {
            current.lock.unlock();
            if (parent != null) {
                parent.lock.unlock();
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        Node<T> current = lockCurrentRoot();
        if (current == null) {
            return false;
        }
        return removeFromLockedRoot(current, item);
    }

    private boolean removeFromLockedRoot(Node<T> current, T item) {
        Node<T> parent = null;
        try {
            while (true) {
                int comparison = order.compare(item, current.item);
                if (comparison == 0) {
                    if (current.left != null && current.right != null) {
                        removeWithTwoChildren(current);
                    } else {
                        Node<T> replacement =
                                current.left != null ? current.left : current.right;
                        countLock.lock();
                        try {
                            if (parent == null) {
                                rootLock.lock();
                                try {
                                    if (root != current) {
                                        throw new IllegalStateException();
                                    }
                                    root = replacement;
                                } finally {
                                    rootLock.unlock();
                                }
                            } else if (parent.left == current) {
                                parent.left = replacement;
                            } else {
                                parent.right = replacement;
                            }
                            elementCount--;
                        } finally {
                            countLock.unlock();
                        }
                    }
                    return true;
                }

                boolean goLeft = comparison < 0;
                Node<T> child = goLeft ? current.left : current.right;
                if (child == null) {
                    return false;
                }

                child.lock.lock();
                if (parent != null) {
                    parent.lock.unlock();
                }
                parent = current;
                current = child;
            }
        } finally {
            current.lock.unlock();
            if (parent != null) {
                parent.lock.unlock();
            }
        }
    }

    private void removeWithTwoChildren(Node<T> target) {
        Node<T> successorParent = target;
        Node<T> successor = target.right;
        successor.lock.lock();

        try {
            while (successor.left != null) {
                Node<T> next = successor.left;
                next.lock.lock();

                if (successorParent != target) {
                    successorParent.lock.unlock();
                }
                successorParent = successor;
                successor = next;
            }

            countLock.lock();
            try {
                target.item = successor.item;
                if (successorParent == target) {
                    target.right = successor.right;
                } else {
                    successorParent.left = successor.right;
                }
                elementCount--;
            } finally {
                countLock.unlock();
            }
        } finally {
            successor.lock.unlock();
            if (successorParent != target) {
                successorParent.lock.unlock();
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        Node<T> current = lockCurrentRoot();
        if (current == null) {
            return false;
        }

        Node<T> parent = null;
        try {
            while (true) {
                int comparison = order.compare(item, current.item);
                if (comparison == 0) {
                    return true;
                }

                Node<T> child = comparison < 0 ? current.left : current.right;
                if (child == null) {
                    return false;
                }

                child.lock.lock();
                if (parent != null) {
                    parent.lock.unlock();
                }
                parent = current;
                current = child;
            }
        } finally {
            current.lock.unlock();
            if (parent != null) {
                parent.lock.unlock();
            }
        }
    }

    public T first() {
        Node<T> current = lockCurrentRoot();
        if (current == null) {
            throw new IllegalStateException("empty tree");
        }
        return extremumFromLockedRoot(current, true);
    }

    public T last() {
        Node<T> current = lockCurrentRoot();
        if (current == null) {
            throw new IllegalStateException("empty tree");
        }
        return extremumFromLockedRoot(current, false);
    }

    private T extremumFromLockedRoot(Node<T> current, boolean smallest) {
        Node<T> parent = null;
        try {
            while (true) {
                Node<T> child = smallest ? current.left : current.right;
                if (child == null) {
                    return current.item;
                }

                child.lock.lock();
                if (parent != null) {
                    parent.lock.unlock();
                }
                parent = current;
                current = child;
            }
        } finally {
            current.lock.unlock();
            if (parent != null) {
                parent.lock.unlock();
            }
        }
    }

    public int size() {
        countLock.lock();
        try {
            return elementCount;
        } finally {
            countLock.unlock();
        }
    }

    public Object[] snapshot() {
        Node<T> current = lockCurrentRoot();
        if (current == null) {
            return new Object[0];
        }

        Node<T>[] held = null;
        int heldCount = 0;
        boolean rootRecorded = false;

        try {
            held = newNodeArray(16);
            Node<T>[] pending = newNodeArray(16);
            int pendingCount = 0;

            held[heldCount++] = current;
            rootRecorded = true;
            pending[pendingCount++] = current;

            while (pendingCount != 0) {
                Node<T> node = pending[--pendingCount];

                if (node.left != null) {
                    if (heldCount == held.length) {
                        held = growNodeArray(held);
                    }
                    if (pendingCount == pending.length) {
                        pending = growNodeArray(pending);
                    }
                    Node<T> child = node.left;
                    child.lock.lock();
                    held[heldCount++] = child;
                    pending[pendingCount++] = child;
                }

                if (node.right != null) {
                    if (heldCount == held.length) {
                        held = growNodeArray(held);
                    }
                    if (pendingCount == pending.length) {
                        pending = growNodeArray(pending);
                    }
                    Node<T> child = node.right;
                    child.lock.lock();
                    held[heldCount++] = child;
                    pending[pendingCount++] = child;
                }
            }

            countLock.lock();
            int count;
            try {
                count = elementCount;
            } finally {
                countLock.unlock();
            }

            Object[] result = new Object[count];
            Node<T>[] traversal = newNodeArray(heldCount);
            int traversalCount = 0;
            int resultIndex = 0;
            Node<T> node = root;

            while (node != null || traversalCount != 0) {
                while (node != null) {
                    traversal[traversalCount++] = node;
                    node = node.left;
                }

                node = traversal[--traversalCount];
                result[resultIndex++] = node.item;
                node = node.right;
            }

            return result;
        } finally {
            if (rootRecorded) {
                for (int i = heldCount - 1; i >= 0; i--) {
                    held[i].lock.unlock();
                }
            } else {
                current.lock.unlock();
            }
        }
    }

    private Node<T> lockCurrentRoot() {
        while (true) {
            Node<T> current = root;
            if (current == null) {
                return null;
            }

            current.lock.lock();
            rootLock.lock();
            boolean stillRoot;
            try {
                stillRoot = root == current;
            } finally {
                rootLock.unlock();
            }

            if (stillRoot) {
                return current;
            }
            current.lock.unlock();
        }
    }

    @SuppressWarnings("unchecked")
    private Node<T>[] newNodeArray(int length) {
        return (Node<T>[]) new Node<?>[length];
    }

    private Node<T>[] growNodeArray(Node<T>[] oldArray) {
        Node<T>[] newArray = newNodeArray(oldArray.length * 2);
        for (int i = 0; i < oldArray.length; i++) {
            newArray[i] = oldArray[i];
        }
        return newArray;
    }
}

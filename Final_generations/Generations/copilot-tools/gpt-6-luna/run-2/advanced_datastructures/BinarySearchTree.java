interface Order<T> {
    int compare(T left, T right);
}

@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        volatile E value;
        volatile Node<E> left;
        volatile Node<E> right;

        Node(E value) {
            this.value = value;
        }
    }

    private final Order<T> order;
    private final Object mutationLock = new Object();
    private volatile Node<T> root;
    private volatile int elementCount;
    private volatile long version;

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

        for (;;) {
            long observedVersion = stableVersion();
            Node<T> current = root;
            Node<T> parent = null;
            boolean attachLeft = false;
            boolean found = false;

            while (current != null) {
                int comparison = order.compare(item, current.value);
                if (comparison == 0) {
                    found = true;
                    break;
                }
                parent = current;
                attachLeft = comparison < 0;
                current = attachLeft ? current.left : current.right;
            }

            if (!isUnchanged(observedVersion)) {
                continue;
            }

            if (found) {
                return false;
            }

            Node<T> added = new Node<T>(item);
            synchronized (mutationLock) {
                if (version != observedVersion) {
                    continue;
                }

                version = observedVersion + 1;
                if (parent == null) {
                    root = added;
                } else if (attachLeft) {
                    parent.left = added;
                } else {
                    parent.right = added;
                }
                elementCount++;
                version = observedVersion + 2;
                return true;
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        for (;;) {
            long observedVersion = stableVersion();
            Node<T> current = root;
            Node<T> parent = null;
            boolean wasLeftChild = false;

            while (current != null) {
                int comparison = order.compare(item, current.value);
                if (comparison == 0) {
                    break;
                }
                parent = current;
                wasLeftChild = comparison < 0;
                current = wasLeftChild ? current.left : current.right;
            }

            Node<T> successor = null;
            Node<T> successorParent = null;
            if (current != null && current.left != null && current.right != null) {
                successorParent = current;
                successor = current.right;
                while (successor.left != null) {
                    successorParent = successor;
                    successor = successor.left;
                }
            }

            if (!isUnchanged(observedVersion)) {
                continue;
            }

            if (current == null) {
                return false;
            }

            synchronized (mutationLock) {
                if (version != observedVersion) {
                    continue;
                }

                version = observedVersion + 1;
                if (successor != null) {
                    current.value = successor.value;
                    if (successorParent == current) {
                        current.right = successor.right;
                    } else {
                        successorParent.left = successor.right;
                    }
                } else {
                    Node<T> replacement =
                            current.left != null ? current.left : current.right;
                    if (parent == null) {
                        root = replacement;
                    } else if (wasLeftChild) {
                        parent.left = replacement;
                    } else {
                        parent.right = replacement;
                    }
                }
                elementCount--;
                version = observedVersion + 2;
                return true;
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        for (;;) {
            long observedVersion = stableVersion();
            Node<T> current = root;
            boolean found = false;

            while (current != null) {
                int comparison = order.compare(item, current.value);
                if (comparison == 0) {
                    found = true;
                    break;
                }
                current = comparison < 0 ? current.left : current.right;
            }

            if (isUnchanged(observedVersion)) {
                return found;
            }
        }
    }

    public T first() {
        for (;;) {
            long observedVersion = stableVersion();
            Node<T> current = root;
            while (current != null && current.left != null) {
                current = current.left;
            }

            T result = current == null ? null : current.value;
            if (isUnchanged(observedVersion)) {
                if (current == null) {
                    throw new IllegalStateException();
                }
                return result;
            }
        }
    }

    public T last() {
        for (;;) {
            long observedVersion = stableVersion();
            Node<T> current = root;
            while (current != null && current.right != null) {
                current = current.right;
            }

            T result = current == null ? null : current.value;
            if (isUnchanged(observedVersion)) {
                if (current == null) {
                    throw new IllegalStateException();
                }
                return result;
            }
        }
    }

    public int size() {
        for (;;) {
            long observedVersion = stableVersion();
            int result = elementCount;
            if (isUnchanged(observedVersion)) {
                return result;
            }
        }
    }

    public Object[] snapshot() {
        for (;;) {
            long observedVersion = stableVersion();
            int expectedSize = elementCount;
            Object[] result = new Object[expectedSize];
            Object[] stack = new Object[expectedSize];
            int stackSize = 0;
            int resultSize = 0;
            Node<T> current = root;
            boolean retry = false;

            while (current != null || stackSize > 0) {
                while (current != null) {
                    if (stackSize == stack.length) {
                        retry = true;
                        break;
                    }
                    stack[stackSize++] = current;
                    current = current.left;
                }
                if (retry) {
                    break;
                }

                @SuppressWarnings("unchecked")
                Node<T> next = (Node<T>) stack[--stackSize];
                stack[stackSize] = null;
                if (resultSize == result.length) {
                    retry = true;
                    break;
                }
                result[resultSize++] = next.value;
                current = next.right;
            }

            if (!retry && resultSize == expectedSize && isUnchanged(observedVersion)) {
                return result;
            }
        }
    }

    private long stableVersion() {
        for (;;) {
            long currentVersion = version;
            if ((currentVersion & 1L) == 0L) {
                return currentVersion;
            }
            synchronized (mutationLock) {
                // Wait for the active mutation to finish.
            }
        }
    }

    private boolean isUnchanged(long observedVersion) {
        long currentVersion = version;
        if (currentVersion == observedVersion && (currentVersion & 1L) == 0L) {
            return true;
        }
        if ((currentVersion & 1L) != 0L) {
            synchronized (mutationLock) {
                // Wait for the active mutation to finish.
            }
        }
        return false;
    }
}

interface Order<T> {
    int compare(T left, T right);
}

@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        volatile E item;
        volatile Node<E> left;
        volatile Node<E> right;

        Node(E item) {
            this.item = item;
        }
    }

    private static final class ObjectBuffer {
        private Object[] values = new Object[16];
        private int count;

        void add(Object value) {
            if (count == values.length) {
                Object[] expanded = new Object[values.length * 2];
                System.arraycopy(values, 0, expanded, 0, count);
                values = expanded;
            }
            values[count++] = value;
        }

        Object[] toArray() {
            Object[] result = new Object[count];
            System.arraycopy(values, 0, result, 0, count);
            return result;
        }
    }

    private final Order<T> order;
    private final Object writerLock = new Object();

    private volatile Node<T> root;
    private volatile int elementCount;
    private volatile boolean writerActive;
    private volatile Object changeToken = new Object();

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

        synchronized (writerLock) {
            writerActive = true;
            boolean changed = false;
            try {
                Node<T> current = root;
                if (current == null) {
                    root = new Node<T>(item);
                    elementCount++;
                    changed = true;
                    return true;
                }

                while (true) {
                    int comparison = order.compare(item, current.item);
                    if (comparison == 0) {
                        return false;
                    } else if (comparison < 0) {
                        Node<T> child = current.left;
                        if (child == null) {
                            current.left = new Node<T>(item);
                            elementCount++;
                            changed = true;
                            return true;
                        }
                        current = child;
                    } else {
                        Node<T> child = current.right;
                        if (child == null) {
                            current.right = new Node<T>(item);
                            elementCount++;
                            changed = true;
                            return true;
                        }
                        current = child;
                    }
                }
            } finally {
                if (changed) {
                    changeToken = new Object();
                }
                writerActive = false;
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        synchronized (writerLock) {
            writerActive = true;
            boolean changed = false;
            try {
                Node<T> parent = null;
                Node<T> current = root;
                boolean isLeftChild = false;

                while (current != null) {
                    int comparison = order.compare(item, current.item);
                    if (comparison == 0) {
                        break;
                    }
                    parent = current;
                    if (comparison < 0) {
                        isLeftChild = true;
                        current = current.left;
                    } else {
                        isLeftChild = false;
                        current = current.right;
                    }
                }

                if (current == null) {
                    return false;
                }

                if (current.left != null && current.right != null) {
                    Node<T> successorParent = current;
                    Node<T> successor = current.right;
                    while (successor.left != null) {
                        successorParent = successor;
                        successor = successor.left;
                    }

                    current.item = successor.item;
                    if (successorParent == current) {
                        successorParent.right = successor.right;
                    } else {
                        successorParent.left = successor.right;
                    }
                } else {
                    Node<T> replacement =
                            current.left != null ? current.left : current.right;
                    if (parent == null) {
                        root = replacement;
                    } else if (isLeftChild) {
                        parent.left = replacement;
                    } else {
                        parent.right = replacement;
                    }
                }

                elementCount--;
                changed = true;
                return true;
            } finally {
                if (changed) {
                    changeToken = new Object();
                }
                writerActive = false;
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        while (true) {
            Object startToken = changeToken;
            if (writerActive) {
                waitForWriter();
                continue;
            }

            Node<T> current = root;
            boolean found = false;
            while (current != null) {
                int comparison = order.compare(item, current.item);
                if (comparison == 0) {
                    found = true;
                    break;
                }
                current = comparison < 0 ? current.left : current.right;
            }

            Object endToken = changeToken;
            if (!writerActive && startToken == endToken) {
                return found;
            }
            waitForWriter();
        }
    }

    public T first() {
        while (true) {
            Object startToken = changeToken;
            if (writerActive) {
                waitForWriter();
                continue;
            }

            Node<T> current = root;
            if (current == null) {
                Object endToken = changeToken;
                if (!writerActive && startToken == endToken) {
                    throw new IllegalStateException("Tree is empty");
                }
                waitForWriter();
                continue;
            }

            while (current.left != null) {
                current = current.left;
            }
            T result = current.item;

            Object endToken = changeToken;
            if (!writerActive && startToken == endToken) {
                return result;
            }
            waitForWriter();
        }
    }

    public T last() {
        while (true) {
            Object startToken = changeToken;
            if (writerActive) {
                waitForWriter();
                continue;
            }

            Node<T> current = root;
            if (current == null) {
                Object endToken = changeToken;
                if (!writerActive && startToken == endToken) {
                    throw new IllegalStateException("Tree is empty");
                }
                waitForWriter();
                continue;
            }

            while (current.right != null) {
                current = current.right;
            }
            T result = current.item;

            Object endToken = changeToken;
            if (!writerActive && startToken == endToken) {
                return result;
            }
            waitForWriter();
        }
    }

    public int size() {
        while (true) {
            Object startToken = changeToken;
            if (writerActive) {
                waitForWriter();
                continue;
            }

            int result = elementCount;
            Object endToken = changeToken;
            if (!writerActive && startToken == endToken) {
                return result;
            }
            waitForWriter();
        }
    }

    public Object[] snapshot() {
        while (true) {
            Object startToken = changeToken;
            if (writerActive) {
                waitForWriter();
                continue;
            }

            ObjectBuffer values = new ObjectBuffer();
            Node<T>[] stack = newNodeArray(16);
            int stackSize = 0;
            Node<T> current = root;

            while (current != null || stackSize > 0) {
                while (current != null) {
                    if (stackSize == stack.length) {
                        Node<T>[] expanded = newNodeArray(stack.length * 2);
                        System.arraycopy(stack, 0, expanded, 0, stackSize);
                        stack = expanded;
                    }
                    stack[stackSize++] = current;
                    current = current.left;
                }

                current = stack[--stackSize];
                values.add(current.item);
                current = current.right;
            }

            Object[] result = values.toArray();
            Object endToken = changeToken;
            if (!writerActive && startToken == endToken) {
                return result;
            }
            waitForWriter();
        }
    }

    private void waitForWriter() {
        synchronized (writerLock) {
            // Acquiring this monitor waits for any current writer to finish.
        }
    }

    @SuppressWarnings("unchecked")
    private Node<T>[] newNodeArray(int length) {
        return (Node<T>[]) new Node<?>[length];
    }
}

interface Order<T> {
    int compare(T left, T right);
}

@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E item;
        final Node<E> left;
        final Node<E> right;
        final int subtreeSize;

        Node(E item, Node<E> left, Node<E> right) {
            this.item = item;
            this.left = left;
            this.right = right;
            this.subtreeSize = 1 + sizeOf(left) + sizeOf(right);
        }
    }

    private static final class DeleteMinResult<E> {
        final E item;
        final Node<E> root;

        DeleteMinResult(E item, Node<E> root) {
            this.item = item;
            this.root = root;
        }
    }

    private final Order<T> order;
    private final Object publicationLock = new Object();
    private volatile Node<T> root;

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
            Node<T> observed = root;
            @SuppressWarnings("unchecked")
            Node<T>[] ancestors = (Node<T>[]) new Node[16];
            boolean[] wentLeft = new boolean[16];
            int depth = 0;
            Node<T> current = observed;

            while (current != null) {
                int comparison = order.compare(item, current.item);
                if (comparison == 0) {
                    return false;
                }
                if (depth == ancestors.length) {
                    ancestors = growNodes(ancestors);
                    wentLeft = growBooleans(wentLeft);
                }
                ancestors[depth] = current;
                wentLeft[depth] = comparison < 0;
                depth++;
                current = comparison < 0 ? current.left : current.right;
            }

            Node<T> updated = new Node<T>(item, null, null);
            while (depth > 0) {
                int index = --depth;
                Node<T> parent = ancestors[index];
                updated = wentLeft[index]
                        ? new Node<T>(parent.item, updated, parent.right)
                        : new Node<T>(parent.item, parent.left, updated);
            }

            synchronized (publicationLock) {
                if (root == observed) {
                    root = updated;
                    return true;
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        for (;;) {
            Node<T> observed = root;
            @SuppressWarnings("unchecked")
            Node<T>[] ancestors = (Node<T>[]) new Node[16];
            boolean[] wentLeft = new boolean[16];
            int depth = 0;
            Node<T> current = observed;

            while (current != null) {
                int comparison = order.compare(item, current.item);
                if (comparison == 0) {
                    break;
                }
                if (depth == ancestors.length) {
                    ancestors = growNodes(ancestors);
                    wentLeft = growBooleans(wentLeft);
                }
                ancestors[depth] = current;
                wentLeft[depth] = comparison < 0;
                depth++;
                current = comparison < 0 ? current.left : current.right;
            }

            if (current == null) {
                return false;
            }

            Node<T> updated;
            if (current.left == null) {
                updated = current.right;
            } else if (current.right == null) {
                updated = current.left;
            } else {
                DeleteMinResult<T> result = removeMinimum(current.right);
                updated = new Node<T>(result.item, current.left, result.root);
            }

            while (depth > 0) {
                int index = --depth;
                Node<T> parent = ancestors[index];
                updated = wentLeft[index]
                        ? new Node<T>(parent.item, updated, parent.right)
                        : new Node<T>(parent.item, parent.left, updated);
            }

            synchronized (publicationLock) {
                if (root == observed) {
                    root = updated;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        Node<T> current = root;
        while (current != null) {
            int comparison = order.compare(item, current.item);
            if (comparison == 0) {
                return true;
            }
            current = comparison < 0 ? current.left : current.right;
        }
        return false;
    }

    public T first() {
        Node<T> current = root;
        if (current == null) {
            throw new IllegalStateException();
        }
        while (current.left != null) {
            current = current.left;
        }
        return current.item;
    }

    public T last() {
        Node<T> current = root;
        if (current == null) {
            throw new IllegalStateException();
        }
        while (current.right != null) {
            current = current.right;
        }
        return current.item;
    }

    public int size() {
        return sizeOf(root);
    }

    public Object[] snapshot() {
        Node<T> observed = root;
        Object[] result = new Object[sizeOf(observed)];
        @SuppressWarnings("unchecked")
        Node<T>[] stack = (Node<T>[]) new Node[16];
        int stackSize = 0;
        int resultIndex = 0;
        Node<T> current = observed;

        while (current != null || stackSize > 0) {
            while (current != null) {
                if (stackSize == stack.length) {
                    stack = growNodes(stack);
                }
                stack[stackSize++] = current;
                current = current.left;
            }
            current = stack[--stackSize];
            result[resultIndex++] = current.item;
            current = current.right;
        }
        return result;
    }

    private static int sizeOf(Node<?> node) {
        return node == null ? 0 : node.subtreeSize;
    }

    @SuppressWarnings("unchecked")
    private static <E> Node<E>[] growNodes(Node<E>[] nodes) {
        Node<E>[] expanded = (Node<E>[]) new Node[nodes.length * 2];
        System.arraycopy(nodes, 0, expanded, 0, nodes.length);
        return expanded;
    }

    private static boolean[] growBooleans(boolean[] values) {
        boolean[] expanded = new boolean[values.length * 2];
        System.arraycopy(values, 0, expanded, 0, values.length);
        return expanded;
    }

    private static <E> DeleteMinResult<E> removeMinimum(Node<E> tree) {
        @SuppressWarnings("unchecked")
        Node<E>[] ancestors = (Node<E>[]) new Node[16];
        int depth = 0;
        Node<E> minimum = tree;

        while (minimum.left != null) {
            if (depth == ancestors.length) {
                ancestors = growNodes(ancestors);
            }
            ancestors[depth++] = minimum;
            minimum = minimum.left;
        }

        Node<E> updated = minimum.right;
        while (depth > 0) {
            Node<E> parent = ancestors[--depth];
            updated = new Node<E>(parent.item, updated, parent.right);
        }
        return new DeleteMinResult<E>(minimum.item, updated);
    }
}

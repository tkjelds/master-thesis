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
        boolean locked;

        Node(E item) {
            this.item = item;
        }
    }

    private final Order<T> order;
    private final Node<T> head = new Node<T>(null);
    private final Object countMonitor = new Object();
    private int count;

    /*
     * Ordinary operations share the gate. Removal and snapshot take it
     * exclusively, so removal may safely relocate a successor's element.
     */
    private final Object gate = new Object();
    private int active;
    private int waitingExclusive;
    private boolean exclusive;

    public BinarySearchTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    private void enterShared() {
        boolean interrupted = false;
        synchronized (gate) {
            while (exclusive || waitingExclusive != 0) {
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

    private void leaveShared() {
        synchronized (gate) {
            active--;
            if (active == 0) {
                gate.notifyAll();
            }
        }
    }

    private void enterExclusive() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingExclusive++;
            try {
                while (exclusive || active != 0) {
                    try {
                        gate.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                exclusive = true;
            } finally {
                waitingExclusive--;
                gate.notifyAll();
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

    /*
     * Node locks allow hand-over-hand traversal without retaining locks on
     * ancestors. They are always acquired in parent-to-child order.
     */
    private void lockNode(Node<T> node) {
        boolean interrupted = false;
        synchronized (node) {
            while (node.locked) {
                try {
                    node.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            node.locked = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void unlockNode(Node<T> node) {
        synchronized (node) {
            node.locked = false;
            node.notifyAll();
        }
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        enterShared();
        try {
            Node<T> current = head;
            lockNode(current);
            try {
                for (;;) {
                    boolean left;
                    if (current == head) {
                        left = true;
                    } else {
                        int comparison = order.compare(item, current.item);
                        if (comparison == 0) {
                            return false;
                        }
                        left = comparison < 0;
                    }

                    Node<T> next = left ? current.left : current.right;
                    if (next == null) {
                        Node<T> added = new Node<T>(item);
                        synchronized (countMonitor) {
                            if (left) {
                                current.left = added;
                            } else {
                                current.right = added;
                            }
                            count++;
                        }
                        return true;
                    }

                    lockNode(next);
                    unlockNode(current);
                    current = next;
                }
            } finally {
                unlockNode(current);
            }
        } finally {
            leaveShared();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        enterShared();
        try {
            Node<T> current = head;
            lockNode(current);
            try {
                for (;;) {
                    Node<T> next;
                    if (current == head) {
                        next = current.left;
                    } else {
                        int comparison = order.compare(item, current.item);
                        if (comparison == 0) {
                            return true;
                        }
                        next = comparison < 0 ? current.left : current.right;
                    }

                    if (next == null) {
                        return false;
                    }
                    lockNode(next);
                    unlockNode(current);
                    current = next;
                }
            } finally {
                unlockNode(current);
            }
        } finally {
            leaveShared();
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        enterExclusive();
        try {
            Node<T> parent = head;
            Node<T> current = head.left;
            boolean left = true;

            while (current != null) {
                int comparison = order.compare(item, current.item);
                if (comparison == 0) {
                    break;
                }
                parent = current;
                left = comparison < 0;
                current = left ? current.left : current.right;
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

                synchronized (countMonitor) {
                    current.item = successor.item;
                    if (successorParent == current) {
                        successorParent.right = successor.right;
                    } else {
                        successorParent.left = successor.right;
                    }
                    count--;
                }
            } else {
                Node<T> replacement =
                    current.left != null ? current.left : current.right;
                synchronized (countMonitor) {
                    if (left) {
                        parent.left = replacement;
                    } else {
                        parent.right = replacement;
                    }
                    count--;
                }
            }
            return true;
        } finally {
            leaveExclusive();
        }
    }

    public T first() {
        return extremum(true);
    }

    public T last() {
        return extremum(false);
    }

    private T extremum(boolean first) {
        enterShared();
        try {
            Node<T> current = head;
            lockNode(current);
            try {
                Node<T> next = current.left;
                if (next == null) {
                    throw new IllegalStateException();
                }

                lockNode(next);
                unlockNode(current);
                current = next;

                for (;;) {
                    next = first ? current.left : current.right;
                    if (next == null) {
                        return current.item;
                    }
                    lockNode(next);
                    unlockNode(current);
                    current = next;
                }
            } finally {
                unlockNode(current);
            }
        } finally {
            leaveShared();
        }
    }

    public int size() {
        enterShared();
        try {
            synchronized (countMonitor) {
                return count;
            }
        } finally {
            leaveShared();
        }
    }

    public Object[] snapshot() {
        enterExclusive();
        try {
            Object[] result = new Object[count];
            Node<?>[] stack = new Node<?>[count];
            Node<?> current = head.left;
            int depth = 0;
            int index = 0;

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
            leaveExclusive();
        }
    }
}

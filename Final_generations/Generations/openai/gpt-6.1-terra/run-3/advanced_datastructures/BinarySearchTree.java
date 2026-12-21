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

        void acquire() {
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

        void release() {
            synchronized (this) {
                locked = false;
                notifyAll();
            }
        }
    }

    private final Order<T> order;
    // The root is stored in head.left; head itself is not a tree element.
    private final Node<T> head = new Node<T>(null);

    private final Object countLock = new Object();
    private int count;

    /*
     * Adds and lookups enter concurrently and use node locks. Removal and
     * snapshot take exclusive admission: removal can relocate a successor
     * without invalidating a traversal already in progress.
     */
    private final Object gate = new Object();
    private int activeShared;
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
            activeShared++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void exitShared() {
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
            waitingExclusive++;
            try {
                while (exclusive || activeShared != 0) {
                    try {
                        gate.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                exclusive = true;
            } finally {
                waitingExclusive--;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void exitExclusive() {
        synchronized (gate) {
            exclusive = false;
            gate.notifyAll();
        }
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        enterShared();
        try {
            Node<T> current = head;
            current.acquire();
            try {
                Node<T> next = current.left;
                if (next == null) {
                    Node<T> inserted = new Node<T>(item);
                    synchronized (countLock) {
                        current.left = inserted;
                        count++;
                    }
                    return true;
                }

                next.acquire();
                current.release();
                current = next;

                while (true) {
                    int comparison = order.compare(item, current.item);
                    if (comparison == 0) {
                        return false;
                    }

                    next = comparison < 0 ? current.left : current.right;
                    if (next == null) {
                        Node<T> inserted = new Node<T>(item);
                        synchronized (countLock) {
                            if (comparison < 0) {
                                current.left = inserted;
                            } else {
                                current.right = inserted;
                            }
                            count++;
                        }
                        return true;
                    }

                    next.acquire();
                    current.release();
                    current = next;
                }
            } finally {
                current.release();
            }
        } finally {
            exitShared();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        enterShared();
        try {
            Node<T> current = head;
            current.acquire();
            try {
                Node<T> next = current.left;
                if (next == null) {
                    return false;
                }

                next.acquire();
                current.release();
                current = next;

                while (true) {
                    int comparison = order.compare(item, current.item);
                    if (comparison == 0) {
                        return true;
                    }

                    next = comparison < 0 ? current.left : current.right;
                    if (next == null) {
                        return false;
                    }

                    next.acquire();
                    current.release();
                    current = next;
                }
            } finally {
                current.release();
            }
        } finally {
            exitShared();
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

            while (current != null) {
                int comparison = order.compare(item, current.item);
                if (comparison == 0) {
                    break;
                }
                parent = current;
                current = comparison < 0 ? current.left : current.right;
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

                synchronized (countLock) {
                    current.item = successor.item;
                    if (successorParent == current) {
                        current.right = successor.right;
                    } else {
                        successorParent.left = successor.right;
                    }
                    count--;
                }
            } else {
                Node<T> replacement =
                        current.left != null ? current.left : current.right;
                synchronized (countLock) {
                    if (parent == head || parent.left == current) {
                        parent.left = replacement;
                    } else {
                        parent.right = replacement;
                    }
                    count--;
                }
            }
            return true;
        } finally {
            exitExclusive();
        }
    }

    public T first() {
        return extreme(true);
    }

    public T last() {
        return extreme(false);
    }

    private T extreme(boolean first) {
        enterShared();
        try {
            Node<T> current = head;
            current.acquire();
            try {
                Node<T> next = current.left;
                if (next == null) {
                    throw new IllegalStateException();
                }

                next.acquire();
                current.release();
                current = next;

                while (true) {
                    next = first ? current.left : current.right;
                    if (next == null) {
                        return current.item;
                    }

                    next.acquire();
                    current.release();
                    current = next;
                }
            } finally {
                current.release();
            }
        } finally {
            exitShared();
        }
    }

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public Object[] snapshot() {
        enterExclusive();
        try {
            int length = count;
            Object[] result = new Object[length];
            Object[] stack = new Object[length];
            int top = 0;
            int index = 0;
            Node<T> current = head.left;

            while (current != null || top != 0) {
                while (current != null) {
                    stack[top++] = current;
                    current = current.left;
                }

                @SuppressWarnings("unchecked")
                Node<T> node = (Node<T>) stack[--top];
                result[index++] = node.item;
                current = node.right;
            }
            return result;
        } finally {
            exitExclusive();
        }
    }
}

@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}

    public interface Order<T> {
        int compare(T left, T right);
    }

    private final class Node {
        T item;
        Node left;
        Node right;
        private boolean locked;

        Node(T item) {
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

    /*
     * Ordinary tree operations hold a shared permit. Snapshots and
     * two-child deletions hold an exclusive permit.
     */
    private static final class Gate {
        private int readers;
        private int waitingWriters;
        private boolean writer;

        void enterShared() {
            boolean interrupted = false;
            synchronized (this) {
                while (writer || waitingWriters != 0) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                readers++;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void exitShared() {
            synchronized (this) {
                readers--;
                if (readers == 0) {
                    notifyAll();
                }
            }
        }

        void enterExclusive() {
            boolean interrupted = false;
            synchronized (this) {
                waitingWriters++;
                while (writer || readers != 0) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                waitingWriters--;
                writer = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void exitExclusive() {
            synchronized (this) {
                writer = false;
                notifyAll();
            }
        }
    }

    private final Order<T> order;
    private final Node header;
    private final Gate gate = new Gate();
    private final Object countLock = new Object();
    private int count;

    public BinarySearchTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
        this.header = new Node(null);
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        gate.enterShared();
        Node current = header;
        current.lock();
        try {
            while (true) {
                int comparison = current == header
                        ? -1 : order.compare(item, current.item);
                if (comparison == 0) {
                    return false;
                }

                Node next = comparison < 0 ? current.left : current.right;
                if (next == null) {
                    Node inserted = new Node(item);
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

                next.lock();
                current.unlock();
                current = next;
            }
        } finally {
            current.unlock();
            gate.exitShared();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        gate.enterShared();
        Node current = header;
        current.lock();
        try {
            while (true) {
                int comparison = current == header
                        ? -1 : order.compare(item, current.item);
                if (comparison == 0) {
                    return true;
                }

                Node next = comparison < 0 ? current.left : current.right;
                if (next == null) {
                    return false;
                }

                next.lock();
                current.unlock();
                current = next;
            }
        } finally {
            current.unlock();
            gate.exitShared();
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        gate.enterShared();
        Node parent = header;
        parent.lock();
        Node current = null;
        try {
            current = parent.left;
            if (current == null) {
                return false;
            }
            current.lock();

            while (true) {
                int comparison = order.compare(item, current.item);
                if (comparison == 0) {
                    if (current.left != null && current.right != null) {
                        break;
                    }

                    Node replacement = current.left != null
                            ? current.left : current.right;
                    synchronized (countLock) {
                        if (parent.left == current) {
                            parent.left = replacement;
                        } else {
                            parent.right = replacement;
                        }
                        count--;
                    }
                    return true;
                }

                Node next = comparison < 0 ? current.left : current.right;
                if (next == null) {
                    return false;
                }

                next.lock();
                parent.unlock();
                parent = current;
                current = next;
            }
        } finally {
            if (current != null) {
                current.unlock();
            }
            parent.unlock();
            gate.exitShared();
        }

        /*
         * Re-search after obtaining exclusivity: the tree may have changed
         * while the shared permit was released.
         */
        gate.enterExclusive();
        try {
            Node exclusiveParent = header;
            Node node = header.left;

            while (node != null) {
                int comparison = order.compare(item, node.item);
                if (comparison == 0) {
                    break;
                }
                exclusiveParent = node;
                node = comparison < 0 ? node.left : node.right;
            }

            if (node == null) {
                return false;
            }

            if (node.left == null || node.right == null) {
                Node replacement = node.left != null ? node.left : node.right;
                synchronized (countLock) {
                    if (exclusiveParent.left == node) {
                        exclusiveParent.left = replacement;
                    } else {
                        exclusiveParent.right = replacement;
                    }
                    count--;
                }
            } else {
                Node successorParent = node;
                Node successor = node.right;
                while (successor.left != null) {
                    successorParent = successor;
                    successor = successor.left;
                }

                synchronized (countLock) {
                    node.item = successor.item;
                    if (successorParent == node) {
                        successorParent.right = successor.right;
                    } else {
                        successorParent.left = successor.right;
                    }
                    count--;
                }
            }
            return true;
        } finally {
            gate.exitExclusive();
        }
    }

    public T first() {
        return extremum(true);
    }

    public T last() {
        return extremum(false);
    }

    private T extremum(boolean smallest) {
        gate.enterShared();
        Node current = header;
        current.lock();
        try {
            Node next = current.left;
            if (next == null) {
                throw new IllegalStateException();
            }

            next.lock();
            current.unlock();
            current = next;

            while (true) {
                next = smallest ? current.left : current.right;
                if (next == null) {
                    return current.item;
                }
                next.lock();
                current.unlock();
                current = next;
            }
        } finally {
            current.unlock();
            gate.exitShared();
        }
    }

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public Object[] snapshot() {
        gate.enterExclusive();
        try {
            int length;
            synchronized (countLock) {
                length = count;
            }

            Object[] result = new Object[length];
            Object[] stack = new Object[length];
            int depth = 0;
            int index = 0;
            Node current = header.left;

            while (current != null || depth != 0) {
                while (current != null) {
                    stack[depth++] = current;
                    current = current.left;
                }

                @SuppressWarnings("unchecked")
                Node node = (Node) stack[--depth];
                result[index++] = node.item;
                current = node.right;
            }
            return result;
        } finally {
            gate.exitExclusive();
        }
    }
}

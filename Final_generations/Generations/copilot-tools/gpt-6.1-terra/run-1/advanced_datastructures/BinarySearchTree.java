interface Order<T> {
    int compare(T left, T right);
}

@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}

    private final class Node {
        T item;
        Node left;
        Node right;

        int readers;
        int waitingWriters;
        boolean writer;

        Node(T item) {
            this.item = item;
        }
    }

    private final class Path {
        final Node node;
        final Path previous;
        boolean writeLocked;

        Path(Node node, Path previous) {
            this.node = node;
            this.previous = previous;
        }
    }

    private final Order<T> order;
    private final Node head = new Node(null);
    private final Object countLock = new Object();
    private int count;

    public BinarySearchTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    private void readLock(Node node) {
        boolean interrupted = false;
        synchronized (node) {
            while (node.writer || node.waitingWriters != 0) {
                try {
                    node.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            node.readers++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void writeLock(Node node) {
        boolean interrupted = false;
        synchronized (node) {
            node.waitingWriters++;
            while (node.writer || node.readers != 0) {
                try {
                    node.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            node.waitingWriters--;
            node.writer = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void upgrade(Node node) {
        boolean interrupted = false;
        synchronized (node) {
            node.readers--;
            node.waitingWriters++;
            while (node.writer || node.readers != 0) {
                try {
                    node.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            node.waitingWriters--;
            node.writer = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void downgrade(Node node) {
        synchronized (node) {
            node.writer = false;
            node.readers++;
            node.notifyAll();
        }
    }

    private void readUnlock(Node node) {
        synchronized (node) {
            node.readers--;
            if (node.readers == 0) {
                node.notifyAll();
            }
        }
    }

    private void writeUnlock(Node node) {
        synchronized (node) {
            node.writer = false;
            node.notifyAll();
        }
    }

    private Path pushRead(Node node, Path previous) {
        Path path = new Path(node, previous);
        readLock(node);
        return path;
    }

    private void unlockPath(Path path) {
        while (path != null) {
            if (path.writeLocked) {
                writeUnlock(path.node);
            } else {
                readUnlock(path.node);
            }
            path = path.previous;
        }
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        Path path = pushRead(head, null);
        try {
            while (true) {
                Node parent = path.node;
                boolean left;
                if (parent == head) {
                    left = true;
                } else {
                    int comparison = order.compare(item, parent.item);
                    if (comparison == 0) {
                        return false;
                    }
                    left = comparison < 0;
                }

                Node child = left ? parent.left : parent.right;
                if (child == null) {
                    upgrade(parent);
                    path.writeLocked = true;
                    child = left ? parent.left : parent.right;
                    if (child == null) {
                        Node inserted = new Node(item);
                        synchronized (countLock) {
                            if (left) {
                                parent.left = inserted;
                            } else {
                                parent.right = inserted;
                            }
                            count++;
                        }
                        return true;
                    }
                    downgrade(parent);
                    path.writeLocked = false;
                } else {
                    path = pushRead(child, path);
                }
            }
        } finally {
            unlockPath(path);
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        Path path = pushRead(head, null);
        try {
            while (true) {
                Node parent = path.node;
                boolean left;
                if (parent == head) {
                    left = true;
                } else {
                    left = order.compare(item, parent.item) < 0;
                }

                Node child = left ? parent.left : parent.right;
                if (child == null) {
                    return false;
                }

                path = pushRead(child, path);
                if (order.compare(item, child.item) != 0) {
                    continue;
                }

                Path childPath = path;
                path = path.previous;
                readUnlock(childPath.node);

                upgrade(parent);
                path.writeLocked = true;
                child = left ? parent.left : parent.right;
                if (child == null) {
                    return false;
                }
                if (order.compare(item, child.item) != 0) {
                    downgrade(parent);
                    path.writeLocked = false;
                    continue;
                }

                Node successorParent = null;
                Node successor = null;
                if (child.left != null && child.right != null) {
                    successorParent = child;
                    successor = child.right;
                    while (successor.left != null) {
                        successorParent = successor;
                        successor = successor.left;
                    }
                }

                synchronized (countLock) {
                    if (successor != null) {
                        child.item = successor.item;
                        if (successorParent == child) {
                            successorParent.right = successor.right;
                        } else {
                            successorParent.left = successor.right;
                        }
                    } else {
                        Node replacement = child.left != null
                                ? child.left : child.right;
                        if (left) {
                            parent.left = replacement;
                        } else {
                            parent.right = replacement;
                        }
                    }
                    count--;
                }
                return true;
            }
        } finally {
            unlockPath(path);
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        Path path = pushRead(head, null);
        try {
            Node child = head.left;
            while (child != null) {
                path = pushRead(child, path);
                int comparison = order.compare(item, child.item);
                if (comparison == 0) {
                    return true;
                }
                child = comparison < 0 ? child.left : child.right;
            }
            return false;
        } finally {
            unlockPath(path);
        }
    }

    public T first() {
        return extreme(true);
    }

    public T last() {
        return extreme(false);
    }

    private T extreme(boolean first) {
        Path path = pushRead(head, null);
        try {
            Node child = head.left;
            if (child == null) {
                throw new IllegalStateException();
            }
            while (true) {
                path = pushRead(child, path);
                Node next = first ? child.left : child.right;
                if (next == null) {
                    return child.item;
                }
                child = next;
            }
        } finally {
            unlockPath(path);
        }
    }

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public Object[] snapshot() {
        writeLock(head);
        try {
            int size;
            synchronized (countLock) {
                size = count;
            }
            Object[] result = new Object[size];
            int index = 0;
            Node current = head.left;
            Path stack = null;

            while (current != null || stack != null) {
                while (current != null) {
                    stack = new Path(current, stack);
                    current = current.left;
                }
                current = stack.node;
                stack = stack.previous;
                result[index++] = current.item;
                current = current.right;
            }
            return result;
        } finally {
            writeUnlock(head);
        }
    }
}

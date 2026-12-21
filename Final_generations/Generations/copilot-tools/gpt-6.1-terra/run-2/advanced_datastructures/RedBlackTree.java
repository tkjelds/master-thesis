@RedBlackTree.ThreadSafe
public class RedBlackTree<T> {
    @interface ThreadSafe {}

    private final class Node {
        T item;
        Node left;
        Node right;
        Node parent;
        boolean red;

        Node(T item, boolean red) {
            this.item = item;
            this.red = red;
        }
    }

    private final Order<T> order;
    private final Node nil;
    private Node root;
    private int count;

    private final Object monitor = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writer;

    public RedBlackTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
        nil = new Node(null, false);
        nil.left = nil;
        nil.right = nil;
        nil.parent = nil;
        root = nil;
    }

    /*
     * Readers share access; writers have exclusive access and take priority
     * over newly arriving readers. Interruptions do not cancel an operation.
     */
    private void lockRead() {
        boolean interrupted = false;
        synchronized (monitor) {
            while (writer || waitingWriters != 0) {
                try {
                    monitor.wait();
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

    private void unlockRead() {
        synchronized (monitor) {
            readers--;
            if (readers == 0) {
                monitor.notifyAll();
            }
        }
    }

    private void lockWrite() {
        boolean interrupted = false;
        synchronized (monitor) {
            waitingWriters++;
            try {
                while (writer || readers != 0) {
                    try {
                        monitor.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                writer = true;
            } finally {
                waitingWriters--;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void unlockWrite() {
        synchronized (monitor) {
            writer = false;
            monitor.notifyAll();
        }
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        lockWrite();
        try {
            Node parent = nil;
            Node current = root;
            int comparison = 0;
            while (current != nil) {
                parent = current;
                comparison = order.compare(item, current.item);
                if (comparison == 0) {
                    return false;
                }
                current = comparison < 0 ? current.left : current.right;
            }

            Node node = new Node(item, true);
            node.left = nil;
            node.right = nil;
            node.parent = parent;
            if (parent == nil) {
                root = node;
            } else if (comparison < 0) {
                parent.left = node;
            } else {
                parent.right = node;
            }
            insertFixup(node);
            count++;
            return true;
        } finally {
            unlockWrite();
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        lockWrite();
        try {
            Node node = find(item);
            if (node == nil) {
                return false;
            }

            Node moved = node;
            boolean movedWasRed = moved.red;
            Node replacement;
            if (node.left == nil) {
                replacement = node.right;
                transplant(node, node.right);
            } else if (node.right == nil) {
                replacement = node.left;
                transplant(node, node.left);
            } else {
                moved = minimum(node.right);
                movedWasRed = moved.red;
                replacement = moved.right;
                if (moved.parent == node) {
                    replacement.parent = moved;
                } else {
                    transplant(moved, moved.right);
                    moved.right = node.right;
                    moved.right.parent = moved;
                }
                transplant(node, moved);
                moved.left = node.left;
                moved.left.parent = moved;
                moved.red = node.red;
            }

            if (!movedWasRed) {
                deleteFixup(replacement);
            }
            count--;
            return true;
        } finally {
            unlockWrite();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        lockRead();
        try {
            return find(item) != nil;
        } finally {
            unlockRead();
        }
    }

    public T first() {
        lockRead();
        try {
            if (root == nil) {
                throw new IllegalStateException();
            }
            return minimum(root).item;
        } finally {
            unlockRead();
        }
    }

    public T last() {
        lockRead();
        try {
            if (root == nil) {
                throw new IllegalStateException();
            }
            Node node = root;
            while (node.right != nil) {
                node = node.right;
            }
            return node.item;
        } finally {
            unlockRead();
        }
    }

    public int size() {
        lockRead();
        try {
            return count;
        } finally {
            unlockRead();
        }
    }

    public Object[] snapshot() {
        lockRead();
        try {
            Object[] result = new Object[count];
            if (root == nil) {
                return result;
            }
            Node node = minimum(root);
            int index = 0;
            while (node != nil) {
                result[index++] = node.item;
                node = successor(node);
            }
            return result;
        } finally {
            unlockRead();
        }
    }

    private Node find(T item) {
        Node node = root;
        while (node != nil) {
            int comparison = order.compare(item, node.item);
            if (comparison == 0) {
                return node;
            }
            node = comparison < 0 ? node.left : node.right;
        }
        return nil;
    }

    private Node minimum(Node node) {
        while (node.left != nil) {
            node = node.left;
        }
        return node;
    }

    private Node successor(Node node) {
        if (node.right != nil) {
            return minimum(node.right);
        }
        Node parent = node.parent;
        while (parent != nil && node == parent.right) {
            node = parent;
            parent = parent.parent;
        }
        return parent;
    }

    private void rotateLeft(Node node) {
        Node right = node.right;
        node.right = right.left;
        if (right.left != nil) {
            right.left.parent = node;
        }
        right.parent = node.parent;
        if (node.parent == nil) {
            root = right;
        } else if (node == node.parent.left) {
            node.parent.left = right;
        } else {
            node.parent.right = right;
        }
        right.left = node;
        node.parent = right;
    }

    private void rotateRight(Node node) {
        Node left = node.left;
        node.left = left.right;
        if (left.right != nil) {
            left.right.parent = node;
        }
        left.parent = node.parent;
        if (node.parent == nil) {
            root = left;
        } else if (node == node.parent.right) {
            node.parent.right = left;
        } else {
            node.parent.left = left;
        }
        left.right = node;
        node.parent = left;
    }

    private void insertFixup(Node node) {
        while (node.parent.red) {
            if (node.parent == node.parent.parent.left) {
                Node uncle = node.parent.parent.right;
                if (uncle.red) {
                    node.parent.red = false;
                    uncle.red = false;
                    node.parent.parent.red = true;
                    node = node.parent.parent;
                } else {
                    if (node == node.parent.right) {
                        node = node.parent;
                        rotateLeft(node);
                    }
                    node.parent.red = false;
                    node.parent.parent.red = true;
                    rotateRight(node.parent.parent);
                }
            } else {
                Node uncle = node.parent.parent.left;
                if (uncle.red) {
                    node.parent.red = false;
                    uncle.red = false;
                    node.parent.parent.red = true;
                    node = node.parent.parent;
                } else {
                    if (node == node.parent.left) {
                        node = node.parent;
                        rotateRight(node);
                    }
                    node.parent.red = false;
                    node.parent.parent.red = true;
                    rotateLeft(node.parent.parent);
                }
            }
        }
        root.red = false;
    }

    private void transplant(Node oldNode, Node newNode) {
        if (oldNode.parent == nil) {
            root = newNode;
        } else if (oldNode == oldNode.parent.left) {
            oldNode.parent.left = newNode;
        } else {
            oldNode.parent.right = newNode;
        }
        newNode.parent = oldNode.parent;
    }

    private void deleteFixup(Node node) {
        while (node != root && !node.red) {
            if (node == node.parent.left) {
                Node sibling = node.parent.right;
                if (sibling.red) {
                    sibling.red = false;
                    node.parent.red = true;
                    rotateLeft(node.parent);
                    sibling = node.parent.right;
                }
                if (!sibling.left.red && !sibling.right.red) {
                    sibling.red = true;
                    node = node.parent;
                } else {
                    if (!sibling.right.red) {
                        sibling.left.red = false;
                        sibling.red = true;
                        rotateRight(sibling);
                        sibling = node.parent.right;
                    }
                    sibling.red = node.parent.red;
                    node.parent.red = false;
                    sibling.right.red = false;
                    rotateLeft(node.parent);
                    node = root;
                }
            } else {
                Node sibling = node.parent.left;
                if (sibling.red) {
                    sibling.red = false;
                    node.parent.red = true;
                    rotateRight(node.parent);
                    sibling = node.parent.left;
                }
                if (!sibling.right.red && !sibling.left.red) {
                    sibling.red = true;
                    node = node.parent;
                } else {
                    if (!sibling.left.red) {
                        sibling.right.red = false;
                        sibling.red = true;
                        rotateLeft(sibling);
                        sibling = node.parent.left;
                    }
                    sibling.red = node.parent.red;
                    node.parent.red = false;
                    sibling.left.red = false;
                    rotateRight(node.parent);
                    node = root;
                }
            }
        }
        node.red = false;
    }
}

interface Order<T> {
    int compare(T left, T right);
}

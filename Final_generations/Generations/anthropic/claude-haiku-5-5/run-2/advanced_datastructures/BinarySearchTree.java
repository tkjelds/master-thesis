interface Order<T> {
    int compare(T left, T right);
}

/**
 * Concurrent node-based binary search tree set.
 *
 * Concurrency policy: a readers-writer lock built from a single monitor with
 * wait/notifyAll. Any number of readers (contains, first, last, size, snapshot)
 * proceed concurrently. Writers (add, remove) are exclusive. Waiting writers
 * block new readers so writers are not starved. All waits are guarded by while
 * loops. first and last on an empty tree throw IllegalStateException immediately
 * and never block for emptiness. The tree is never locked for the whole duration
 * of a caller-visible operation other than the single critical section it needs.
 *
 * Every operation is linearizable: reads observe the state between writes, and
 * each write takes effect atomically while holding the exclusive lock.
 */
@BinarySearchTree.ThreadSafe
public class BinarySearchTree<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        T item;
        Node<T> left;
        Node<T> right;

        Node(T item) {
            this.item = item;
        }
    }

    private final Order<T> order;

    // Readers-writer lock state, guarded by monitor.
    private final Object monitor = new Object();
    private int activeReaders;
    private int waitingWriters;
    private boolean writing;

    // Tree state, guarded by the lock above.
    private Node<T> root;
    private int count;

    public BinarySearchTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    // ---------------------------------------------------------------- locking

    private void lockRead() {
        boolean interrupted = false;
        synchronized (monitor) {
            while (writing || waitingWriters > 0) {
                try {
                    monitor.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            activeReaders++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void unlockRead() {
        synchronized (monitor) {
            activeReaders--;
            if (activeReaders == 0) {
                monitor.notifyAll();
            }
        }
    }

    private void lockWrite() {
        boolean interrupted = false;
        synchronized (monitor) {
            waitingWriters++;
            while (writing || activeReaders > 0) {
                try {
                    monitor.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingWriters--;
            writing = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void unlockWrite() {
        synchronized (monitor) {
            writing = false;
            monitor.notifyAll();
        }
    }

    // ------------------------------------------------------------- operations

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        lockWrite();
        try {
            if (root == null) {
                root = new Node<>(item);
                count++;
                return true;
            }
            Node<T> cur = root;
            while (true) {
                int c = order.compare(item, cur.item);
                if (c == 0) {
                    return false;
                }
                if (c < 0) {
                    if (cur.left == null) {
                        cur.left = new Node<>(item);
                        break;
                    }
                    cur = cur.left;
                } else {
                    if (cur.right == null) {
                        cur.right = new Node<>(item);
                        break;
                    }
                    cur = cur.right;
                }
            }
            count++;
            return true;
        } finally {
            unlockWrite();
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        lockWrite();
        try {
            Node<T> parent = null;
            Node<T> cur = root;
            while (cur != null) {
                int c = order.compare(item, cur.item);
                if (c == 0) {
                    break;
                }
                parent = cur;
                cur = (c < 0) ? cur.left : cur.right;
            }
            if (cur == null) {
                return false;
            }

            if (cur.left != null && cur.right != null) {
                // Two children: find in-order successor (leftmost of right subtree).
                Node<T> sp = cur;
                Node<T> s = cur.right;
                while (s.left != null) {
                    sp = s;
                    s = s.left;
                }
                cur.item = s.item;
                // s has no left child; splice it out by attaching its right subtree.
                if (sp == cur) {
                    sp.right = s.right;
                } else {
                    sp.left = s.right;
                }
            } else {
                // Zero or one child.
                Node<T> child = (cur.left != null) ? cur.left : cur.right;
                if (parent == null) {
                    root = child;
                } else if (parent.left == cur) {
                    parent.left = child;
                } else {
                    parent.right = child;
                }
            }
            count--;
            return true;
        } finally {
            unlockWrite();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        lockRead();
        try {
            Node<T> cur = root;
            while (cur != null) {
                int c = order.compare(item, cur.item);
                if (c == 0) {
                    return true;
                }
                cur = (c < 0) ? cur.left : cur.right;
            }
            return false;
        } finally {
            unlockRead();
        }
    }

    public T first() {
        lockRead();
        try {
            if (root == null) {
                throw new IllegalStateException("empty tree");
            }
            Node<T> cur = root;
            while (cur.left != null) {
                cur = cur.left;
            }
            return cur.item;
        } finally {
            unlockRead();
        }
    }

    public T last() {
        lockRead();
        try {
            if (root == null) {
                throw new IllegalStateException("empty tree");
            }
            Node<T> cur = root;
            while (cur.right != null) {
                cur = cur.right;
            }
            return cur.item;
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
            Object[] out = new Object[count];
            if (count == 0) {
                return out;
            }
            // Explicit stack; depth never exceeds the number of nodes.
            Node<T>[] stack = new Node[count];
            int sp = 0;
            int idx = 0;
            Node<T> cur = root;
            while (cur != null || sp > 0) {
                while (cur != null) {
                    stack[sp++] = cur;
                    cur = cur.left;
                }
                cur = stack[--sp];
                out[idx++] = cur.item;
                cur = cur.right;
            }
            return out;
        } finally {
            unlockRead();
        }
    }
}

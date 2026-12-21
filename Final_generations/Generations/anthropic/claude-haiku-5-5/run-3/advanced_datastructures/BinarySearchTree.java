@BinarySearchTree.ThreadSafe
public final class BinarySearchTree<T> {
    @interface ThreadSafe {}


    private final Order<T> order;

    // Sentinel whose right child is the root. It is never removed.
    private final Node<T> head = new Node<>(null);

    // Guards the size counter. Lock order: node locks are always taken before sizeLock.
    private final Object sizeLock = new Object();
    private int size;

    // Gate used only to give snapshot() an exclusive, quiescent view.
    // Ordinary operations pass through it as shared participants, so they
    // run concurrently with each other under fine-grained node locks.
    private final Object gate = new Object();
    private boolean exclusive;
    private int active;

    public BinarySearchTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    public boolean add(T item) {
        checkNonNull(item);
        enter();
        try {
            head.lock();
            Node<T> cur = head.right;
            if (cur == null) {
                head.right = new Node<>(item);
                incrementSize();
                head.unlock();
                return true;
            }
            cur.lock();
            head.unlock();
            for (;;) {
                int c = order.compare(item, cur.element);
                if (c == 0) {
                    cur.unlock();
                    return false;
                }
                Node<T> next = c < 0 ? cur.left : cur.right;
                if (next == null) {
                    Node<T> n = new Node<>(item);
                    if (c < 0) {
                        cur.left = n;
                    } else {
                        cur.right = n;
                    }
                    incrementSize();
                    cur.unlock();
                    return true;
                }
                next.lock();
                cur.unlock();
                cur = next;
            }
        } finally {
            exit();
        }
    }

    public boolean remove(T item) {
        checkNonNull(item);
        enter();
        try {
            head.lock();
            Node<T> prev = head;
            Node<T> cur = head.right;
            if (cur == null) {
                head.unlock();
                return false;
            }
            cur.lock();
            for (;;) {
                int c = order.compare(item, cur.element);
                if (c == 0) {
                    break;
                }
                Node<T> next = c < 0 ? cur.left : cur.right;
                if (next == null) {
                    cur.unlock();
                    prev.unlock();
                    return false;
                }
                next.lock();
                prev.unlock();
                prev = cur;
                cur = next;
            }

            // Holding prev (parent of cur) and cur, cur matches the element.
            if (cur.left == null || cur.right == null) {
                Node<T> child = (cur.left != null) ? cur.left : cur.right;
                if (prev.left == cur) {
                    prev.left = child;
                } else {
                    prev.right = child;
                }
                decrementSize();
                cur.unlock();
                prev.unlock();
                return true;
            }

            // Two children: parent link is not modified, so release prev early.
            prev.unlock();

            // Find in-order successor in cur's right subtree, hand-over-hand
            // downward. Holding cur throughout keeps the replacement atomic.
            Node<T> sp = cur.right;
            sp.lock();
            Node<T> s = sp.left;
            if (s == null) {
                // Successor is cur.right itself; it has no left child.
                cur.element = sp.element;
                cur.right = sp.right;
                decrementSize();
                sp.unlock();
                cur.unlock();
                return true;
            }
            s.lock();
            while (s.left != null) {
                Node<T> n = s.left;
                n.lock();
                sp.unlock();
                sp = s;
                s = n;
            }
            // Holding cur, sp (parent of s) and s; s has no left child.
            cur.element = s.element;
            sp.left = s.right;
            decrementSize();
            s.unlock();
            sp.unlock();
            cur.unlock();
            return true;
        } finally {
            exit();
        }
    }

    public boolean contains(T item) {
        checkNonNull(item);
        enter();
        try {
            head.lock();
            Node<T> cur = head.right;
            if (cur == null) {
                head.unlock();
                return false;
            }
            cur.lock();
            head.unlock();
            for (;;) {
                int c = order.compare(item, cur.element);
                if (c == 0) {
                    cur.unlock();
                    return true;
                }
                Node<T> next = c < 0 ? cur.left : cur.right;
                if (next == null) {
                    cur.unlock();
                    return false;
                }
                next.lock();
                cur.unlock();
                cur = next;
            }
        } finally {
            exit();
        }
    }

    public T first() {
        enter();
        try {
            head.lock();
            Node<T> cur = head.right;
            if (cur == null) {
                head.unlock();
                throw new IllegalStateException("tree is empty");
            }
            cur.lock();
            head.unlock();
            while (cur.left != null) {
                Node<T> n = cur.left;
                n.lock();
                cur.unlock();
                cur = n;
            }
            T e = cur.element;
            cur.unlock();
            return e;
        } finally {
            exit();
        }
    }

    public T last() {
        enter();
        try {
            head.lock();
            Node<T> cur = head.right;
            if (cur == null) {
                head.unlock();
                throw new IllegalStateException("tree is empty");
            }
            cur.lock();
            head.unlock();
            while (cur.right != null) {
                Node<T> n = cur.right;
                n.lock();
                cur.unlock();
                cur = n;
            }
            T e = cur.element;
            cur.unlock();
            return e;
        } finally {
            exit();
        }
    }

    public int size() {
        synchronized (sizeLock) {
            return size;
        }
    }

    @SuppressWarnings("unchecked")
    public Object[] snapshot() {
        beginExclusive();
        try {
            int n;
            synchronized (sizeLock) {
                n = size;
            }
            Object[] out = new Object[n];
            Node<T>[] stack = (Node<T>[]) new Node[n];
            int top = 0;
            int idx = 0;
            Node<T> cur = head.right;
            while (cur != null || top > 0) {
                while (cur != null) {
                    stack[top++] = cur;
                    cur = cur.left;
                }
                cur = stack[--top];
                out[idx++] = cur.element;
                cur = cur.right;
            }
            return out;
        } finally {
            endExclusive();
        }
    }

    // ---- internal helpers ----

    private static void checkNonNull(Object o) {
        if (o == null) {
            throw new NullPointerException("null element");
        }
    }

    private void incrementSize() {
        synchronized (sizeLock) {
            size++;
        }
    }

    private void decrementSize() {
        synchronized (sizeLock) {
            size--;
        }
    }

    // Shared entry: blocks only while a snapshot holds the gate exclusively.
    private void enter() {
        boolean interrupted = false;
        synchronized (gate) {
            while (exclusive) {
                interrupted |= waitUninterruptibly(gate);
            }
            active++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void exit() {
        synchronized (gate) {
            active--;
            if (active == 0) {
                gate.notifyAll();
            }
        }
    }

    private void beginExclusive() {
        boolean interrupted = false;
        synchronized (gate) {
            while (exclusive) {
                interrupted |= waitUninterruptibly(gate);
            }
            exclusive = true;
            while (active > 0) {
                interrupted |= waitUninterruptibly(gate);
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void endExclusive() {
        synchronized (gate) {
            exclusive = false;
            gate.notifyAll();
        }
    }

    // Must be called while holding m's monitor.
    private static boolean waitUninterruptibly(Object m) {
        try {
            m.wait();
            return false;
        } catch (InterruptedException e) {
            return true;
        }
    }

    private static final class Node<T> {
        T element;
        Node<T> left;
        Node<T> right;
        private boolean locked; // protected by this node's monitor

        Node(T element) {
            this.element = element;
        }

        // Per-node lock built on the intrinsic monitor, supporting hand-over-hand locking.
        void lock() {
            boolean interrupted = false;
            synchronized (this) {
                while (locked) {
                    interrupted |= waitUninterruptibly(this);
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
}

interface Order<T> {
    int compare(T left, T right);
}

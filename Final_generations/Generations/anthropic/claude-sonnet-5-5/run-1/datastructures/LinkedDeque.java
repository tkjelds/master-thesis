@LinkedDeque.ThreadSafe
public class LinkedDeque<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        final T value;
        volatile Node<T> prev;
        volatile Node<T> next;
        volatile boolean removed;

        Node(T value) {
            this.value = value;
        }
    }

    private final Node<T> head = new Node<T>(null);
    private final Node<T> tail = new Node<T>(null);

    private final Object sizeLock = new Object();
    private int count = 0;

    private final Object waitLock = new Object();
    private volatile int waiters = 0;

    public LinkedDeque() {
        head.next = tail;
        tail.prev = head;
    }

    private void changeSize(int delta) {
        synchronized (sizeLock) {
            count += delta;
        }
    }

    private void signalWaiters() {
        if (waiters > 0) {
            synchronized (waitLock) {
                waitLock.notifyAll();
            }
        }
    }

    public void addFirst(T value) {
        if (value == null) {
            throw new NullPointerException();
        }
        Node<T> node = new Node<T>(value);
        synchronized (head) {
            Node<T> n = head.next;
            synchronized (n) {
                node.prev = head;
                node.next = n;
                head.next = node;
                n.prev = node;
                changeSize(1);
            }
        }
        signalWaiters();
    }

    public void addLast(T value) {
        if (value == null) {
            throw new NullPointerException();
        }
        Node<T> node = new Node<T>(value);
        while (true) {
            Node<T> p = tail.prev;
            synchronized (p) {
                synchronized (tail) {
                    if (!p.removed && p.next == tail) {
                        node.prev = p;
                        node.next = tail;
                        p.next = node;
                        tail.prev = node;
                        changeSize(1);
                        break;
                    }
                }
            }
        }
        signalWaiters();
    }

    // Returns null if the deque is empty.
    public T pollFirst() {
        synchronized (head) {
            Node<T> n = head.next;
            if (n == tail) {
                return null;
            }
            synchronized (n) {
                Node<T> m = n.next;
                synchronized (m) {
                    head.next = m;
                    m.prev = head;
                    n.removed = true;
                    changeSize(-1);
                    return n.value;
                }
            }
        }
    }

    // Returns null if the deque is empty.
    public T pollLast() {
        while (true) {
            Node<T> p = tail.prev;
            if (p == head) {
                return null;
            }
            Node<T> pp = p.prev;
            synchronized (pp) {
                synchronized (p) {
                    synchronized (tail) {
                        if (!pp.removed && !p.removed && pp.next == p && p.next == tail) {
                            pp.next = tail;
                            tail.prev = pp;
                            p.removed = true;
                            changeSize(-1);
                            return p.value;
                        }
                    }
                }
            }
        }
    }

    // Blocks until an element is available.
    public T takeFirst() throws InterruptedException {
        T r = pollFirst();
        if (r != null) {
            return r;
        }
        synchronized (waitLock) {
            waiters++;
            try {
                while ((r = pollFirst()) == null) {
                    waitLock.wait();
                }
                return r;
            } finally {
                waiters--;
            }
        }
    }

    // Blocks until an element is available.
    public T takeLast() throws InterruptedException {
        T r = pollLast();
        if (r != null) {
            return r;
        }
        synchronized (waitLock) {
            waiters++;
            try {
                while ((r = pollLast()) == null) {
                    waitLock.wait();
                }
                return r;
            } finally {
                waiters--;
            }
        }
    }

    // Returns null if empty.
    public T peekFirst() {
        synchronized (head) {
            Node<T> n = head.next;
            return n == tail ? null : n.value;
        }
    }

    // Returns null if empty.
    public T peekLast() {
        while (true) {
            Node<T> p = tail.prev;
            if (p == head) {
                return null;
            }
            synchronized (p) {
                synchronized (tail) {
                    if (!p.removed && p.next == tail) {
                        return p.value;
                    }
                }
            }
        }
    }

    public boolean isEmpty() {
        synchronized (head) {
            return head.next == tail;
        }
    }

    public int size() {
        synchronized (sizeLock) {
            return count;
        }
    }
}

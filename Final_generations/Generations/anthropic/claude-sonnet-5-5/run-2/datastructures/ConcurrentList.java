import java.io.Serializable;

@ConcurrentList.ThreadSafe
public class ConcurrentList<E> {
    @interface ThreadSafe {}


    private static final class Node {
        Object value;
        Node next;
        private boolean locked; // guarded by this node's monitor

        Node(Object value) {
            this.value = value;
        }

        // Exclusive lock built from the intrinsic monitor + wait/notifyAll.
        void lock() {
            boolean interrupted = false;
            synchronized (this) {
                while (locked) {
                    try {
                        this.wait();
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
                this.notifyAll();
            }
        }
    }

    private final Node head = new Node(null); // sentinel
    private final Object sizeLock = new Object();
    private volatile int size = 0;

    public ConcurrentList() {
    }

    private void changeSize(int delta) {
        synchronized (sizeLock) {
            size += delta;
        }
    }

    // Returns locked node at position index-1 (head if index == 0).
    // Throws IndexOutOfBoundsException if the list is too short (no locks held then).
    private Node lockPredecessor(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("Index: " + index);
        }
        Node pred = head;
        pred.lock();
        for (int i = 0; i < index; i++) {
            Node curr = pred.next;
            if (curr == null) {
                pred.unlock();
                throw new IndexOutOfBoundsException("Index: " + index);
            }
            curr.lock();
            pred.unlock();
            pred = curr;
        }
        return pred;
    }

    public void add(E element) {
        Node pred = head;
        pred.lock();
        while (true) {
            Node curr = pred.next;
            if (curr == null) {
                break;
            }
            curr.lock();
            pred.unlock();
            pred = curr;
        }
        Node n = new Node(element);
        pred.next = n;
        changeSize(1);
        pred.unlock();
    }

    public void add(int index, E element) {
        Node pred = lockPredecessor(index);
        Node n = new Node(element);
        n.next = pred.next;
        pred.next = n;
        changeSize(1);
        pred.unlock();
    }

    @SuppressWarnings("unchecked")
    public E get(int index) {
        Node pred = lockPredecessor(index);
        Node curr = pred.next;
        if (curr == null) {
            pred.unlock();
            throw new IndexOutOfBoundsException("Index: " + index);
        }
        curr.lock();
        pred.unlock();
        try {
            return (E) curr.value;
        } finally {
            curr.unlock();
        }
    }

    @SuppressWarnings("unchecked")
    public E set(int index, E element) {
        Node pred = lockPredecessor(index);
        Node curr = pred.next;
        if (curr == null) {
            pred.unlock();
            throw new IndexOutOfBoundsException("Index: " + index);
        }
        curr.lock();
        pred.unlock();
        try {
            E old = (E) curr.value;
            curr.value = element;
            return old;
        } finally {
            curr.unlock();
        }
    }

    @SuppressWarnings("unchecked")
    public E remove(int index) {
        Node pred = lockPredecessor(index);
        Node curr = pred.next;
        if (curr == null) {
            pred.unlock();
            throw new IndexOutOfBoundsException("Index: " + index);
        }
        curr.lock();
        E old = (E) curr.value;
        pred.next = curr.next;
        changeSize(-1);
        curr.unlock();
        pred.unlock();
        return old;
    }

    private static boolean same(Object a, Object b) {
        return a == null ? b == null : a.equals(b);
    }

    public boolean remove(Object o) {
        Node pred = head;
        pred.lock();
        while (true) {
            Node curr = pred.next;
            if (curr == null) {
                pred.unlock();
                return false;
            }
            curr.lock();
            if (same(o, curr.value)) {
                pred.next = curr.next;
                changeSize(-1);
                curr.unlock();
                pred.unlock();
                return true;
            }
            pred.unlock();
            pred = curr;
        }
    }

    public int indexOf(Object o) {
        Node pred = head;
        pred.lock();
        int idx = 0;
        while (true) {
            Node curr = pred.next;
            if (curr == null) {
                pred.unlock();
                return -1;
            }
            curr.lock();
            pred.unlock();
            if (same(o, curr.value)) {
                curr.unlock();
                return idx;
            }
            pred = curr;
            idx++;
        }
    }

    public boolean contains(Object o) {
        return indexOf(o) >= 0;
    }

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    // Locks every node from head to the end, in order. Returns the element count.
    private int lockAll() {
        Node n = head;
        n.lock();
        int count = 0;
        while (true) {
            Node nx = n.next;
            if (nx == null) {
                break;
            }
            nx.lock();
            n = nx;
            count++;
        }
        return count;
    }

    private void unlockFrom(Node start) {
        Node n = start;
        while (n != null) {
            Node nx = n.next;
            n.unlock();
            n = nx;
        }
    }

    public void clear() {
        int count = lockAll();
        Node first = head.next;
        head.next = null;
        changeSize(-count);
        head.unlock();
        unlockFrom(first);
    }

    // Atomic snapshot of the contents.
    public Object[] toArray() {
        int count = lockAll();
        Object[] result = new Object[count];
        Node n = head.next;
        int i = 0;
        while (n != null) {
            result[i++] = n.value;
            n = n.next;
        }
        unlockFrom(head);
        return result;
    }

    @Override
    public String toString() {
        Object[] a = toArray();
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < a.length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(String.valueOf(a[i]));
        }
        return sb.append(']').toString();
    }
}

import java.util.NoSuchElementException;

@ConcurrentList.ThreadSafe
public class ConcurrentList<E> {
    @interface ThreadSafe {}


    // Fine-grained locking: each node has its own lock, built from an intrinsic
    // monitor plus a flag with wait/notifyAll. Traversal uses hand-over-hand
    // (lock coupling), so operations on different parts of the list can proceed
    // concurrently. Locks are always acquired in list order, so no deadlock.

    private static final class Node<T> {
        T value;
        Node<T> next;
        boolean locked; // guarded by this node's monitor

        Node(T value) {
            this.value = value;
        }
    }

    private final Node<E> head = new Node<E>(null); // sentinel
    private final Object sizeLock = new Object();
    private volatile int size = 0; // writes guarded by sizeLock

    private static void lock(Node<?> n) {
        boolean interrupted = false;
        synchronized (n) {
            while (n.locked) {
                try {
                    n.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            n.locked = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void unlock(Node<?> n) {
        synchronized (n) {
            n.locked = false;
            n.notifyAll();
        }
    }

    private void changeSize(int delta) {
        synchronized (sizeLock) {
            size = size + delta;
        }
    }

    // Returns the locked node at position index-1 (head sentinel for index 0).
    // Throws (holding no locks) if index is beyond the end of the list.
    private Node<E> locate(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("Index: " + index);
        }
        Node<E> pred = head;
        lock(pred);
        for (int k = 0; k < index; k++) {
            Node<E> curr = pred.next;
            if (curr == null) {
                unlock(pred);
                throw new IndexOutOfBoundsException("Index: " + index);
            }
            lock(curr);
            unlock(pred);
            pred = curr;
        }
        return pred;
    }

    public void add(E element) {
        if (element == null) {
            throw new NullPointerException();
        }
        Node<E> pred = head;
        lock(pred);
        while (true) {
            Node<E> curr = pred.next;
            if (curr == null) {
                break;
            }
            lock(curr);
            unlock(pred);
            pred = curr;
        }
        Node<E> n = new Node<E>(element);
        pred.next = n;
        changeSize(1);
        unlock(pred);
    }

    public void add(int index, E element) {
        if (element == null) {
            throw new NullPointerException();
        }
        Node<E> pred = locate(index);
        try {
            Node<E> n = new Node<E>(element);
            n.next = pred.next;
            pred.next = n;
            changeSize(1);
        } finally {
            unlock(pred);
        }
    }

    public E get(int index) {
        Node<E> pred = locate(index);
        Node<E> curr = pred.next;
        if (curr == null) {
            unlock(pred);
            throw new IndexOutOfBoundsException("Index: " + index);
        }
        lock(curr);
        unlock(pred);
        E v = curr.value;
        unlock(curr);
        return v;
    }

    public E set(int index, E element) {
        if (element == null) {
            throw new NullPointerException();
        }
        Node<E> pred = locate(index);
        Node<E> curr = pred.next;
        if (curr == null) {
            unlock(pred);
            throw new IndexOutOfBoundsException("Index: " + index);
        }
        lock(curr);
        unlock(pred);
        E old = curr.value;
        curr.value = element;
        unlock(curr);
        return old;
    }

    public E remove(int index) {
        Node<E> pred = locate(index);
        Node<E> curr = pred.next;
        if (curr == null) {
            unlock(pred);
            throw new IndexOutOfBoundsException("Index: " + index);
        }
        lock(curr);
        E v = curr.value;
        pred.next = curr.next;
        changeSize(-1);
        unlock(curr);
        unlock(pred);
        return v;
    }

    public boolean remove(Object o) {
        if (o == null) {
            return false;
        }
        Node<E> pred = head;
        lock(pred);
        while (true) {
            Node<E> curr = pred.next;
            if (curr == null) {
                unlock(pred);
                return false;
            }
            lock(curr);
            if (o.equals(curr.value)) {
                pred.next = curr.next;
                changeSize(-1);
                unlock(curr);
                unlock(pred);
                return true;
            }
            unlock(pred);
            pred = curr;
        }
    }

    public int indexOf(Object o) {
        if (o == null) {
            return -1;
        }
        int idx = 0;
        Node<E> pred = head;
        lock(pred);
        while (true) {
            Node<E> curr = pred.next;
            if (curr == null) {
                unlock(pred);
                return -1;
            }
            lock(curr);
            unlock(pred);
            if (o.equals(curr.value)) {
                unlock(curr);
                return idx;
            }
            idx++;
            pred = curr;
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

    // Removes all elements. Locks every node in order (waiting for any
    // in-flight operations ahead to leave), then detaches the whole chain.
    public void clear() {
        Node<E> pred = head;
        lock(pred);
        int count = 0;
        Node<E> curr = pred.next;
        Node<E> last = pred;
        while (curr != null) {
            lock(curr);
            count++;
            last = curr;
            curr = curr.next;
        }
        Node<E> first = head.next;
        head.next = null;
        if (count > 0) {
            changeSize(-count);
        }
        unlock(head);
        Node<E> n = first;
        while (n != null) {
            Node<E> nx = n.next;
            unlock(n);
            n = nx;
        }
    }

    // Weakly consistent copy of the contents, in list order.
    public Object[] toArray() {
        Object[] buf = new Object[16];
        int n = 0;
        Node<E> pred = head;
        lock(pred);
        while (true) {
            Node<E> curr = pred.next;
            if (curr == null) {
                unlock(pred);
                break;
            }
            lock(curr);
            unlock(pred);
            if (n == buf.length) {
                Object[] nb = new Object[n * 2];
                for (int i = 0; i < n; i++) {
                    nb[i] = buf[i];
                }
                buf = nb;
            }
            buf[n++] = curr.value;
            pred = curr;
        }
        Object[] res = new Object[n];
        for (int i = 0; i < n; i++) {
            res[i] = buf[i];
        }
        return res;
    }

    // Removes and returns the first element, or throws if empty.
    public E removeFirst() {
        Node<E> pred = head;
        lock(pred);
        Node<E> curr = pred.next;
        if (curr == null) {
            unlock(pred);
            throw new NoSuchElementException();
        }
        lock(curr);
        E v = curr.value;
        pred.next = curr.next;
        changeSize(-1);
        unlock(curr);
        unlock(pred);
        return v;
    }
}

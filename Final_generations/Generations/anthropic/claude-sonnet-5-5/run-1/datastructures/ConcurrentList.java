import java.lang.reflect.Array;

/**
 * A thread-safe linked list using hand-over-hand (lock-coupling) locking.
 *
 * Design:
 * - A sentinel head node is followed by the data nodes. The list ends where next == null.
 * - Each node has its own lock, implemented with a monitor plus a "locked" flag
 *   (synchronized blocks, wait, notifyAll). This lets a thread hold a node's lock
 *   after leaving the synchronized block, so locks can be coupled iteratively.
 * - Every operation starts at the head and acquires locks in list order, locking the
 *   next node before releasing the current one. Operations therefore cannot overtake
 *   each other, so each operation is linearizable. Its linearization point is
 *   effectively when it acquires the head lock.
 * - Operations on different parts of the list proceed in parallel, and there is no
 *   global lock.
 * - size(), toArray() and the other traversals are also hand-over-hand, so they
 *   return atomic snapshots.
 *
 * Policies (no operation blocks indefinitely):
 * - Invalid indexes throw IndexOutOfBoundsException.
 * - Null elements are rejected with NullPointerException.
 * - remove(Object) returns false if the element is absent.
 */
@ConcurrentList.ThreadSafe
public class ConcurrentList<E> {
    @interface ThreadSafe {}


    private static final class Node<E> {
        E value;
        Node<E> next;
        private boolean locked; // guarded by this node's monitor

        Node(E value) {
            this.value = value;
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

    private final Node<E> head = new Node<E>(null);

    public ConcurrentList() {
    }

    /** Appends element at the end of the list. */
    public void add(E element) {
        if (element == null) throw new NullPointerException();
        Node<E> pred = head;
        pred.lock();
        Node<E> curr = pred.next;
        while (curr != null) {
            curr.lock();
            pred.unlock();
            pred = curr;
            curr = pred.next;
        }
        Node<E> n = new Node<E>(element);
        pred.next = n;
        pred.unlock();
    }

    /** Inserts element at the front of the list. */
    public void addFirst(E element) {
        if (element == null) throw new NullPointerException();
        head.lock();
        Node<E> n = new Node<E>(element);
        n.next = head.next;
        head.next = n;
        head.unlock();
    }

    /** Inserts element at the given index (0..size inclusive). */
    public void add(int index, E element) {
        if (element == null) throw new NullPointerException();
        if (index < 0) throw new IndexOutOfBoundsException("Index: " + index);
        Node<E> pred = head;
        pred.lock();
        for (int i = 0; i < index; i++) {
            Node<E> nxt = pred.next;
            if (nxt == null) {
                pred.unlock();
                throw new IndexOutOfBoundsException("Index: " + index);
            }
            nxt.lock();
            pred.unlock();
            pred = nxt;
        }
        Node<E> n = new Node<E>(element);
        n.next = pred.next;
        pred.next = n;
        pred.unlock();
    }

    /** Returns the element at index. */
    public E get(int index) {
        if (index < 0) throw new IndexOutOfBoundsException("Index: " + index);
        Node<E> pred = head;
        pred.lock();
        for (int i = 0; i <= index; i++) {
            Node<E> nxt = pred.next;
            if (nxt == null) {
                pred.unlock();
                throw new IndexOutOfBoundsException("Index: " + index);
            }
            nxt.lock();
            pred.unlock();
            pred = nxt;
        }
        E v = pred.value;
        pred.unlock();
        return v;
    }

    /** Replaces element at index; returns the previous element. */
    public E set(int index, E element) {
        if (element == null) throw new NullPointerException();
        if (index < 0) throw new IndexOutOfBoundsException("Index: " + index);
        Node<E> pred = head;
        pred.lock();
        for (int i = 0; i <= index; i++) {
            Node<E> nxt = pred.next;
            if (nxt == null) {
                pred.unlock();
                throw new IndexOutOfBoundsException("Index: " + index);
            }
            nxt.lock();
            pred.unlock();
            pred = nxt;
        }
        E old = pred.value;
        pred.value = element;
        pred.unlock();
        return old;
    }

    /** Removes and returns element at index. */
    public E remove(int index) {
        if (index < 0) throw new IndexOutOfBoundsException("Index: " + index);
        Node<E> pred = head;
        pred.lock();
        for (int i = 0; i < index; i++) {
            Node<E> nxt = pred.next;
            if (nxt == null) {
                pred.unlock();
                throw new IndexOutOfBoundsException("Index: " + index);
            }
            nxt.lock();
            pred.unlock();
            pred = nxt;
        }
        Node<E> curr = pred.next;
        if (curr == null) {
            pred.unlock();
            throw new IndexOutOfBoundsException("Index: " + index);
        }
        curr.lock();
        pred.next = curr.next;
        E v = curr.value;
        curr.unlock();
        pred.unlock();
        return v;
    }

    /** Removes first occurrence of o; returns true if removed. */
    public boolean remove(Object o) {
        if (o == null) return false;
        Node<E> pred = head;
        pred.lock();
        Node<E> curr = pred.next;
        while (curr != null) {
            curr.lock();
            if (o.equals(curr.value)) {
                pred.next = curr.next;
                curr.unlock();
                pred.unlock();
                return true;
            }
            pred.unlock();
            pred = curr;
            curr = pred.next;
        }
        pred.unlock();
        return false;
    }

    /** Returns the index of the first occurrence of o, or -1. */
    public int indexOf(Object o) {
        if (o == null) return -1;
        int idx = 0;
        Node<E> pred = head;
        pred.lock();
        Node<E> curr = pred.next;
        while (curr != null) {
            curr.lock();
            pred.unlock();
            pred = curr;
            if (o.equals(pred.value)) {
                pred.unlock();
                return idx;
            }
            idx++;
            curr = pred.next;
        }
        pred.unlock();
        return -1;
    }

    public boolean contains(Object o) {
        return indexOf(o) >= 0;
    }

    /** Atomic size (computed by a lock-coupled traversal). */
    public int size() {
        int count = 0;
        Node<E> pred = head;
        pred.lock();
        Node<E> curr = pred.next;
        while (curr != null) {
            curr.lock();
            pred.unlock();
            pred = curr;
            count++;
            curr = pred.next;
        }
        pred.unlock();
        return count;
    }

    public boolean isEmpty() {
        head.lock();
        boolean empty = head.next == null;
        head.unlock();
        return empty;
    }

    /** Removes all elements. */
    public void clear() {
        head.lock();
        head.next = null;
        head.unlock();
    }

    /** Returns an atomic snapshot of the list contents. */
    public Object[] toArray() {
        Object[] buf = new Object[16];
        int n = 0;
        Node<E> pred = head;
        pred.lock();
        Node<E> curr = pred.next;
        while (curr != null) {
            curr.lock();
            pred.unlock();
            pred = curr;
            if (n == buf.length) {
                Object[] nb = new Object[n * 2];
                for (int i = 0; i < n; i++) nb[i] = buf[i];
                buf = nb;
            }
            buf[n++] = pred.value;
            curr = pred.next;
        }
        pred.unlock();
        Object[] result = new Object[n];
        for (int i = 0; i < n; i++) result[i] = buf[i];
        return result;
    }

    @Override
    public String toString() {
        Object[] a = toArray();
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < a.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(a[i]);
        }
        return sb.append(']').toString();
    }
}

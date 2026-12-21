import java.io.Serializable;

@ConcurrentStack.ThreadSafe
public class ConcurrentStack<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        final T value;
        final Node<T> next;

        Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }

    // Guards top and count. All critical sections are O(1).
    private final Object lock = new Object();
    private Node<T> top;
    private int count;

    public ConcurrentStack() {
        top = null;
        count = 0;
    }

    /**
     * Pushes an element on the stack. The stack is unbounded, so this never blocks
     * for capacity. Null elements are rejected.
     */
    public void push(T value) {
        if (value == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (lock) {
            top = new Node<T>(value, top);
            count++;
            // Wake up threads blocked in pop(). notifyAll is used so that a
            // notification is never lost to a waiter that was interrupted.
            lock.notifyAll();
        }
    }

    /**
     * Removes and returns the top element. If the stack is empty, blocks until
     * an element becomes available.
     */
    public T pop() throws InterruptedException {
        synchronized (lock) {
            while (top == null) {
                lock.wait();
            }
            return unlinkTop();
        }
    }

    /**
     * Removes and returns the top element, or returns null immediately if the
     * stack is empty.
     */
    public T tryPop() {
        synchronized (lock) {
            if (top == null) {
                return null;
            }
            return unlinkTop();
        }
    }

    /**
     * Returns the top element without removing it, or null if empty.
     */
    public T peek() {
        synchronized (lock) {
            return top == null ? null : top.value;
        }
    }

    public boolean isEmpty() {
        synchronized (lock) {
            return top == null;
        }
    }

    public int size() {
        synchronized (lock) {
            return count;
        }
    }

    // Must be called while holding lock and with top != null.
    private T unlinkTop() {
        Node<T> n = top;
        top = n.next;
        count--;
        return n.value;
    }
}

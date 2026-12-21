@ConcurrentStack.ThreadSafe
public class ConcurrentStack<T> {
    @interface ThreadSafe {}


    private static final class Node<E> {
        final E value;
        final Node<E> next;

        Node(E value, Node<E> next) {
            this.value = value;
            this.next = next;
        }
    }

    // Lock guarding only the top-of-stack state. Critical sections are O(1)
    // and no allocation or other work is done while holding it, except for
    // linking the node.
    private final Object lock = new Object();

    private Node<T> top;   // guarded by lock
    private int count;     // guarded by lock

    // Policy: null elements are rejected so that null can signal "empty"
    // in non-blocking operations.

    public void push(T value) {
        if (value == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (lock) {
            top = new Node<T>(value, top);
            count++;
            // Wake blocked poppers; each rechecks the condition in a while loop.
            lock.notifyAll();
        }
    }

    // Blocks while the stack is empty until an element becomes available.
    public T pop() throws InterruptedException {
        synchronized (lock) {
            while (top == null) {
                lock.wait();
            }
            return unlinkTop();
        }
    }

    // Waits up to timeoutMillis for an element; returns null on timeout.
    public T pop(long timeoutMillis) throws InterruptedException {
        if (timeoutMillis < 0) {
            throw new IllegalArgumentException("timeout must be non-negative");
        }
        long deadline = System.currentTimeMillis() + timeoutMillis;
        synchronized (lock) {
            while (top == null) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    return null;
                }
                lock.wait(remaining);
            }
            return unlinkTop();
        }
    }

    // Non-blocking pop; returns null if the stack is empty.
    public T tryPop() {
        synchronized (lock) {
            if (top == null) {
                return null;
            }
            return unlinkTop();
        }
    }

    // Returns the top element without removing it, or null if empty.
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

import java.util.NoSuchElementException;
// Note: java.util.NoSuchElementException is the only non-primitive import.

@ConcurrentStack.ThreadSafe
public class ConcurrentStack<T> {
    @interface ThreadSafe {}


    // Immutable node: safe to read without holding the lock once published via volatile top.
    private static final class Node<T> {
        final T value;
        final Node<T> next;

        Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }

    // Guards all mutations of top/size/waiting. Critical sections are O(1) and tiny.
    private final Object lock = new Object();

    private volatile Node<T> top = null;
    private volatile int size = 0;
    private int waiting = 0; // number of threads blocked in pop(), guarded by lock

    // Pushes a value; never blocks (unbounded stack).
    public void push(T value) {
        if (value == null) {
            throw new NullPointerException("null elements not permitted");
        }
        Node<T> n;
        synchronized (lock) {
            n = new Node<T>(value, top);
            top = n;
            size = size + 1;
            if (waiting > 0) {
                lock.notifyAll();
            }
        }
    }

    // Pops the top value, blocking while the stack is empty.
    public T pop() throws InterruptedException {
        synchronized (lock) {
            while (top == null) {
                waiting++;
                try {
                    lock.wait();
                } finally {
                    waiting--;
                }
            }
            Node<T> n = top;
            top = n.next;
            size = size - 1;
            return n.value;
        }
    }

    // Pops the top value, or returns null immediately if the stack is empty.
    public T tryPop() {
        synchronized (lock) {
            Node<T> n = top;
            if (n == null) {
                return null;
            }
            top = n.next;
            size = size - 1;
            return n.value;
        }
    }

    // Pops the top value, or throws NoSuchElementException if empty.
    public T popOrThrow() {
        T v = tryPop();
        if (v == null) {
            throw new NoSuchElementException("stack is empty");
        }
        return v;
    }

    // Returns the top value without removing it, or null if empty. Lock-free read.
    public T peek() {
        Node<T> n = top;
        return n == null ? null : n.value;
    }

    public boolean isEmpty() {
        return top == null;
    }

    public int size() {
        return size;
    }
}

@ConcurrentDeque.ThreadSafe
public class ConcurrentDeque<T> {
    @interface ThreadSafe {}

    private final T[] elements;
    private int head = 0;
    private int tail = 0;
    private volatile int size = 0;

    @SuppressWarnings("unchecked")
    public ConcurrentDeque(int capacity) {
        elements = (T[]) new Object[capacity];
    }

    public synchronized void addFirst(T element) {
        if (size == elements.length) {
            grow();
        }
        head = (head - 1 + elements.length) % elements.length;
        elements[head] = element;
        size++;
    }

    public synchronized T removeFirst() {
        if (size == 0) {
            throw new IllegalStateException("Deque is empty");
        }
        T element = elements[head];
        head = (head + 1) % elements.length;
        size--;
        return element;
    }

    public synchronized void addLast(T element) {
        if (size == elements.length) {
            grow();
        }
        elements[tail] = element;
        tail = (tail + 1) % elements.length;
        size++;
    }

    public synchronized T removeLast() {
        if (size == 0) {
            throw new IllegalStateException("Deque is empty");
        }
        tail = (tail - 1 + elements.length) % elements.length;
        T element = elements[tail];
        size--;
        return element;
    }

    public synchronized int size() {
        return size;
    }

    @SuppressWarnings("unchecked")
    private void grow() {
        int newCapacity = elements.length * 2;
        T[] newElements = (T[]) new Object[newCapacity];
        for (int i = 0, j = head; i < size; i++) {
            newElements[i] = elements[j];
            j = (j + 1) % elements.length;
        }
        elements = newElements;
        head = 0;
        tail = size;
    }

    public static void main(String[] args) {
        // Example usage
        ConcurrentDeque<Integer> deque = new ConcurrentDeque<>(10);
        deque.addFirst(1);
        deque.addLast(2);
        System.out.println(deque.removeFirst()); // Output: 1
        System.out.println(deque.removeLast());  // Output: 2
    }
}

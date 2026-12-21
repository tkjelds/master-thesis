@ThreadSafeQueue.ThreadSafe
class ThreadSafeQueue {
    @interface ThreadSafe {}

    private final int capacity;
    private int size = 0;
    private Object[] elements;

    public ThreadSafeQueue(int capacity) {
        this.capacity = capacity;
        this.elements = new Object[capacity];
    }

    public synchronized boolean enqueue(Object element) {
        while (isFull()) {
            try {
                wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        elements[size++] = element;
        notifyAll();
        return true;
    }

    public synchronized Object dequeue() {
        while (isEmpty()) {
            try {
                wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        Object element = elements[0];
        System.arraycopy(elements, 1, elements, 0, --size);
        notifyAll();
        return element;
    }

    public synchronized int size() {
        return size;
    }

    private boolean isFull() {
        return size == capacity;
    }

    private boolean isEmpty() {
        return size == 0;
    }
}

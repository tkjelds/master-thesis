@ConcurrentDeque.ThreadSafe
public class ConcurrentDeque {
    @interface ThreadSafe {}

    private final Object[] elements;
    private int head = 0, tail = 0;

    public ConcurrentDeque(int capacity) {
        elements = new Object[capacity];
    }

    public synchronized void addFirst(Object elem) throws InterruptedException {
        while (isFull()) wait();
        elements[head = ((head - 1 + elements.length) % elements.length)] = elem;
        notifyAll();
    }

    public synchronized void addLast(Object elem) throws InterruptedException {
        while (isFull()) wait();
        elements[tail = (tail + 1) % elements.length] = elem;
        notifyAll();
    }

    public synchronized Object removeFirst() throws InterruptedException {
        while (isEmpty()) wait();
        Object elem = elements[head];
        elements[head = (head + 1) % elements.length] = null;
        notifyAll();
        return elem;
    }

    public synchronized Object removeLast() throws InterruptedException {
        while (isEmpty()) wait();
        int t = tail;
        Object elem = elements[--t];
        if (t == 0) t = elements.length - 1;
        else --t;
        elements[tail = (elements.length + t) % elements.length] = null;
        notifyAll();
        return elem;
    }

    public synchronized Object peekFirst() {
        if (isEmpty()) return null;
        return elements[head];
    }

    public synchronized Object peekLast() {
        if (isEmpty()) return null;
        int t = tail;
        if (--t == -1) t = elements.length - 1;
        return elements[t];
    }

    private synchronized boolean isFull() {
        return (tail + 1) % elements.length == head;
    }

    private synchronized boolean isEmpty() {
        return tail == head;
    }
}

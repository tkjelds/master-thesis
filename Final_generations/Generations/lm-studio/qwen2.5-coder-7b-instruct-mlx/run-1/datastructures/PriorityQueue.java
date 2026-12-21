@PriorityQueue.ThreadSafe
public class PriorityQueue {
    @interface ThreadSafe {}

    private static final int MAX_SIZE = 100;
    
    private volatile int[] elements;
    private volatile int size;

    public PriorityQueue() {
        this.elements = new int[MAX_SIZE];
        this.size = 0;
    }

    public synchronized void push(int item) throws InterruptedException {
        while (size >= MAX_SIZE) {
            wait();
        }
        elements[size++] = item;
        notifyAll();
    }

    public synchronized int pop() throws InterruptedException {
        while (size == 0) {
            wait();
        }
        int item = elements[--size];
        notifyAll();
        return item;
    }

    public synchronized boolean isEmpty() {
        return size == 0;
    }
}

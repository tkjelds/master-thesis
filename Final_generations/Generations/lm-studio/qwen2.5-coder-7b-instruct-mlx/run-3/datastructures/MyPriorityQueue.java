@MyPriorityQueue.ThreadSafe
public class MyPriorityQueue {
    @interface ThreadSafe {}

    private int capacity;
    private int size;
    private int[] elements;

    public MyPriorityQueue(int capacity) {
        this.capacity = capacity;
        this.size = 0;
        this.elements = new int[capacity];
    }

    public synchronized void enqueue(int element) {
        while (size == capacity) {
            try {
                wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        int i = size;
        elements[i] = element;
        while (i > 0 && elements[i] < elements[(i - 1) / 2]) {
            swap(i, (i - 1) / 2);
            i = (i - 1) / 2;
        }
        size++;
        notifyAll();
    }

    public synchronized int dequeue() {
        while (size == 0) {
            try {
                wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        int root = elements[0];
        elements[0] = elements[size - 1];
        size--;
        heapify(0);
        notifyAll();
        return root;
    }

    private void heapify(int i) {
        int smallest = i;
        int left = 2 * i + 1;
        int right = 2 * i + 2;

        if (left < size && elements[left] < elements[smallest]) {
            smallest = left;
        }
        if (right < size && elements[right] < elements[smallest]) {
            smallest = right;
        }
        if (smallest != i) {
            swap(i, smallest);
            heapify(smallest);
        }
    }

    private void swap(int i, int j) {
        int temp = elements[i];
        elements[i] = elements[j];
        elements[j] = temp;
    }

    public synchronized int size() {
        return size;
    }
}

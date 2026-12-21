@PriorityQueue.ThreadSafe
public class PriorityQueue {
    @interface ThreadSafe {}

    private int[] queue;
    private int size;
    private int capacity;

    public PriorityQueue(int capacity) {
        this.capacity = capacity;
        queue = new int[capacity];
        size = 0;
    }

    public synchronized void insert(int value) {
        if (size == capacity) {
            throw new IllegalStateException("Queue is full");
        }
        int i = size;
        while (i > 0 && queue[(i - 1) / 2] < value) {
            queue[i] = queue[(i - 1) / 2];
            i = (i - 1) / 2;
        }
        queue[i] = value;
        size++;
    }

    public synchronized int remove() {
        if (size == 0) {
            throw new IllegalStateException("Queue is empty");
        }
        int result = queue[0];
        size--;
        int i = 0;
        while (i * 2 + 1 < size) {
            int leftChildIndex = i * 2 + 1;
            int rightChildIndex = i * 2 + 2;
            int childToSwap = leftChildIndex;
            if (rightChildIndex < size && queue[rightChildIndex] > queue[leftChildIndex]) {
                childToSwap = rightChildIndex;
            }
            if (queue[childToSwap] > queue[i]) {
                int temp = queue[i];
                queue[i] = queue[childToSwap];
                queue[childToSwap] = temp;
                i = childToSwap;
            } else {
                break;
            }
        }
        return result;
    }

    public synchronized int peek() {
        if (size == 0) {
            throw new IllegalStateException("Queue is empty");
        }
        return queue[0];
    }

    public synchronized boolean isEmpty() {
        return size == 0;
    }
}

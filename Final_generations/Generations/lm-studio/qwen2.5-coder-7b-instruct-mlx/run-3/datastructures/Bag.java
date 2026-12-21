@Bag.ThreadSafe
public class Bag {
    @interface ThreadSafe {}

    private int[] elements;
    private int size;

    public Bag(int capacity) {
        this.elements = new int[capacity];
        this.size = 0;
    }

    public synchronized void add(int element) {
        if (size == elements.length) {
            throw new IllegalStateException("Bag is full");
        }
        elements[size++] = element;
    }

    public synchronized int remove() {
        if (size == 0) {
            throw new IllegalStateException("Bag is empty");
        }
        int element = elements[--size];
        elements[size] = 0; // Clear the reference
        return element;
    }

    public synchronized int size() {
        return size;
    }
}

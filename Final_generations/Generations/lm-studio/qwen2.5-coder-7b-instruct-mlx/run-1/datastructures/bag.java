@Bag.ThreadSafe
class Bag<T> {
    @interface ThreadSafe {}

    private T[] elements;
    private int size;

    public Bag(int capacity) {
        elements = (T[]) new Object[capacity];
        size = 0;
    }

    public synchronized void add(T item) {
        while (size == elements.length) {
            try {
                wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        elements[size++] = item;
        notifyAll();
    }

    public synchronized T remove() {
        while (size == 0) {
            try {
                wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        T item = elements[--size];
        notifyAll();
        return item;
    }

    public synchronized boolean contains(T item) {
        for (int i = 0; i < size; i++) {
            if (elements[i].equals(item)) {
                return true;
            }
        }
        return false;
    }

    public synchronized int size() {
        return size;
    }

    public synchronized boolean isEmpty() {
        return size == 0;
    }
}

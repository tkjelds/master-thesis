@ConcurrentCollection.ThreadSafe
public class ConcurrentCollection<T> {
    @interface ThreadSafe {}

    private T[] elements;
    private int size;
    private final Object lock;

    @SuppressWarnings("unchecked")
    public ConcurrentCollection(int capacity) {
        elements = (T[]) new Object[capacity];
        size = 0;
        lock = new Object();
    }

    public void add(T element) {
        synchronized (lock) {
            while (size == elements.length) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            elements[size++] = element;
            lock.notifyAll();
        }
    }

    public boolean remove(T element) {
        synchronized (lock) {
            for (int i = 0; i < size; i++) {
                if (elements[i].equals(element)) {
                    while (i + 1 < size) {
                        elements[i] = elements[i + 1];
                        i++;
                    }
                    size--;
                    lock.notifyAll();
                    return true;
                }
            }
            return false;
        }
    }

    public T get(int index) {
        synchronized (lock) {
            while (index < 0 || index >= size) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return elements[index];
        }
    }

    public int size() {
        synchronized (lock) {
            return size;
        }
    }

    public boolean isEmpty() {
        synchronized (lock) {
            return size == 0;
        }
    }

    public void clear() {
        synchronized (lock) {
            while (size > 0) {
                elements[--size] = null;
            }
            lock.notifyAll();
        }
    }
}

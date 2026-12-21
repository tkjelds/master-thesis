@Bag.ThreadSafe
public class Bag {
    @interface ThreadSafe {}

    private Object[] items;
    private int size;
    
    public Bag(int capacity) {
        items = new Object[capacity];
        size = 0;
    }
    
    public synchronized void add(Object item) {
        if (size >= items.length) {
            throw new IllegalStateException("Bag is full");
        }
        items[size++] = item;
    }
    
    public synchronized Object remove() {
        if (size == 0) {
            throw new IllegalStateException("Bag is empty");
        }
        Object item = items[--size];
        items[size] = null;
        return item;
    }
    
    public synchronized int size() {
        return size;
    }
}

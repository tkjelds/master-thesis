@ConcurrentSet.ThreadSafe
public class ConcurrentSet<E> {
    @interface ThreadSafe {}

    private final HashSet<E> set = new HashSet<>();

    public synchronized void add(E element) {
        if (!set.contains(element)) {
            set.add(element);
            notifyAll();
        }
    }

    public synchronized boolean remove(E element) {
        if (set.contains(element)) {
            set.remove(element);
            notifyAll();
            return true;
        }
        return false;
    }

    public synchronized boolean contains(E element) {
        return set.contains(element);
    }

    public synchronized int size() {
        return set.size();
    }

    public synchronized void clear() {
        set.clear();
        notifyAll();
    }
}

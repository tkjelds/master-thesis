@ConcurrentSet.ThreadSafe
public class ConcurrentSet {
    @interface ThreadSafe {}

    private final Object[] buckets;
    private final int capacity;

    public ConcurrentSet(int capacity) {
        this.capacity = capacity;
        this.buckets = new Object[capacity];
    }

    public boolean add(Object element) {
        int index = hash(element);
        synchronized (getLock(index)) {
            if (!containsAt(index, element)) {
                buckets[index] = element;
                return true;
            }
        }
        return false;
    }

    public boolean remove(Object element) {
        int index = hash(element);
        synchronized (getLock(index)) {
            if (containsAt(index, element)) {
                buckets[index] = null;
                return true;
            }
        }
        return false;
    }

    public boolean contains(Object element) {
        int index = hash(element);
        synchronized (getLock(index)) {
            return containsAt(index, element);
        }
    }

    public int size() {
        int count = 0;
        for (Object bucket : buckets) {
            synchronized (getLock(indexOfBucket(bucket))) {
                if (bucket != null) {
                    count++;
                }
            }
        }
        return count;
    }

    private int hash(Object element) {
        return Math.abs(element.hashCode()) % capacity;
    }

    private Object getLock(int index) {
        return buckets[index];
    }

    private int indexOfBucket(Object bucket) {
        for (int i = 0; i < capacity; i++) {
            if (buckets[i] == bucket) {
                return i;
            }
        }
        throw new IllegalStateException("Bucket not found");
    }

    private boolean containsAt(int index, Object element) {
        return buckets[index] != null && buckets[index].equals(element);
    }
}

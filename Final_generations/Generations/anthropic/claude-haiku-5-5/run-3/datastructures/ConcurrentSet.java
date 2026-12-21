@ConcurrentSet.ThreadSafe
public final class ConcurrentSet<T> {
    @interface ThreadSafe {}


    private static final int BUCKET_COUNT = 64;

    private static final class Node<T> {
        final T value;
        Node<T> next;

        Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }

    private static final class Bucket<T> {
        Node<T> head;
        int count;
    }

    private final Bucket<T>[] buckets;

    @SuppressWarnings("unchecked")
    public ConcurrentSet() {
        buckets = (Bucket<T>[]) new Bucket[BUCKET_COUNT];
        for (int i = 0; i < BUCKET_COUNT; i++) {
            buckets[i] = new Bucket<T>();
        }
    }

    /**
     * Adds the element if it is not already present.
     * Never blocks on a full structure (the set is unbounded).
     * Throws NullPointerException if element is null.
     *
     * @return true if the element was added, false if it was already present
     */
    public boolean add(T element) {
        if (element == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Bucket<T> b = bucketFor(element);
        synchronized (b) {
            for (Node<T> n = b.head; n != null; n = n.next) {
                if (n.value.equals(element)) {
                    return false;
                }
            }
            b.head = new Node<T>(element, b.head);
            b.count++;
            return true;
        }
    }

    /**
     * Removes the element if present.
     * Throws NullPointerException if element is null.
     *
     * @return true if the element was removed, false if it was not present
     */
    public boolean remove(T element) {
        if (element == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Bucket<T> b = bucketFor(element);
        synchronized (b) {
            Node<T> prev = null;
            Node<T> cur = b.head;
            while (cur != null) {
                if (cur.value.equals(element)) {
                    if (prev == null) {
                        b.head = cur.next;
                    } else {
                        prev.next = cur.next;
                    }
                    b.count--;
                    return true;
                }
                prev = cur;
                cur = cur.next;
            }
            return false;
        }
    }

    /**
     * Returns true if the element is present.
     * Throws NullPointerException if element is null.
     */
    public boolean contains(T element) {
        if (element == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Bucket<T> b = bucketFor(element);
        synchronized (b) {
            for (Node<T> n = b.head; n != null; n = n.next) {
                if (n.value.equals(element)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Returns the number of elements. The result is an atomic snapshot:
     * all bucket locks are held simultaneously (acquired in index order)
     * while the counts are summed.
     */
    public int size() {
        return sizeFrom(0, 0);
    }

    /** Returns true if the set has no elements (atomic snapshot, as with size()). */
    public boolean isEmpty() {
        return size() == 0;
    }

    /** Removes all elements atomically with respect to other operations. */
    public void clear() {
        clearFrom(0);
    }

    private int sizeFrom(int index, int accumulated) {
        if (index == buckets.length) {
            return accumulated;
        }
        Bucket<T> b = buckets[index];
        synchronized (b) {
            // Lock i stays held for the rest of this call, so b.count cannot
            // change after it is read; at the innermost frame all locks are held.
            return sizeFrom(index + 1, accumulated + b.count);
        }
    }

    private void clearFrom(int index) {
        if (index == buckets.length) {
            return;
        }
        Bucket<T> b = buckets[index];
        synchronized (b) {
            clearFrom(index + 1);
            b.head = null;
            b.count = 0;
        }
    }

    private Bucket<T> bucketFor(Object element) {
        int h = element.hashCode();
        h = h ^ (h >>> 16);
        int idx = (h & 0x7fffffff) % BUCKET_COUNT;
        return buckets[idx];
    }
}

interface Order<T> {
    int compare(T left, T right);
}

@IntervalHeap.ThreadSafe
public final class IntervalHeap<T> {
    @interface ThreadSafe {}

    public static final class Handle<T> {
        private final IntervalHeap<?> owner;
        private T item;
        private int index;

        private Handle(IntervalHeap<?> owner, T item, int index) {
            this.owner = owner;
            this.item = item;
            this.index = index;
        }
    }

    private static final class Snapshot<T> {
        private final int size;
        private final T min;
        private final T max;

        private Snapshot(int size, T min, T max) {
            this.size = size;
            this.min = min;
            this.max = max;
        }
    }

    private final Order<T> order;
    private final Object writeLock = new Object();
    private Handle<?>[] heap = new Handle<?>[8];
    private int count;

    // Writers publish one immutable view; readers never observe in-progress repairs.
    private volatile Snapshot<T> snapshot = new Snapshot<T>(0, null, null);

    public IntervalHeap(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        synchronized (writeLock) {
            ensureCapacity();
            Handle<T> handle = new Handle<T>(this, item, count);
            heap[count++] = handle;
            repair(handle.index / 2);
            publish();
            return handle;
        }
    }

    public T findMin() {
        Snapshot<T> current = snapshot;
        if (current.size == 0) {
            throw new IllegalStateException();
        }
        return current.min;
    }

    public T findMax() {
        Snapshot<T> current = snapshot;
        if (current.size == 0) {
            throw new IllegalStateException();
        }
        return current.max;
    }

    public T deleteMin() {
        if (snapshot.size == 0) {
            throw new IllegalStateException();
        }
        synchronized (writeLock) {
            if (count == 0) {
                throw new IllegalStateException();
            }
            return removeAt(0);
        }
    }

    public T deleteMax() {
        if (snapshot.size == 0) {
            throw new IllegalStateException();
        }
        synchronized (writeLock) {
            if (count == 0) {
                throw new IllegalStateException();
            }
            return removeAt(count == 1 ? 0 : 1);
        }
    }

    public T delete(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException();
        }
        synchronized (writeLock) {
            validate(handle);
            return removeAt(handle.index);
        }
    }

    public T replace(Handle<T> handle, T item) {
        if (handle == null || item == null) {
            throw new NullPointerException();
        }
        synchronized (writeLock) {
            validate(handle);
            T old = handle.item;
            handle.item = item;
            repair(handle.index / 2);
            publish();
            return old;
        }
    }

    public int size() {
        return snapshot.size;
    }

    @SuppressWarnings("unchecked")
    private Handle<T> entry(int index) {
        return (Handle<T>) heap[index];
    }

    private void validate(Handle<T> handle) {
        if (handle.owner != this || handle.index < 0
                || handle.index >= count || heap[handle.index] != handle) {
            throw new IllegalArgumentException();
        }
    }

    private void ensureCapacity() {
        if (count < heap.length) {
            return;
        }
        if (count == Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Interval heap is too large");
        }
        int next = count <= Integer.MAX_VALUE / 2 ? count * 2 : Integer.MAX_VALUE;
        Handle<?>[] grown = new Handle<?>[next];
        System.arraycopy(heap, 0, grown, 0, count);
        heap = grown;
    }

    private void publish() {
        snapshot = count == 0
                ? new Snapshot<T>(0, null, null)
                : new Snapshot<T>(count, entry(0).item,
                        entry(count == 1 ? 0 : 1).item);
    }

    private T removeAt(int index) {
        Handle<T> removed = entry(index);
        T item = removed.item;
        int last = --count;
        if (index != last) {
            heap[index] = heap[last];
            entry(index).index = index;
        }
        heap[last] = null;
        removed.index = -1;
        removed.item = null;
        if (index < count) {
            repair(index / 2);
        }
        publish();
        return item;
    }

    private int high(int node) {
        int low = node * 2;
        return low + 1 < count ? low + 1 : low;
    }

    private int compare(int left, int right) {
        return order.compare(entry(left).item, entry(right).item);
    }

    private void swap(int left, int right) {
        Handle<?> a = heap[left];
        Handle<?> b = heap[right];
        heap[left] = b;
        heap[right] = a;
        a.index = right;
        b.index = left;
    }

    private void normalize(int node) {
        int low = node * 2;
        int high = high(node);
        if (low != high && compare(low, high) > 0) {
            swap(low, high);
        }
    }

    private void repair(int node) {
        normalize(node);
        bubbleMin(node);
        bubbleMax(node);
        siftMin(node);
        siftMax(node);
    }

    private void bubbleMin(int node) {
        while (node > 0) {
            int parent = (node - 1) / 2;
            int low = node * 2;
            int parentLow = parent * 2;
            if (compare(low, parentLow) >= 0) {
                break;
            }
            swap(low, parentLow);
            node = parent;
        }
    }

    private void bubbleMax(int node) {
        while (node > 0) {
            int parent = (node - 1) / 2;
            int h = high(node);
            int parentHigh = high(parent);
            if (compare(h, parentHigh) <= 0) {
                break;
            }
            swap(h, parentHigh);
            node = parent;
        }
    }

    private void siftMin(int node) {
        while (count >= 3 && node <= (count - 3) / 4) {
            int left = node * 2 + 1;
            int right = left + 1;
            int child = left;
            if (right <= (count - 1) / 2 && compare(right * 2, left * 2) < 0) {
                child = right;
            }
            if (compare(node * 2, child * 2) <= 0) {
                break;
            }
            swap(node * 2, child * 2);
            normalize(child);
            node = child;
        }
    }

    private void siftMax(int node) {
        while (count >= 3 && node <= (count - 3) / 4) {
            int left = node * 2 + 1;
            int right = left + 1;
            int child = left;
            if (right <= (count - 1) / 2 && compare(high(right), high(left)) > 0) {
                child = right;
            }
            if (compare(high(node), high(child)) >= 0) {
                break;
            }
            swap(high(node), high(child));
            normalize(child);
            node = child;
        }
    }
}

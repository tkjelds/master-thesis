@IntervalHeap.ThreadSafe
public final class IntervalHeap<T> {
    @interface ThreadSafe {}

    public interface Order<T> {
        int compare(T left, T right);
    }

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
    private Handle<?>[] heap = new Handle<?>[16];
    private int count;

    // Writers publish one immutable view; readers never acquire the write lock.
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
            repair(handle.index);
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
            checkHandle(handle);
            return removeAt(handle.index);
        }
    }

    public T replace(Handle<T> handle, T item) {
        if (handle == null || item == null) {
            throw new NullPointerException();
        }
        synchronized (writeLock) {
            checkHandle(handle);
            T old = handle.item;
            handle.item = item;
            repair(handle.index);
            publish();
            return old;
        }
    }

    public int size() {
        return snapshot.size;
    }

    private void checkHandle(Handle<T> handle) {
        if (handle.owner != this || handle.index < 0) {
            throw new IllegalArgumentException();
        }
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
        if (index != last) {
            repair(index);
        }
        publish();
        return item;
    }

    private void ensureCapacity() {
        if (count < heap.length) {
            return;
        }
        if (heap.length == 2147483647) {
            throw new OutOfMemoryError("Interval heap is too large");
        }
        int capacity = heap.length <= 2147483647 / 2
                ? heap.length * 2 : 2147483647;
        Handle<?>[] grown = new Handle<?>[capacity];
        for (int i = 0; i < count; i++) {
            grown[i] = heap[i];
        }
        heap = grown;
    }

    @SuppressWarnings("unchecked")
    private Handle<T> entry(int index) {
        return (Handle<T>) heap[index];
    }

    private int high(int node) {
        int low = node * 2;
        return low + 1 < count ? low + 1 : low;
    }

    private void swap(int a, int b) {
        Handle<?> first = heap[a];
        Handle<?> second = heap[b];
        heap[a] = second;
        heap[b] = first;
        first.index = b;
        second.index = a;
    }

    private boolean less(int a, int b) {
        return order.compare(entry(a).item, entry(b).item) < 0;
    }

    private void repair(int index) {
        int node = index / 2;
        int low = node * 2;
        int high = high(node);
        if (low == high) {
            repairLow(node);
            repairHigh(node);
        } else if (less(high, low)) {
            // Both endpoint heaps can need repair after crossing the interval.
            swap(low, high);
            repairLow(node);
            repairHigh(node);
        } else if (index == low) {
            repairLow(node);
        } else {
            repairHigh(node);
        }
    }

    private void repairLow(int node) {
        if (node > 0) {
            int parent = (node - 1) / 2;
            if (less(node * 2, parent * 2)) {
                do {
                    swap(node * 2, parent * 2);
                    node = parent;
                    if (node == 0) {
                        return;
                    }
                    parent = (node - 1) / 2;
                } while (less(node * 2, parent * 2));
                return;
            }
        }
        int nodes = count / 2 + count % 2;
        while (node < nodes / 2) {
            int child = node * 2 + 1;
            if (child + 1 < nodes && less((child + 1) * 2, child * 2)) {
                child++;
            }
            if (!less(child * 2, node * 2)) {
                return;
            }
            swap(node * 2, child * 2);
            int low = child * 2;
            int high = high(child);
            if (low != high && less(high, low)) {
                swap(low, high);
            }
            node = child;
        }
    }

    private void repairHigh(int node) {
        if (node > 0) {
            int parent = (node - 1) / 2;
            if (less(high(parent), high(node))) {
                do {
                    swap(high(node), high(parent));
                    node = parent;
                    if (node == 0) {
                        return;
                    }
                    parent = (node - 1) / 2;
                } while (less(high(parent), high(node)));
                return;
            }
        }
        int nodes = count / 2 + count % 2;
        while (node < nodes / 2) {
            int child = node * 2 + 1;
            if (child + 1 < nodes && less(high(child), high(child + 1))) {
                child++;
            }
            if (!less(high(node), high(child))) {
                return;
            }
            swap(high(node), high(child));
            int low = child * 2;
            int high = high(child);
            if (low != high && less(high, low)) {
                swap(low, high);
            }
            node = child;
        }
    }

    private void publish() {
        snapshot = count == 0
                ? new Snapshot<T>(0, null, null)
                : new Snapshot<T>(count, entry(0).item, entry(count == 1 ? 0 : 1).item);
    }
}

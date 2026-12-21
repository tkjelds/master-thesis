@IntervalHeap.ThreadSafe
public final class IntervalHeap<T> {
    @interface ThreadSafe {}

    public interface Order<T> {
        int compare(T left, T right);
    }

    public static final class Handle<T> {
        private final Object owner;
        private int index;
        private T item;

        private Handle(Object owner, int index, T item) {
            this.owner = owner;
            this.index = index;
            this.item = item;
        }
    }

    private static final class Snapshot<T> {
        final int size;
        final T min;
        final T max;

        Snapshot(int size, T min, T max) {
            this.size = size;
            this.min = min;
            this.max = max;
        }
    }

    private final Order<T> order;
    private final Object owner = new Object();
    private final Object writeLock = new Object();
    private Handle<T>[] heap;
    private int count;

    // Writers publish one immutable view; readers never acquire the write lock.
    private volatile Snapshot<T> snapshot = new Snapshot<T>(0, null, null);

    @SuppressWarnings("unchecked")
    public IntervalHeap(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
        this.heap = (Handle<T>[]) new Handle<?>[8];
    }

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        synchronized (writeLock) {
            ensureCapacity();
            Handle<T> handle = new Handle<T>(owner, count, item);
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
        if (handle.owner != owner || handle.index < 0) {
            throw new IllegalArgumentException();
        }
    }

    private T removeAt(int index) {
        Handle<T> removed = heap[index];
        T item = removed.item;
        int last = --count;
        if (index != last) {
            heap[index] = heap[last];
            heap[index].index = index;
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

    @SuppressWarnings("unchecked")
    private void ensureCapacity() {
        if (count == heap.length) {
            int newLength = heap.length <= Integer.MAX_VALUE / 2
                    ? heap.length * 2 : Integer.MAX_VALUE;
            if (newLength == heap.length) {
                throw new OutOfMemoryError("Interval heap is too large");
            }
            Handle<T>[] expanded = (Handle<T>[]) new Handle<?>[newLength];
            for (int i = 0; i < count; i++) {
                expanded[i] = heap[i];
            }
            heap = expanded;
        }
    }

    private void publish() {
        snapshot = new Snapshot<T>(count,
                count == 0 ? null : heap[0].item,
                count == 0 ? null : heap[count == 1 ? 0 : 1].item);
    }

    private int high(int node) {
        int low = node * 2;
        return low + 1 < count ? low + 1 : low;
    }

    private void swap(int a, int b) {
        Handle<T> first = heap[a];
        Handle<T> second = heap[b];
        heap[a] = second;
        heap[b] = first;
        second.index = a;
        first.index = b;
    }

    private void repair(int index) {
        int node = index / 2;
        int low = node * 2;
        int high = high(node);
        if (low == high) {
            if (node != 0) {
                int parent = (node - 1) / 2;
                if (order.compare(heap[low].item, heap[parent * 2].item) < 0) {
                    upLow(node);
                } else if (order.compare(heap[low].item, heap[high(parent)].item) > 0) {
                    upHigh(node);
                }
            }
        } else if (index == low) {
            if (order.compare(heap[low].item, heap[high].item) > 0) {
                swap(low, high);
                downLow(node);
                upHigh(node);
            } else if (node != 0
                    && order.compare(heap[low].item, heap[((node - 1) / 2) * 2].item) < 0) {
                upLow(node);
            } else {
                downLow(node);
            }
        } else {
            if (order.compare(heap[low].item, heap[high].item) > 0) {
                swap(low, high);
                downHigh(node);
                upLow(node);
            } else if (node != 0
                    && order.compare(heap[high].item, heap[high((node - 1) / 2)].item) > 0) {
                upHigh(node);
            } else {
                downHigh(node);
            }
        }
    }

    private void upLow(int node) {
        while (node > 0) {
            int parent = (node - 1) / 2;
            int childIndex = node * 2;
            int parentIndex = parent * 2;
            if (order.compare(heap[childIndex].item, heap[parentIndex].item) >= 0) {
                break;
            }
            swap(childIndex, parentIndex);
            node = parent;
        }
    }

    private void upHigh(int node) {
        while (node > 0) {
            int parent = (node - 1) / 2;
            int childIndex = high(node);
            int parentIndex = high(parent);
            if (order.compare(heap[childIndex].item, heap[parentIndex].item) <= 0) {
                break;
            }
            swap(childIndex, parentIndex);
            node = parent;
        }
    }

    private void downLow(int node) {
        int nodes = count / 2 + count % 2;
        while (node < nodes / 2) {
            int child = node * 2 + 1;
            if (child + 1 < nodes
                    && order.compare(heap[(child + 1) * 2].item, heap[child * 2].item) < 0) {
                child++;
            }
            if (order.compare(heap[node * 2].item, heap[child * 2].item) <= 0) {
                break;
            }
            swap(node * 2, child * 2);
            int childHigh = high(child);
            if (childHigh != child * 2
                    && order.compare(heap[child * 2].item, heap[childHigh].item) > 0) {
                swap(child * 2, childHigh);
            }
            node = child;
        }
    }

    private void downHigh(int node) {
        int nodes = count / 2 + count % 2;
        while (node < nodes / 2) {
            int child = node * 2 + 1;
            if (child + 1 < nodes
                    && order.compare(heap[high(child + 1)].item, heap[high(child)].item) > 0) {
                child++;
            }
            if (order.compare(heap[high(node)].item, heap[high(child)].item) >= 0) {
                break;
            }
            swap(high(node), high(child));
            int childHigh = high(child);
            if (childHigh != child * 2
                    && order.compare(heap[child * 2].item, heap[childHigh].item) > 0) {
                swap(child * 2, childHigh);
            }
            node = child;
        }
    }
}

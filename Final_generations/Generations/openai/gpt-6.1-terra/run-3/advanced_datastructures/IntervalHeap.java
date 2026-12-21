interface Order<T> {
    int compare(T left, T right);
}

@IntervalHeap.ThreadSafe
public final class IntervalHeap<T> {
    @interface ThreadSafe {}

    public static final class Handle<E> {
        private final IntervalHeap<?> owner;
        private E item;
        private int index;

        private Handle(IntervalHeap<?> owner, E item, int index) {
            this.owner = owner;
            this.item = item;
            this.index = index;
        }
    }

    private static final class Snapshot<E> {
        final int size;
        final E min;
        final E max;

        Snapshot(int size, E min, E max) {
            this.size = size;
            this.min = min;
            this.max = max;
        }
    }

    private final Order<T> order;
    private final Object mutationLock = new Object();
    private Object[] heap = new Object[8];
    private int count;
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
        synchronized (mutationLock) {
            ensureCapacity();
            Handle<T> handle = new Handle<T>(this, item, count);
            heap[count] = handle;
            count++;
            repair(handle.index >>> 1);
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
        synchronized (mutationLock) {
            if (count == 0) {
                throw new IllegalStateException();
            }
            T result = removeAt(0);
            publish();
            return result;
        }
    }

    public T deleteMax() {
        synchronized (mutationLock) {
            if (count == 0) {
                throw new IllegalStateException();
            }
            T result = removeAt(count == 1 ? 0 : 1);
            publish();
            return result;
        }
    }

    public T delete(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException();
        }
        synchronized (mutationLock) {
            validate(handle);
            T result = removeAt(handle.index);
            publish();
            return result;
        }
    }

    public T replace(Handle<T> handle, T item) {
        if (handle == null || item == null) {
            throw new NullPointerException();
        }
        synchronized (mutationLock) {
            validate(handle);
            T old = handle.item;
            handle.item = item;
            repair(handle.index >>> 1);
            publish();
            return old;
        }
    }

    public int size() {
        return snapshot.size;
    }

    private void validate(Handle<T> handle) {
        int index = handle.index;
        if (handle.owner != this || index < 0 || index >= count
                || heap[index] != handle) {
            throw new IllegalArgumentException();
        }
    }

    @SuppressWarnings("unchecked")
    private Handle<T> at(int index) {
        return (Handle<T>) heap[index];
    }

    private void ensureCapacity() {
        if (count < heap.length) {
            return;
        }
        if (count == Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Interval heap is too large");
        }
        long proposed = (long) heap.length + (heap.length >>> 1) + 1;
        int newLength = proposed > Integer.MAX_VALUE
                ? Integer.MAX_VALUE : (int) proposed;
        Object[] grown = new Object[newLength];
        for (int i = 0; i < count; i++) {
            grown[i] = heap[i];
        }
        heap = grown;
    }

    private void swap(int first, int second) {
        if (first == second) {
            return;
        }
        Handle<T> a = at(first);
        Handle<T> b = at(second);
        heap[first] = b;
        heap[second] = a;
        b.index = first;
        a.index = second;
    }

    private int highIndex(int node) {
        int low = node << 1;
        return low + 1 < count ? low + 1 : low;
    }

    private T removeAt(int index) {
        Handle<T> removed = at(index);
        T result = removed.item;
        int last = count - 1;

        if (index != last) {
            Handle<T> moved = at(last);
            heap[index] = moved;
            moved.index = index;
        }
        heap[last] = null;
        count = last;
        removed.index = -1;
        removed.item = null;

        if (index < count) {
            repair(index >>> 1);
        }
        return result;
    }

    /*
     * Only one endpoint, or a newly created endpoint, can have changed.
     * Normalize its interval, move violations upward, then repair downward.
     */
    private void repair(int node) {
        int low = node << 1;
        int high = highIndex(node);
        if (low != high && order.compare(at(low).item, at(high).item) > 0) {
            swap(low, high);
        }
        bubbleLow(node);
        bubbleHigh(node);
        sinkLow(node);
        sinkHigh(node);
    }

    private void bubbleLow(int node) {
        while (node > 0) {
            int parent = (node - 1) >>> 1;
            int childLow = node << 1;
            int parentLow = parent << 1;
            if (order.compare(at(childLow).item, at(parentLow).item) >= 0) {
                break;
            }
            swap(childLow, parentLow);
            node = parent;
        }
    }

    private void bubbleHigh(int node) {
        while (node > 0) {
            int parent = (node - 1) >>> 1;
            int childHigh = highIndex(node);
            int parentHigh = highIndex(parent);
            if (order.compare(at(childHigh).item, at(parentHigh).item) <= 0) {
                break;
            }
            swap(childHigh, parentHigh);
            node = parent;
        }
    }

    private void sinkLow(int node) {
        int nodes = ((count - 1) >>> 1) + 1;
        while (true) {
            long leftLong = 2L * node + 1;
            if (leftLong >= nodes) {
                return;
            }
            int child = (int) leftLong;
            int right = child + 1;
            if (right < nodes
                    && order.compare(at(right << 1).item,
                                     at(child << 1).item) < 0) {
                child = right;
            }

            int parentLow = node << 1;
            int childLow = child << 1;
            if (order.compare(at(parentLow).item, at(childLow).item) <= 0) {
                return;
            }
            swap(parentLow, childLow);

            int childHigh = highIndex(child);
            if (childLow != childHigh
                    && order.compare(at(childLow).item, at(childHigh).item) > 0) {
                swap(childLow, childHigh);
            }
            node = child;
        }
    }

    private void sinkHigh(int node) {
        int nodes = ((count - 1) >>> 1) + 1;
        while (true) {
            long leftLong = 2L * node + 1;
            if (leftLong >= nodes) {
                return;
            }
            int child = (int) leftLong;
            int right = child + 1;
            if (right < nodes
                    && order.compare(at(highIndex(right)).item,
                                     at(highIndex(child)).item) > 0) {
                child = right;
            }

            int parentHigh = highIndex(node);
            int childHigh = highIndex(child);
            if (order.compare(at(parentHigh).item, at(childHigh).item) >= 0) {
                return;
            }
            swap(parentHigh, childHigh);

            int childLow = child << 1;
            if (childLow != childHigh
                    && order.compare(at(childLow).item, at(childHigh).item) > 0) {
                swap(childLow, childHigh);
            }
            node = child;
        }
    }

    /*
     * Mutations are serialized, but ordinary reads use immutable snapshots
     * and never acquire the mutation lock. Publication is the mutation's
     * linearization point.
     */
    private void publish() {
        if (count == 0) {
            snapshot = new Snapshot<T>(0, null, null);
        } else {
            snapshot = new Snapshot<T>(
                    count, at(0).item, at(count == 1 ? 0 : 1).item);
        }
    }
}

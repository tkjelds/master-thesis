interface Order<T> {
    int compare(T left, T right);
}

@IntervalHeap.ThreadSafe
public class IntervalHeap<T> {
    @interface ThreadSafe {}

    public static final class Handle<E> {
        private final IntervalHeap<?> owner;
        private int index;
        private E item;

        private Handle(IntervalHeap<?> owner, int index, E item) {
            this.owner = owner;
            this.index = index;
            this.item = item;
        }
    }

    private final Order<T> order;
    private Handle<T>[] heap;
    private int count;

    /*
     * Readers may run concurrently. Mutations have exclusive access.
     * Waiting writers are preferred so that a stream of readers cannot
     * indefinitely prevent a mutation.
     */
    private final Object gate = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writer;

    @SuppressWarnings("unchecked")
    public IntervalHeap(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
        this.heap = (Handle<T>[]) new Handle<?>[16];
    }

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        acquireWrite();
        try {
            ensureCapacity();
            Handle<T> handle = new Handle<T>(this, count, item);
            heap[count] = handle;
            count++;
            repair(handle.index);
            return handle;
        } finally {
            releaseWrite();
        }
    }

    public T findMin() {
        acquireRead();
        try {
            requireNonempty();
            return heap[0].item;
        } finally {
            releaseRead();
        }
    }

    public T findMax() {
        acquireRead();
        try {
            requireNonempty();
            return heap[count == 1 ? 0 : 1].item;
        } finally {
            releaseRead();
        }
    }

    public T deleteMin() {
        acquireWrite();
        try {
            requireNonempty();
            return removeAt(0);
        } finally {
            releaseWrite();
        }
    }

    public T deleteMax() {
        acquireWrite();
        try {
            requireNonempty();
            return removeAt(count == 1 ? 0 : 1);
        } finally {
            releaseWrite();
        }
    }

    public T delete(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException();
        }

        acquireWrite();
        try {
            checkHandle(handle);
            return removeAt(handle.index);
        } finally {
            releaseWrite();
        }
    }

    public T replace(Handle<T> handle, T item) {
        if (handle == null || item == null) {
            throw new NullPointerException();
        }

        acquireWrite();
        try {
            checkHandle(handle);
            T old = handle.item;
            handle.item = item;
            repair(handle.index);
            return old;
        } finally {
            releaseWrite();
        }
    }

    public int size() {
        acquireRead();
        try {
            return count;
        } finally {
            releaseRead();
        }
    }

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (gate) {
            while (writer || waitingWriters != 0) {
                try {
                    gate.wait();
                } catch (InterruptedException ex) {
                    interrupted = true;
                }
            }
            readers++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseRead() {
        synchronized (gate) {
            readers--;
            if (readers == 0) {
                gate.notifyAll();
            }
        }
    }

    private void acquireWrite() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            while (writer || readers != 0) {
                try {
                    gate.wait();
                } catch (InterruptedException ex) {
                    interrupted = true;
                }
            }
            waitingWriters--;
            writer = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseWrite() {
        synchronized (gate) {
            writer = false;
            gate.notifyAll();
        }
    }

    private void requireNonempty() {
        if (count == 0) {
            throw new IllegalStateException("Heap is empty");
        }
    }

    private void checkHandle(Handle<T> handle) {
        if (handle.owner != this || handle.index < 0
                || handle.index >= count || heap[handle.index] != handle) {
            throw new IllegalArgumentException("Invalid handle");
        }
    }

    @SuppressWarnings("unchecked")
    private void ensureCapacity() {
        if (count < heap.length) {
            return;
        }
        if (count == Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Heap too large");
        }

        int oldCapacity = heap.length;
        int newCapacity = oldCapacity + (oldCapacity >>> 1) + 1;
        if (newCapacity <= oldCapacity) {
            newCapacity = Integer.MAX_VALUE;
        }

        Handle<T>[] replacement = (Handle<T>[]) new Handle<?>[newCapacity];
        for (int i = 0; i < count; i++) {
            replacement[i] = heap[i];
        }
        heap = replacement;
    }

    private T removeAt(int index) {
        Handle<T> removed = heap[index];
        T result = removed.item;
        int last = --count;

        if (index != last) {
            Handle<T> moved = heap[last];
            heap[index] = moved;
            moved.index = index;
        }
        heap[last] = null;
        removed.index = -1;
        removed.item = null;

        if (index != last) {
            repair(index);
        }
        return result;
    }

    private int compare(int first, int second) {
        return order.compare(heap[first].item, heap[second].item);
    }

    private void swap(int first, int second) {
        Handle<T> a = heap[first];
        Handle<T> b = heap[second];
        heap[first] = b;
        heap[second] = a;
        b.index = first;
        a.index = second;
    }

    private int lowIndex(int node) {
        return node * 2;
    }

    private int highIndex(int node) {
        int low = lowIndex(node);
        return low + 1 < count ? low + 1 : low;
    }

    /*
     * Only the endpoint at index has changed. When it crosses the other
     * endpoint, the displaced endpoint may need downward repair, while the
     * changed endpoint may need upward repair.
     */
    private void repair(int index) {
        int node = index / 2;
        int low = lowIndex(node);
        int high = highIndex(node);

        if (low == high) {
            if (node == 0) {
                return;
            }
            int parent = (node - 1) / 2;
            if (compare(low, lowIndex(parent)) < 0) {
                bubbleLow(node);
            } else if (compare(low, highIndex(parent)) > 0) {
                bubbleHigh(node);
            }
            return;
        }

        if (index == low) {
            if (compare(low, high) > 0) {
                swap(low, high);
                bubbleHigh(node);
                siftDownLow(node);
            } else if (node > 0
                    && compare(low, lowIndex((node - 1) / 2)) < 0) {
                bubbleLow(node);
            } else {
                siftDownLow(node);
            }
        } else {
            if (compare(low, high) > 0) {
                swap(low, high);
                bubbleLow(node);
                siftDownHigh(node);
            } else if (node > 0
                    && compare(high, highIndex((node - 1) / 2)) > 0) {
                bubbleHigh(node);
            } else {
                siftDownHigh(node);
            }
        }
    }

    private void bubbleLow(int node) {
        while (node > 0) {
            int parent = (node - 1) / 2;
            int childIndex = lowIndex(node);
            int parentIndex = lowIndex(parent);
            if (compare(childIndex, parentIndex) >= 0) {
                break;
            }
            swap(childIndex, parentIndex);
            node = parent;
        }
    }

    private void bubbleHigh(int node) {
        while (node > 0) {
            int parent = (node - 1) / 2;
            int childIndex = highIndex(node);
            int parentIndex = highIndex(parent);
            if (compare(childIndex, parentIndex) <= 0) {
                break;
            }
            swap(childIndex, parentIndex);
            node = parent;
        }
    }

    private void siftDownLow(int node) {
        int nodes = (count >>> 1) + (count & 1);
        while (node < nodes / 2) {
            int left = node * 2 + 1;
            int right = left + 1;
            int child = left;

            if (right < nodes
                    && compare(lowIndex(right), lowIndex(left)) < 0) {
                child = right;
            }

            int currentIndex = lowIndex(node);
            int childLow = lowIndex(child);
            if (compare(currentIndex, childLow) <= 0) {
                break;
            }

            swap(currentIndex, childLow);
            int childHigh = highIndex(child);
            if (childLow != childHigh && compare(childLow, childHigh) > 0) {
                swap(childLow, childHigh);
            }
            node = child;
        }
    }

    private void siftDownHigh(int node) {
        int nodes = (count >>> 1) + (count & 1);
        while (node < nodes / 2) {
            int left = node * 2 + 1;
            int right = left + 1;
            int child = left;

            if (right < nodes
                    && compare(highIndex(right), highIndex(left)) > 0) {
                child = right;
            }

            int currentIndex = highIndex(node);
            int childHigh = highIndex(child);
            if (compare(currentIndex, childHigh) >= 0) {
                break;
            }

            swap(currentIndex, childHigh);
            int childLow = lowIndex(child);
            if (childLow != childHigh && compare(childLow, childHigh) > 0) {
                swap(childLow, childHigh);
            }
            node = child;
        }
    }
}

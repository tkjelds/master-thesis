interface Order<T> {
    int compare(T left, T right);
}

@IntervalHeap.ThreadSafe
public final class IntervalHeap<T> {
    @interface ThreadSafe {}

    public static final class Handle<T> {
        private final IntervalHeap<T> owner;
        private final Entry<T> entry;

        private Handle(IntervalHeap<T> owner, Entry<T> entry) {
            this.owner = owner;
            this.entry = entry;
        }
    }

    private static final class Entry<E> {
        private E item;
        private int index;
        private boolean valid;

        private Entry(E item) {
            this.item = item;
            this.valid = true;
        }
    }

    private final Order<T> order;
    private final Object lock = new Object();
    private Object[] heap = new Object[8];
    private int size;

    public IntervalHeap(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        synchronized (lock) {
            ensureCapacity(size + 1);
            Entry<T> entry = new Entry<T>(item);
            Handle<T> handle = new Handle<T>(this, entry);
            entry.index = size;
            heap[size++] = entry;
            rebuild();
            return handle;
        }
    }

    public T findMin() {
        synchronized (lock) {
            requireNotEmpty();
            return entryAt(0).item;
        }
    }

    public T findMax() {
        synchronized (lock) {
            requireNotEmpty();
            return entryAt(size == 1 ? 0 : 1).item;
        }
    }

    public T deleteMin() {
        synchronized (lock) {
            requireNotEmpty();
            return removeEntry(entryAt(0));
        }
    }

    public T deleteMax() {
        synchronized (lock) {
            requireNotEmpty();
            return removeEntry(entryAt(size == 1 ? 0 : 1));
        }
    }

    public T delete(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }

        synchronized (lock) {
            Entry<T> entry = requireValidHandle(handle);
            return removeEntry(entry);
        }
    }

    public T replace(Handle<T> handle, T item) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }
        if (item == null) {
            throw new NullPointerException("item");
        }

        synchronized (lock) {
            Entry<T> entry = requireValidHandle(handle);
            T oldItem = entry.item;
            entry.item = item;
            rebuild();
            return oldItem;
        }
    }

    public int size() {
        synchronized (lock) {
            return size;
        }
    }

    private void requireNotEmpty() {
        if (size == 0) {
            throw new IllegalStateException("IntervalHeap is empty");
        }
    }

    private Entry<T> requireValidHandle(Handle<T> handle) {
        if (handle.owner != this || handle.entry == null
                || !handle.entry.valid
                || handle.entry.index < 0
                || handle.entry.index >= size
                || entryAt(handle.entry.index) != handle.entry) {
            throw new IllegalArgumentException("Foreign or invalidated handle");
        }
        return handle.entry;
    }

    private T removeEntry(Entry<T> entry) {
        T item = entry.item;
        int index = entry.index;
        int lastIndex = size - 1;

        if (index != lastIndex) {
            heap[index] = heap[lastIndex];
        }
        heap[lastIndex] = null;
        size--;

        entry.valid = false;
        entry.index = -1;
        rebuild();
        return item;
    }

    private void ensureCapacity(int needed) {
        if (needed <= heap.length) {
            return;
        }

        int newCapacity = heap.length;
        while (newCapacity < needed) {
            int next = newCapacity << 1;
            if (next <= newCapacity) {
                newCapacity = needed;
                break;
            }
            newCapacity = next;
        }

        Object[] grown = new Object[newCapacity];
        for (int i = 0; i < size; i++) {
            grown[i] = heap[i];
        }
        heap = grown;
    }

    @SuppressWarnings("unchecked")
    private Entry<T> entryAt(int index) {
        return (Entry<T>) heap[index];
    }

    /*
     * Reorders the entries into interval-heap layout. Sorting into ascending
     * order first lets each low endpoint be assigned in ascending order and
     * each high endpoint in descending order.
     */
    private void rebuild() {
        if (size == 0) {
            return;
        }

        Object[] sorted = new Object[size];
        Object[] scratch = new Object[size];
        for (int i = 0; i < size; i++) {
            sorted[i] = heap[i];
        }

        mergeSort(sorted, scratch);

        int pairedNodes = size / 2;
        int lowCount = (size + 1) / 2;

        for (int node = 0; node < pairedNodes; node++) {
            Entry<T> low = entryFrom(sorted[node]);
            Entry<T> high = entryFrom(sorted[size - 1 - node]);
            heap[2 * node] = low;
            heap[2 * node + 1] = high;
            low.index = 2 * node;
            high.index = 2 * node + 1;
        }

        if (lowCount > pairedNodes) {
            Entry<T> singleton = entryFrom(sorted[pairedNodes]);
            int index = 2 * pairedNodes;
            heap[index] = singleton;
            singleton.index = index;
        }

        for (int i = size; i < heap.length; i++) {
            heap[i] = null;
        }
    }

    private void mergeSort(Object[] values, Object[] scratch) {
        int width = 1;
        while (width < size) {
            int start = 0;
            while (start < size) {
                int middle = start + width;
                if (middle > size) {
                    middle = size;
                }

                int end = middle + width;
                if (end > size) {
                    end = size;
                }

                int left = start;
                int right = middle;
                int out = start;

                while (left < middle && right < end) {
                    if (compareEntries(values[left], values[right]) <= 0) {
                        scratch[out++] = values[left++];
                    } else {
                        scratch[out++] = values[right++];
                    }
                }
                while (left < middle) {
                    scratch[out++] = values[left++];
                }
                while (right < end) {
                    scratch[out++] = values[right++];
                }
                start = end;
            }

            for (int i = 0; i < size; i++) {
                values[i] = scratch[i];
            }

            if (width > size / 2) {
                break;
            }
            width <<= 1;
        }
    }

    @SuppressWarnings("unchecked")
    private int compareEntries(Object left, Object right) {
        Entry<T> leftEntry = (Entry<T>) left;
        Entry<T> rightEntry = (Entry<T>) right;
        return order.compare(leftEntry.item, rightEntry.item);
    }

    @SuppressWarnings("unchecked")
    private Entry<T> entryFrom(Object value) {
        return (Entry<T>) value;
    }
}

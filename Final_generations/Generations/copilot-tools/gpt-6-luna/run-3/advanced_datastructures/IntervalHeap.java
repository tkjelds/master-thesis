@IntervalHeap.ThreadSafe
public final class IntervalHeap<T> {
    @interface ThreadSafe {}

    public interface Order<T> {
        int compare(T left, T right);
    }

    public static final class Handle<T> {
        private final IntervalHeap<T> owner;
        private int position = -1;

        private Handle(IntervalHeap<T> owner) {
            this.owner = owner;
        }
    }

    private static final class Entry<T> {
        private T item;
        private final Handle<T> handle;

        private Entry(T item, Handle<T> handle) {
            this.item = item;
            this.handle = handle;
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
    private final Object mutationGate = new Object();
    private Object[] heap = new Object[8];
    private int size;
    private volatile Snapshot<T> snapshot = new Snapshot<T>(0, null, null);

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
        synchronized (mutationGate) {
            ensureCapacity(size + 1);
            Handle<T> handle = new Handle<T>(this);
            Entry<T> entry = new Entry<T>(item, handle);
            insertEntry(entry);
            publishSnapshot();
            return handle;
        }
    }

    public T findMin() {
        Snapshot<T> current = snapshot;
        if (current.size == 0) {
            throw new IllegalStateException("heap is empty");
        }
        return current.min;
    }

    public T findMax() {
        Snapshot<T> current = snapshot;
        if (current.size == 0) {
            throw new IllegalStateException("heap is empty");
        }
        return current.max;
    }

    public T deleteMin() {
        synchronized (mutationGate) {
            if (size == 0) {
                throw new IllegalStateException("heap is empty");
            }
            return removeAt(0);
        }
    }

    public T deleteMax() {
        synchronized (mutationGate) {
            if (size == 0) {
                throw new IllegalStateException("heap is empty");
            }
            return removeAt(size == 1 ? 0 : 1);
        }
    }

    public T delete(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }
        synchronized (mutationGate) {
            Entry<T> entry = validateHandle(handle);
            return removeAt(entry.handle.position);
        }
    }

    public T replace(Handle<T> handle, T item) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }
        if (item == null) {
            throw new NullPointerException("item");
        }
        synchronized (mutationGate) {
            Entry<T> entry = validateHandle(handle);
            T oldItem = entry.item;
            entry.item = item;
            rebuild();
            publishSnapshot();
            return oldItem;
        }
    }

    public int size() {
        return snapshot.size;
    }

    private void insertEntry(Entry<T> entry) {
        int oldSize = size;
        heap[oldSize] = entry;
        entry.handle.position = oldSize;
        size = oldSize + 1;

        if (oldSize == 0) {
            return;
        }

        if ((oldSize & 1) != 0) {
            int lowPosition = oldSize - 1;
            int highPosition = oldSize;
            if (compare(entryAt(highPosition).item, entryAt(lowPosition).item) < 0) {
                swapEntries(lowPosition, highPosition);
                bubbleUpMin(lowPosition);
            } else {
                bubbleUpMax(highPosition);
            }
            return;
        }

        int node = oldSize / 2;
        int parent = (node - 1) / 2;
        int parentLow = parent * 2;
        int parentHigh = parentLow + 1;

        if (compare(entryAt(oldSize).item, entryAt(parentLow).item) < 0) {
            bubbleUpMin(oldSize);
        } else if (compare(entryAt(oldSize).item, entryAt(parentHigh).item) > 0) {
            swapEntries(oldSize, parentHigh);
            bubbleUpMax(parentHigh);
        }
    }

    private void bubbleUpMin(int position) {
        int node = position / 2;
        while (node > 0) {
            int parentLow = ((node - 1) / 2) * 2;
            int lowPosition = node * 2;
            if (compare(entryAt(lowPosition).item, entryAt(parentLow).item) >= 0) {
                break;
            }
            swapEntries(lowPosition, parentLow);
            node = parentLow / 2;
        }
    }

    private void bubbleUpMax(int position) {
        int node = position / 2;
        while (node > 0) {
            int parentHigh = ((node - 1) / 2) * 2 + 1;
            int highPosition = node * 2 + 1;
            if (compare(entryAt(highPosition).item, entryAt(parentHigh).item) <= 0) {
                break;
            }
            swapEntries(highPosition, parentHigh);
            node = parentHigh / 2;
        }
    }

    private T removeAt(int position) {
        Entry<T> removed = entryAt(position);
        T item = removed.item;
        removed.handle.position = -1;

        int newSize = size - 1;
        Object[] remaining = new Object[newSize];
        for (int source = 0, target = 0; source < size; source++) {
            if (source != position) {
                remaining[target++] = heap[source];
            }
        }

        size = newSize;
        rebuildFrom(remaining);
        publishSnapshot();
        return item;
    }

    private void rebuild() {
        Object[] entries = new Object[size];
        System.arraycopy(heap, 0, entries, 0, size);
        rebuildFrom(entries);
    }

    private void rebuildFrom(Object[] entries) {
        int count = entries.length;
        if (count == 0) {
            if (heap.length > 0) {
                heap[0] = null;
            }
            return;
        }

        int lowCount = (count + 1) / 2;
        select(entries, lowCount - 1);

        int highCount = count / 2;
        for (int node = 0; node < lowCount; node++) {
            Entry<T> entry = entryFrom(entries[node]);
            heap[node * 2] = entry;
            entry.handle.position = node * 2;
        }
        for (int node = 0; node < highCount; node++) {
            Entry<T> entry = entryFrom(entries[lowCount + node]);
            heap[node * 2 + 1] = entry;
            entry.handle.position = node * 2 + 1;
        }
        for (int i = count; i < heap.length; i++) {
            heap[i] = null;
        }

        for (int node = lowCount / 2 - 1; node >= 0; node--) {
            siftDownMin(node, lowCount);
        }
        for (int node = highCount / 2 - 1; node >= 0; node--) {
            siftDownMax(node, highCount);
        }
    }

    private void select(Object[] entries, int target) {
        int low = 0;
        int high = entries.length - 1;

        while (low <= high) {
            T pivot = entryFrom(entries[low + (high - low) / 2]).item;
            int less = low;
            int current = low;
            int greater = high;

            while (current <= greater) {
                int comparison = compare(entryFrom(entries[current]).item, pivot);
                if (comparison < 0) {
                    swapObjects(entries, less++, current++);
                } else if (comparison > 0) {
                    swapObjects(entries, current, greater--);
                } else {
                    current++;
                }
            }

            if (target < less) {
                high = less - 1;
            } else if (target > greater) {
                low = greater + 1;
            } else {
                return;
            }
        }
    }

    private void siftDownMin(int node, int nodeCount) {
        while (true) {
            int left = node * 2 + 1;
            if (left >= nodeCount) {
                return;
            }
            int right = left + 1;
            int child = left;
            if (right < nodeCount
                    && compare(entryAt(right * 2).item, entryAt(left * 2).item) < 0) {
                child = right;
            }
            if (compare(entryAt(child * 2).item, entryAt(node * 2).item) >= 0) {
                return;
            }
            swapEntries(child * 2, node * 2);
            node = child;
        }
    }

    private void siftDownMax(int node, int nodeCount) {
        while (true) {
            int left = node * 2 + 1;
            if (left >= nodeCount) {
                return;
            }
            int right = left + 1;
            int child = left;
            if (right < nodeCount
                    && compare(entryAt(right * 2 + 1).item, entryAt(left * 2 + 1).item) > 0) {
                child = right;
            }
            if (compare(entryAt(child * 2 + 1).item, entryAt(node * 2 + 1).item) <= 0) {
                return;
            }
            swapEntries(child * 2 + 1, node * 2 + 1);
            node = child;
        }
    }

    private Entry<T> validateHandle(Handle<T> handle) {
        int position = handle.position;
        if (handle.owner != this || position < 0 || position >= size) {
            throw new IllegalArgumentException("foreign or invalid handle");
        }
        Entry<T> entry = entryAt(position);
        if (entry.handle != handle) {
            throw new IllegalArgumentException("foreign or invalid handle");
        }
        return entry;
    }

    private void publishSnapshot() {
        if (size == 0) {
            snapshot = new Snapshot<T>(0, null, null);
        } else {
            T min = entryAt(0).item;
            T max = entryAt(size == 1 ? 0 : 1).item;
            snapshot = new Snapshot<T>(size, min, max);
        }
    }

    private void ensureCapacity(int required) {
        if (required <= heap.length) {
            return;
        }
        int capacity = heap.length * 2;
        if (capacity < required) {
            capacity = required;
        }
        Object[] grown = new Object[capacity];
        System.arraycopy(heap, 0, grown, 0, size);
        heap = grown;
    }

    private void swapEntries(int first, int second) {
        Object value = heap[first];
        heap[first] = heap[second];
        heap[second] = value;
        entryAt(first).handle.position = first;
        entryAt(second).handle.position = second;
    }

    private void swapObjects(Object[] entries, int first, int second) {
        Object value = entries[first];
        entries[first] = entries[second];
        entries[second] = value;
    }

    private int compare(T left, T right) {
        return order.compare(left, right);
    }

    @SuppressWarnings("unchecked")
    private Entry<T> entryAt(int position) {
        return (Entry<T>) heap[position];
    }

    @SuppressWarnings("unchecked")
    private Entry<T> entryFrom(Object value) {
        return (Entry<T>) value;
    }
}

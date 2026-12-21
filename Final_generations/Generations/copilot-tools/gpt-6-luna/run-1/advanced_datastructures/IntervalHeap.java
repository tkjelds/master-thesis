@IntervalHeap.ThreadSafe
public final class IntervalHeap<T> {
    @interface ThreadSafe {}

    public interface Order<T> {
        int compare(T left, T right);
    }

    public static final class Handle<T> {
        private final Object owner;
        private final Entry<T> entry;

        private Handle(Object owner, Entry<T> entry) {
            this.owner = owner;
            this.entry = entry;
        }
    }

    private static final class Entry<T> {
        private T item;
        private Handle<T> handle;
        private int index;
        private boolean active = true;

        private Entry(T item) {
            this.item = item;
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
    private final Object owner = new Object();
    private final Object mutationLock = new Object();
    private Entry<T>[] entries;
    private int size;
    private volatile Snapshot<T> snapshot;

    @SuppressWarnings("unchecked")
    public IntervalHeap(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.entries = (Entry<T>[]) new Entry<?>[8];
        this.snapshot = new Snapshot<T>(0, null, null);
    }

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        synchronized (mutationLock) {
            ensureCapacity(size + 1);
            Entry<T> entry = new Entry<T>(item);
            Handle<T> handle = new Handle<T>(owner, entry);
            entry.handle = handle;
            entry.index = size;
            entries[size++] = entry;
            repair(entry.index);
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
        synchronized (mutationLock) {
            requireNotEmpty();
            return removeAt(0);
        }
    }

    public T deleteMax() {
        synchronized (mutationLock) {
            requireNotEmpty();
            return removeAt(size == 1 ? 0 : 1);
        }
    }

    public T delete(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }
        synchronized (mutationLock) {
            Entry<T> entry = requireValid(handle);
            return removeAt(entry.index);
        }
    }

    public T replace(Handle<T> handle, T item) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }
        if (item == null) {
            throw new NullPointerException("item");
        }
        synchronized (mutationLock) {
            Entry<T> entry = requireValid(handle);
            T oldItem = entry.item;
            entry.item = item;
            repair(entry.index);
            publishSnapshot();
            return oldItem;
        }
    }

    public int size() {
        return snapshot.size;
    }

    private void requireNotEmpty() {
        if (size == 0) {
            throw new IllegalStateException("heap is empty");
        }
    }

    private Entry<T> requireValid(Handle<T> handle) {
        if (handle.owner != owner || !handle.entry.active) {
            throw new IllegalArgumentException("foreign or invalidated handle");
        }
        return handle.entry;
    }

    private T removeAt(int index) {
        Entry<T> removed = entries[index];
        T item = removed.item;
        int last = size - 1;

        removed.active = false;
        if (index != last) {
            entries[index] = entries[last];
            entries[index].index = index;
        }
        entries[last] = null;
        size--;

        if (index < size) {
            repair(index);
        }
        publishSnapshot();
        return item;
    }

    private void ensureCapacity(int required) {
        if (required <= entries.length) {
            return;
        }
        int newCapacity = entries.length << 1;
        if (newCapacity < required) {
            newCapacity = required;
        }
        @SuppressWarnings("unchecked")
        Entry<T>[] grown = (Entry<T>[]) new Entry<?>[newCapacity];
        System.arraycopy(entries, 0, grown, 0, size);
        entries = grown;
    }

    private int highIndex(int node) {
        int index = node * 2 + 1;
        return index < size ? index : index - 1;
    }

    private void repair(int index) {
        int node = index / 2;
        normalize(node);

        int low = node * 2;
        if (low < size) {
            repairMin(node);
        }

        int high = highIndex(node);
        if (high < size) {
            repairMax(node);
        }

        normalize(node);
        if (node > 0) {
            int parent = (node - 1) / 2;
            normalize(parent);
        }
    }

    private void normalize(int node) {
        int low = node * 2;
        int high = low + 1;
        if (high < size && compare(entries[low], entries[high]) > 0) {
            swap(low, high);
        }
    }

    private void repairMin(int node) {
        if (node > 0) {
            int parent = (node - 1) / 2;
            if (compare(entries[node * 2], entries[parent * 2]) < 0) {
                while (node > 0) {
                    parent = (node - 1) / 2;
                    if (compare(entries[node * 2], entries[parent * 2]) >= 0) {
                        break;
                    }
                    swap(node * 2, parent * 2);
                    node = parent;
                }
                return;
            }
        }

        while (true) {
            long leftLong = (long) node * 2L + 1L;
            if (leftLong >= (size + 1L) / 2L) {
                return;
            }
            int left = (int) leftLong;
            int right = left + 1;
            int child = left;
            if (right < (size + 1) / 2
                    && compare(entries[right * 2], entries[left * 2]) < 0) {
                child = right;
            }
            if (compare(entries[child * 2], entries[node * 2]) >= 0) {
                return;
            }
            swap(node * 2, child * 2);
            node = child;
            normalize(node);
        }
    }

    private void repairMax(int node) {
        if (node > 0) {
            int parent = (node - 1) / 2;
            if (compare(entries[highIndex(node)], entries[highIndex(parent)]) > 0) {
                while (node > 0) {
                    parent = (node - 1) / 2;
                    if (compare(entries[highIndex(node)], entries[highIndex(parent)]) <= 0) {
                        break;
                    }
                    swap(highIndex(node), highIndex(parent));
                    node = parent;
                }
                return;
            }
        }

        while (true) {
            long leftLong = (long) node * 2L + 1L;
            if (leftLong >= (size + 1L) / 2L) {
                return;
            }
            int left = (int) leftLong;
            int right = left + 1;
            int child = left;
            if (right < (size + 1) / 2
                    && compare(entries[highIndex(right)], entries[highIndex(left)]) > 0) {
                child = right;
            }
            if (compare(entries[highIndex(child)], entries[highIndex(node)]) <= 0) {
                return;
            }
            swap(highIndex(node), highIndex(child));
            node = child;
            normalize(node);
        }
    }

    private int compare(Entry<T> left, Entry<T> right) {
        return order.compare(left.item, right.item);
    }

    private void swap(int left, int right) {
        if (left == right) {
            return;
        }
        Entry<T> temporary = entries[left];
        entries[left] = entries[right];
        entries[right] = temporary;
        entries[left].index = left;
        entries[right].index = right;
    }

    private void publishSnapshot() {
        if (size == 0) {
            snapshot = new Snapshot<T>(0, null, null);
            return;
        }
        T min = entries[0].item;
        T max = entries[size == 1 ? 0 : 1].item;
        snapshot = new Snapshot<T>(size, min, max);
    }
}

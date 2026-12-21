interface Order<T> {
    int compare(T left, T right);
}

@IntervalHeap.ThreadSafe
public final class IntervalHeap<T> {
    @interface ThreadSafe {}

    public static final class Handle<E> {
        private final IntervalHeap<E> owner;
        private Entry<E> entry;

        private Handle(IntervalHeap<E> owner, Entry<E> entry) {
            this.owner = owner;
            this.entry = entry;
        }
    }

    private static final class Entry<E> {
        E item;
        int index;
        Handle<E> handle;

        Entry(E item) {
            this.item = item;
        }
    }

    private final Order<T> order;
    private final Object lock = new Object();
    private Entry<T>[] entries;
    private int size;

    @SuppressWarnings("unchecked")
    public IntervalHeap(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.entries = (Entry<T>[]) new Entry[8];
    }

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        synchronized (lock) {
            Entry<T> entry = new Entry<T>(item);
            Handle<T> handle = new Handle<T>(this, entry);
            entry.handle = handle;
            insert(entry);
            return handle;
        }
    }

    public T findMin() {
        synchronized (lock) {
            ensureNotEmpty();
            return entries[0].item;
        }
    }

    public T findMax() {
        synchronized (lock) {
            ensureNotEmpty();
            return entries[size == 1 ? 0 : 1].item;
        }
    }

    public T deleteMin() {
        synchronized (lock) {
            ensureNotEmpty();
            return removeAt(0);
        }
    }

    public T deleteMax() {
        synchronized (lock) {
            ensureNotEmpty();
            return removeAt(size == 1 ? 0 : 1);
        }
    }

    public T delete(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }
        synchronized (lock) {
            Entry<T> entry = checkedEntry(handle);
            T oldItem = entry.item;
            removeEntry(entry);
            return oldItem;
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
            Entry<T> entry = checkedEntry(handle);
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

    private void ensureNotEmpty() {
        if (size == 0) {
            throw new IllegalStateException("heap is empty");
        }
    }

    private Entry<T> checkedEntry(Handle<T> handle) {
        if (handle.owner != this || handle.entry == null
                || handle.entry.handle != handle) {
            throw new IllegalArgumentException("foreign or invalid handle");
        }
        return handle.entry;
    }

    private T removeAt(int index) {
        Entry<T> entry = entries[index];
        T item = entry.item;
        removeEntry(entry);
        return item;
    }

    private void removeEntry(Entry<T> entry) {
        Handle<T> handle = entry.handle;
        handle.entry = null;
        entry.handle = null;
        entry.index = -1;
        rebuildWithout(entry);
    }

    private void rebuildWithout(Entry<T> removed) {
        @SuppressWarnings("unchecked")
        Entry<T>[] old = (Entry<T>[]) new Entry[size];
        System.arraycopy(entries, 0, old, 0, size);

        size = 0;
        for (int i = 0; i < old.length; i++) {
            if (old[i] != removed) {
                insert(old[i]);
            }
        }
    }

    private void rebuild() {
        @SuppressWarnings("unchecked")
        Entry<T>[] old = (Entry<T>[]) new Entry[size];
        System.arraycopy(entries, 0, old, 0, size);

        size = 0;
        for (int i = 0; i < old.length; i++) {
            insert(old[i]);
        }
    }

    private void insert(Entry<T> entry) {
        ensureCapacity(size + 1);

        int index = size;
        entries[index] = entry;
        entry.index = index;
        size++;

        if ((index & 1) == 0) {
            int parent = index - 2;
            if (parent >= 0) {
                if (order.compare(entries[index].item, entries[parent].item) < 0) {
                    swap(index, parent);
                    bubbleLow(parent);
                } else if (order.compare(entries[index].item,
                        entries[parent + 1].item) > 0) {
                    swap(index, parent + 1);
                    bubbleHigh(parent + 1);
                }
            }
        } else {
            int low = index - 1;
            if (order.compare(entries[index].item, entries[low].item) < 0) {
                swap(index, low);
                bubbleLow(low);
            } else {
                bubbleHigh(index);
            }
        }
    }

    private void bubbleLow(int index) {
        while (index >= 2) {
            int parent = index - 2;
            if (order.compare(entries[index].item, entries[parent].item) >= 0) {
                break;
            }
            swap(index, parent);
            index = parent;
        }
    }

    private void bubbleHigh(int index) {
        while (index >= 3) {
            int parent = index - 2;
            if (order.compare(entries[index].item, entries[parent].item) <= 0) {
                break;
            }
            swap(index, parent);
            index = parent;
        }
    }

    private void swap(int left, int right) {
        Entry<T> temporary = entries[left];
        entries[left] = entries[right];
        entries[right] = temporary;
        entries[left].index = left;
        entries[right].index = right;
    }

    private void ensureCapacity(int needed) {
        if (needed <= entries.length) {
            return;
        }
        int newLength = entries.length * 2;
        if (newLength < needed) {
            newLength = needed;
        }
        @SuppressWarnings("unchecked")
        Entry<T>[] replacement = (Entry<T>[]) new Entry[newLength];
        System.arraycopy(entries, 0, replacement, 0, size);
        entries = replacement;
    }
}

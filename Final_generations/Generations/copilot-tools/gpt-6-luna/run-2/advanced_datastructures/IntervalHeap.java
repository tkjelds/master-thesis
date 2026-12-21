import java.lang.reflect.Array;

@IntervalHeap.ThreadSafe
public final class IntervalHeap<T> {
    @interface ThreadSafe {}

    public interface Order<T> {
        int compare(T left, T right);
    }

    public static final class Handle<T> {
        private Object owner;
        private int node;
        private boolean high;
        private boolean active;

        private Handle(Object owner) {
            this.owner = owner;
            this.active = true;
        }
    }

    private static final class Entry<E> {
        E item;
        final Handle<E> handle;

        Entry(E item, Handle<E> handle) {
            this.item = item;
            this.handle = handle;
        }
    }

    private final Order<T> order;
    private final Object mutationLock = new Object();
    private Entry<T>[] lows;
    private Entry<T>[] highs;
    private int size;

    public IntervalHeap(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.lows = newEntryArray(4);
        this.highs = newEntryArray(4);
    }

    @SuppressWarnings("unchecked")
    private Entry<T>[] newEntryArray(int length) {
        return (Entry<T>[]) Array.newInstance(Entry.class, length);
    }

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        synchronized (mutationLock) {
            Handle<T> handle = new Handle<T>(this);
            insertExisting(new Entry<T>(item, handle));
            return handle;
        }
    }

    public T findMin() {
        synchronized (mutationLock) {
            if (size == 0) {
                throw new IllegalStateException("heap is empty");
            }
            return lows[0].item;
        }
    }

    public T findMax() {
        synchronized (mutationLock) {
            if (size == 0) {
                throw new IllegalStateException("heap is empty");
            }
            Entry<T> max = highs[0] == null ? lows[0] : highs[0];
            return max.item;
        }
    }

    public T deleteMin() {
        synchronized (mutationLock) {
            if (size == 0) {
                throw new IllegalStateException("heap is empty");
            }
            Entry<T> removed = lows[0];
            removeAndRebuild(removed);
            return removed.item;
        }
    }

    public T deleteMax() {
        synchronized (mutationLock) {
            if (size == 0) {
                throw new IllegalStateException("heap is empty");
            }
            Entry<T> removed = highs[0] == null ? lows[0] : highs[0];
            removeAndRebuild(removed);
            return removed.item;
        }
    }

    public T delete(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }
        synchronized (mutationLock) {
            Entry<T> entry = validate(handle);
            removeAndRebuild(entry);
            return entry.item;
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
            Entry<T> entry = validate(handle);
            T oldItem = entry.item;
            entry.item = item;
            rebuild(null);
            return oldItem;
        }
    }

    public int size() {
        synchronized (mutationLock) {
            return size;
        }
    }

    private Entry<T> validate(Handle<T> handle) {
        if (handle.owner != this || !handle.active) {
            throw new IllegalArgumentException("foreign or invalidated handle");
        }
        int node = handle.node;
        if (node < 0 || node >= lows.length) {
            throw new IllegalArgumentException("invalid handle");
        }
        Entry<T> entry = handle.high ? highs[node] : lows[node];
        if (entry == null || entry.handle != handle) {
            throw new IllegalArgumentException("invalid handle");
        }
        return entry;
    }

    private void removeAndRebuild(Entry<T> removed) {
        removed.handle.active = false;
        removed.handle.owner = null;
        rebuild(removed);
    }

    private void rebuild(Entry<T> excluded) {
        Entry<T>[] entries = newEntryArray(size);
        int count = 0;
        for (int i = 0; i < lows.length; i++) {
            Entry<T> low = lows[i];
            Entry<T> high = highs[i];
            if (low != null && low != excluded) {
                entries[count++] = low;
            }
            if (high != null && high != excluded) {
                entries[count++] = high;
            }
        }

        for (int i = 0; i < lows.length; i++) {
            lows[i] = null;
            highs[i] = null;
        }
        size = 0;
        for (int i = 0; i < count; i++) {
            insertExisting(entries[i]);
        }
    }

    private void insertExisting(Entry<T> entry) {
        ensureCapacity((size + 2) / 2);
        int oldSize = size;
        int node = oldSize / 2;

        if ((oldSize & 1) == 0) {
            if (oldSize == 0) {
                lows[0] = entry;
                setLocation(entry, 0, false);
            } else {
                int parent = (node - 1) / 2;
                if (order.compare(entry.item, lows[parent].item) < 0) {
                    lows[node] = lows[parent];
                    setLocation(lows[node], node, false);
                    lows[parent] = entry;
                    setLocation(entry, parent, false);
                    siftUpLow(parent);
                } else if (order.compare(entry.item, highs[parent].item) > 0) {
                    lows[node] = highs[parent];
                    setLocation(lows[node], node, false);
                    highs[parent] = entry;
                    setLocation(entry, parent, true);
                    siftUpHigh(parent);
                } else {
                    lows[node] = entry;
                    setLocation(entry, node, false);
                }
            }
        } else {
            Entry<T> oldLow = lows[node];
            highs[node] = entry;
            setLocation(entry, node, true);
            if (order.compare(entry.item, oldLow.item) < 0) {
                lows[node] = entry;
                highs[node] = oldLow;
                setLocation(entry, node, false);
                setLocation(oldLow, node, true);
                siftUpLow(node);
            } else {
                siftUpHigh(node);
            }
        }
        size++;
    }

    private void ensureCapacity(int nodes) {
        if (nodes <= lows.length) {
            return;
        }
        int capacity = lows.length;
        while (capacity < nodes) {
            capacity = capacity * 2;
        }
        Entry<T>[] newLows = newEntryArray(capacity);
        Entry<T>[] newHighs = newEntryArray(capacity);
        System.arraycopy(lows, 0, newLows, 0, lows.length);
        System.arraycopy(highs, 0, newHighs, 0, highs.length);
        lows = newLows;
        highs = newHighs;
    }

    private void siftUpLow(int node) {
        while (node > 0) {
            int parent = (node - 1) / 2;
            if (order.compare(lows[node].item, lows[parent].item) >= 0) {
                return;
            }
            Entry<T> temp = lows[node];
            lows[node] = lows[parent];
            lows[parent] = temp;
            setLocation(lows[node], node, false);
            setLocation(lows[parent], parent, false);
            node = parent;
        }
    }

    private void siftUpHigh(int node) {
        while (node > 0) {
            int parent = (node - 1) / 2;
            if (order.compare(highs[node].item, highs[parent].item) <= 0) {
                return;
            }
            Entry<T> temp = highs[node];
            highs[node] = highs[parent];
            highs[parent] = temp;
            setLocation(highs[node], node, true);
            setLocation(highs[parent], parent, true);
            node = parent;
        }
    }

    private void setLocation(Entry<T> entry, int node, boolean high) {
        entry.handle.node = node;
        entry.handle.high = high;
        entry.handle.active = true;
    }
}

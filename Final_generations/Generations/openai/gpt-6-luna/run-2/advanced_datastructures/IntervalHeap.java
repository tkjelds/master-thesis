@IntervalHeap.ThreadSafe
public final class IntervalHeap<T> {
    @interface ThreadSafe {}

    public interface Order<E> {
        int compare(E left, E right);
    }

    public static final class Handle<E> {
        private final Object owner;
        private final Entry<E> entry;

        private Handle(Object owner, Entry<E> entry) {
            this.owner = owner;
            this.entry = entry;
        }
    }

    private static final class Entry<E> {
        private E item;
        private Handle<E> handle;
        private int node;
        private boolean high;
        private boolean alive;

        private Entry(E item) {
            this.item = item;
            this.alive = true;
        }
    }

    private static final class Snapshot<E> {
        private final int size;
        private final E min;
        private final E max;

        private Snapshot(int size, E min, E max) {
            this.size = size;
            this.min = min;
            this.max = max;
        }
    }

    private final Order<? super T> order;
    private final Object owner = new Object();
    private final Object mutationLock = new Object();

    private Entry<T>[] entries;
    private int count;
    private volatile Snapshot<T> snapshot;

    @SuppressWarnings("unchecked")
    public IntervalHeap(Order<? super T> order) {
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
            ensureCapacity(count + 1);

            Entry<T> entry = new Entry<T>(item);
            Handle<T> handle = new Handle<T>(owner, entry);
            entry.handle = handle;

            int oldCount = count;
            if ((oldCount & 1) == 0) {
                int node = oldCount / 2;
                entries[oldCount] = entry;
                setLocation(entry, node, false);
                count = oldCount + 1;
                fixLow(node);
            } else {
                int node = oldCount / 2;
                entries[oldCount] = entry;
                setLocation(entry, node, true);
                count = oldCount + 1;
                repairNode(node);
            }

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
            if (count == 0) {
                throw new IllegalStateException("heap is empty");
            }
            Entry<T> entry = entries[0];
            T item = entry.item;
            removeEntry(entry);
            publishSnapshot();
            return item;
        }
    }

    public T deleteMax() {
        synchronized (mutationLock) {
            if (count == 0) {
                throw new IllegalStateException("heap is empty");
            }
            Entry<T> entry = count == 1 ? entries[0] : entries[1];
            T item = entry.item;
            removeEntry(entry);
            publishSnapshot();
            return item;
        }
    }

    public T delete(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }

        synchronized (mutationLock) {
            Entry<T> entry = validateHandle(handle);
            T item = entry.item;
            removeEntry(entry);
            publishSnapshot();
            return item;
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
            Entry<T> entry = validateHandle(handle);
            T oldItem = entry.item;
            entry.item = item;
            repairNode(entry.node);
            publishSnapshot();
            return oldItem;
        }
    }

    public int size() {
        return snapshot.size;
    }

    private Entry<T> validateHandle(Handle<T> handle) {
        if (handle.owner != owner) {
            throw new IllegalArgumentException("foreign handle");
        }
        Entry<T> entry = handle.entry;
        if (entry == null || entry.handle != handle || !entry.alive) {
            throw new IllegalArgumentException("invalid handle");
        }
        return entry;
    }

    private void removeEntry(Entry<T> removed) {
        int target = slot(removed.node, removed.high);
        int last = count - 1;

        if (target != last) {
            Entry<T> moved = entries[last];
            entries[target] = moved;
            setLocation(moved, target / 2, (target & 1) != 0);
        }
        entries[last] = null;
        count--;

        removed.alive = false;
        removed.node = -1;

        if (target != last && target < count) {
            repairNode(target / 2);
        }
    }

    private void repairNode(int node) {
        int lowSlot = slot(node, false);
        int highSlot = slot(node, true);

        if (highSlot < count
                && order.compare(entries[lowSlot].item, entries[highSlot].item) > 0) {
            Entry<T> low = entries[lowSlot];
            Entry<T> high = entries[highSlot];
            entries[lowSlot] = high;
            entries[highSlot] = low;
            setLocation(high, node, false);
            setLocation(low, node, true);
        }

        fixLow(node);
        if (slot(node, true) < count) {
            fixHigh(node);
        }
    }

    private void fixLow(int node) {
        if (node <= 0 || slot(node, false) >= count) {
            return;
        }

        int parent = (node - 1) / 2;
        if (order.compare(entries[slot(node, false)].item,
                          entries[slot(parent, false)].item) < 0) {
            int current = node;
            while (current > 0) {
                parent = (current - 1) / 2;
                if (order.compare(entries[slot(current, false)].item,
                                  entries[slot(parent, false)].item) >= 0) {
                    break;
                }
                swapSlots(slot(current, false), slot(parent, false));
                current = parent;
            }
        } else {
            siftLowDown(node);
        }
    }

    private void siftLowDown(int node) {
        int nodeCount = (count + 1) / 2;
        int current = node;

        while (true) {
            int left = current * 2 + 1;
            if (left >= nodeCount) {
                return;
            }

            int best = left;
            int right = left + 1;
            if (right < nodeCount
                    && order.compare(entries[slot(right, false)].item,
                                     entries[slot(left, false)].item) < 0) {
                best = right;
            }

            if (order.compare(entries[slot(best, false)].item,
                              entries[slot(current, false)].item) >= 0) {
                return;
            }

            swapSlots(slot(current, false), slot(best, false));
            current = best;
        }
    }

    private void fixHigh(int node) {
        if (node <= 0 || slot(node, true) >= count) {
            return;
        }

        int parent = (node - 1) / 2;
        if (order.compare(entries[slot(node, true)].item,
                          entries[slot(parent, true)].item) > 0) {
            int current = node;
            while (current > 0) {
                parent = (current - 1) / 2;
                if (order.compare(entries[slot(current, true)].item,
                                  entries[slot(parent, true)].item) <= 0) {
                    break;
                }
                swapSlots(slot(current, true), slot(parent, true));
                current = parent;
            }
        } else {
            siftHighDown(node);
        }
    }

    private void siftHighDown(int node) {
        int nodeCount = (count + 1) / 2;
        int current = node;

        while (true) {
            int left = current * 2 + 1;
            if (left >= nodeCount) {
                return;
            }

            int best = left;
            int right = left + 1;
            if (right < nodeCount
                    && slot(right, true) < count
                    && order.compare(entries[slot(right, true)].item,
                                     entries[slot(left, true)].item) > 0) {
                best = right;
            }

            if (slot(best, true) >= count
                    || order.compare(entries[slot(best, true)].item,
                                     entries[slot(current, true)].item) <= 0) {
                return;
            }

            swapSlots(slot(current, true), slot(best, true));
            current = best;
        }
    }

    private void swapSlots(int first, int second) {
        Entry<T> a = entries[first];
        Entry<T> b = entries[second];
        entries[first] = b;
        entries[second] = a;

        setLocation(b, first / 2, (first & 1) != 0);
        setLocation(a, second / 2, (second & 1) != 0);
    }

    private void setLocation(Entry<T> entry, int node, boolean high) {
        entry.node = node;
        entry.high = high;
    }

    private int slot(int node, boolean high) {
        return node * 2 + (high ? 1 : 0);
    }

    @SuppressWarnings("unchecked")
    private void ensureCapacity(int needed) {
        if (needed <= entries.length) {
            return;
        }

        int newCapacity = entries.length;
        while (newCapacity < needed) {
            newCapacity = newCapacity * 2;
        }

        Entry<T>[] grown = (Entry<T>[]) new Entry<?>[newCapacity];
        System.arraycopy(entries, 0, grown, 0, count);
        entries = grown;
    }

    private void publishSnapshot() {
        if (count == 0) {
            snapshot = new Snapshot<T>(0, null, null);
        } else {
            T min = entries[0].item;
            T max = count == 1 ? min : entries[1].item;
            snapshot = new Snapshot<T>(count, min, max);
        }
    }
}

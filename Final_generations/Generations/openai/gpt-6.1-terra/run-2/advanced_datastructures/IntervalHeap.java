interface Order<T> {
    int compare(T left, T right);
}

/*
 * Handles expose no location or mutation methods. Only IntervalHeap can
 * create the private handle implementation that it accepts.
 */
@Handle.ThreadSafe
abstract class Handle<T> {
    @interface ThreadSafe {}

    Handle() {
    }
}

@IntervalHeap.ThreadSafe
public final class IntervalHeap<T> {
    @interface ThreadSafe {}

    private static final class Token<E> extends Handle<E> {
        private final IntervalHeap<?> owner;
        private int index;

        private Token(IntervalHeap<?> owner, int index) {
            this.owner = owner;
            this.index = index;
        }
    }

    private static final class Entry<E> {
        private E item;
        private final Token<E> token;

        private Entry(E item, Token<E> token) {
            this.item = item;
            this.token = token;
        }
    }

    /*
     * Readers can run concurrently. Writers have exclusive access, and
     * waiting writers prevent new readers from indefinitely postponing them.
     */
    private static final class ReadWriteGate {
        private final Object monitor = new Object();
        private int readers;
        private int waitingWriters;
        private boolean writer;

        private void readLock() {
            boolean interrupted = false;
            synchronized (monitor) {
                while (writer || waitingWriters != 0) {
                    try {
                        monitor.wait();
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

        private void readUnlock() {
            synchronized (monitor) {
                readers--;
                if (readers == 0) {
                    monitor.notifyAll();
                }
            }
        }

        private void writeLock() {
            boolean interrupted = false;
            synchronized (monitor) {
                waitingWriters++;
                while (writer || readers != 0) {
                    try {
                        monitor.wait();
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

        private void writeUnlock() {
            synchronized (monitor) {
                writer = false;
                monitor.notifyAll();
            }
        }
    }

    private final Order<T> order;
    private final ReadWriteGate gate = new ReadWriteGate();
    private Entry<T>[] entries;
    private int count;

    @SuppressWarnings("unchecked")
    public IntervalHeap(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
        this.entries = (Entry<T>[]) new Entry<?>[8];
    }

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        gate.writeLock();
        try {
            if (count == Integer.MAX_VALUE) {
                throw new OutOfMemoryError("Interval heap is too large");
            }
            ensureCapacity(count + 1);
            Token<T> token = new Token<T>(this, count);
            entries[count] = new Entry<T>(item, token);
            count++;
            repairNode((count - 1) >>> 1);
            return token;
        } finally {
            gate.writeUnlock();
        }
    }

    public T findMin() {
        gate.readLock();
        try {
            if (count == 0) {
                throw new IllegalStateException("Heap is empty");
            }
            return entries[0].item;
        } finally {
            gate.readUnlock();
        }
    }

    public T findMax() {
        gate.readLock();
        try {
            if (count == 0) {
                throw new IllegalStateException("Heap is empty");
            }
            return entries[count == 1 ? 0 : 1].item;
        } finally {
            gate.readUnlock();
        }
    }

    public T deleteMin() {
        gate.writeLock();
        try {
            if (count == 0) {
                throw new IllegalStateException("Heap is empty");
            }
            return removeAt(0);
        } finally {
            gate.writeUnlock();
        }
    }

    public T deleteMax() {
        gate.writeLock();
        try {
            if (count == 0) {
                throw new IllegalStateException("Heap is empty");
            }
            return removeAt(count == 1 ? 0 : 1);
        } finally {
            gate.writeUnlock();
        }
    }

    public T delete(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException();
        }

        gate.writeLock();
        try {
            Token<T> token = checkedToken(handle);
            return removeAt(token.index);
        } finally {
            gate.writeUnlock();
        }
    }

    public T replace(Handle<T> handle, T item) {
        if (handle == null || item == null) {
            throw new NullPointerException();
        }

        gate.writeLock();
        try {
            Token<T> token = checkedToken(handle);
            Entry<T> entry = entries[token.index];
            T old = entry.item;
            entry.item = item;
            repairNode(token.index >>> 1);
            return old;
        } finally {
            gate.writeUnlock();
        }
    }

    public int size() {
        gate.readLock();
        try {
            return count;
        } finally {
            gate.readUnlock();
        }
    }

    @SuppressWarnings("unchecked")
    private Token<T> checkedToken(Handle<T> handle) {
        if (!(handle instanceof Token<?>)) {
            throw new IllegalArgumentException("Foreign handle");
        }
        Token<T> token = (Token<T>) handle;
        if (token.owner != this || token.index < 0) {
            throw new IllegalArgumentException("Foreign or invalid handle");
        }
        return token;
    }

    @SuppressWarnings("unchecked")
    private void ensureCapacity(int needed) {
        if (needed <= entries.length) {
            return;
        }
        int capacity = entries.length + (entries.length >>> 1) + 1;
        if (capacity < 0 || capacity < needed) {
            capacity = needed;
        }
        Entry<T>[] grown = (Entry<T>[]) new Entry<?>[capacity];
        for (int i = 0; i < count; i++) {
            grown[i] = entries[i];
        }
        entries = grown;
    }

    private T removeAt(int index) {
        Entry<T> removed = entries[index];
        int last = count - 1;
        Entry<T> moved = entries[last];
        entries[last] = null;
        count = last;
        removed.token.index = -1;

        if (index != last) {
            entries[index] = moved;
            moved.token.index = index;
            repairNode(index >>> 1);
        }
        return removed.item;
    }

    private int compare(int first, int second) {
        return order.compare(entries[first].item, entries[second].item);
    }

    private void swap(int first, int second) {
        Entry<T> a = entries[first];
        Entry<T> b = entries[second];
        entries[first] = b;
        entries[second] = a;
        b.token.index = first;
        a.token.index = second;
    }

    private int lowIndex(int node) {
        return node << 1;
    }

    private int highIndex(int node) {
        int low = node << 1;
        return low + 1 < count ? low + 1 : low;
    }

    private int nodeCount() {
        return (count >>> 1) + (count & 1);
    }

    private void normalize(int node) {
        int low = lowIndex(node);
        int high = highIndex(node);
        if (low != high && compare(low, high) > 0) {
            swap(low, high);
        }
    }

    /*
     * Only this node can initially have invalid endpoints. Normalizing it
     * can change both endpoints, so repair the low and high heaps separately.
     */
    private void repairNode(int node) {
        normalize(node);

        if (node != 0 &&
                compare(lowIndex(node), lowIndex((node - 1) >>> 1)) < 0) {
            bubbleLow(node);
        } else {
            sinkLow(node);
        }

        if (node != 0 &&
                compare(highIndex(node), highIndex((node - 1) >>> 1)) > 0) {
            bubbleHigh(node);
        } else {
            sinkHigh(node);
        }
    }

    private void bubbleLow(int node) {
        while (node != 0) {
            int parent = (node - 1) >>> 1;
            int currentIndex = lowIndex(node);
            int parentIndex = lowIndex(parent);
            if (compare(currentIndex, parentIndex) >= 0) {
                break;
            }
            swap(currentIndex, parentIndex);
            node = parent;
        }
    }

    private void bubbleHigh(int node) {
        while (node != 0) {
            int parent = (node - 1) >>> 1;
            int currentIndex = highIndex(node);
            int parentIndex = highIndex(parent);
            if (compare(currentIndex, parentIndex) <= 0) {
                break;
            }
            swap(currentIndex, parentIndex);
            node = parent;
        }
    }

    private void sinkLow(int node) {
        int nodes = nodeCount();
        while (node < nodes / 2) {
            int child = (node << 1) + 1;
            int right = child + 1;
            if (right < nodes &&
                    compare(lowIndex(right), lowIndex(child)) < 0) {
                child = right;
            }
            if (compare(lowIndex(node), lowIndex(child)) <= 0) {
                break;
            }
            swap(lowIndex(node), lowIndex(child));
            normalize(child);
            node = child;
        }
    }

    private void sinkHigh(int node) {
        int nodes = nodeCount();
        while (node < nodes / 2) {
            int child = (node << 1) + 1;
            int right = child + 1;
            if (right < nodes &&
                    compare(highIndex(right), highIndex(child)) > 0) {
                child = right;
            }
            if (compare(highIndex(node), highIndex(child)) >= 0) {
                break;
            }
            swap(highIndex(node), highIndex(child));
            normalize(child);
            node = child;
        }
    }
}

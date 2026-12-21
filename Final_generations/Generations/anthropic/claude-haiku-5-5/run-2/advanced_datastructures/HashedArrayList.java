@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}


    private static final int INITIAL_CAPACITY = 16;

    // Reader-writer coordination built from one monitor. Readers share the lock;
    // writers are exclusive. Waiting writers block new readers (writer preference).
    private final Object monitor = new Object();
    private int readers;
    private boolean writer;
    private int waitingWriters;

    // Sequence storage. Positions 0..size-1 are valid.
    private Object[] items;
    private int[] hashes;

    // Hash index: buckets[b] holds (position + 1) of the chain head, 0 means empty.
    // next[p] holds (position + 1) of the next entry in the same chain, 0 means end.
    // buckets.length == items.length, always a power of two, so load factor <= 1.
    private int[] buckets;
    private int[] next;

    private int size;

    public HashedArrayList() {
        items = new Object[INITIAL_CAPACITY];
        hashes = new int[INITIAL_CAPACITY];
        buckets = new int[INITIAL_CAPACITY];
        next = new int[INITIAL_CAPACITY];
        size = 0;
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    public boolean add(T item) {
        checkNotNull(item);
        int h = item.hashCode();
        lockWrite();
        try {
            if (find(item, h) >= 0) {
                return false;
            }
            ensureCapacity(size + 1);
            items[size] = item;
            hashes[size] = h;
            size++;
            linkIndex(size - 1);
            return true;
        } finally {
            unlockWrite();
        }
    }

    public boolean insert(int index, T item) {
        checkNotNull(item);
        int h = item.hashCode();
        lockWrite();
        try {
            if (index < 0 || index > size) {
                throw new IndexOutOfBoundsException("index: " + index + ", size: " + size);
            }
            if (find(item, h) >= 0) {
                return false;
            }
            ensureCapacity(size + 1);
            System.arraycopy(items, index, items, index + 1, size - index);
            System.arraycopy(hashes, index, hashes, index + 1, size - index);
            items[index] = item;
            hashes[index] = h;
            size++;
            rebuildIndex();
            return true;
        } finally {
            unlockWrite();
        }
    }

    @SuppressWarnings("unchecked")
    public T get(int index) {
        lockRead();
        try {
            checkIndex(index);
            return (T) items[index];
        } finally {
            unlockRead();
        }
    }

    @SuppressWarnings("unchecked")
    public T set(int index, T item) {
        checkNotNull(item);
        int h = item.hashCode();
        lockWrite();
        try {
            checkIndex(index);
            int existing = find(item, h);
            if (existing >= 0 && existing != index) {
                throw new IllegalArgumentException("equal item already present at index " + existing);
            }
            T old = (T) items[index];
            items[index] = item;
            hashes[index] = h;
            if (existing != index) {
                // Hash or identity of the entry changed: relink the index.
                rebuildIndex();
            }
            return old;
        } finally {
            unlockWrite();
        }
    }

    @SuppressWarnings("unchecked")
    public T removeAt(int index) {
        lockWrite();
        try {
            checkIndex(index);
            return removeAtInternal(index);
        } finally {
            unlockWrite();
        }
    }

    public boolean remove(T item) {
        checkNotNull(item);
        int h = item.hashCode();
        lockWrite();
        try {
            int p = find(item, h);
            if (p < 0) {
                return false;
            }
            removeAtInternal(p);
            return true;
        } finally {
            unlockWrite();
        }
    }

    public boolean contains(T item) {
        checkNotNull(item);
        int h = item.hashCode();
        lockRead();
        try {
            return find(item, h) >= 0;
        } finally {
            unlockRead();
        }
    }

    public int indexOf(T item) {
        checkNotNull(item);
        int h = item.hashCode();
        lockRead();
        try {
            return find(item, h);
        } finally {
            unlockRead();
        }
    }

    public int size() {
        lockRead();
        try {
            return size;
        } finally {
            unlockRead();
        }
    }

    public Object[] snapshot() {
        lockRead();
        try {
            Object[] out = new Object[size];
            for (int i = 0; i < size; i++) {
                out[i] = items[i];
            }
            return out;
        } finally {
            unlockRead();
        }
    }

    // ------------------------------------------------------------------
    // Internal helpers (caller must hold the appropriate lock)
    // ------------------------------------------------------------------

    private static void checkNotNull(Object o) {
        if (o == null) {
            throw new NullPointerException("null items are not permitted");
        }
    }

    private void checkIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + size);
        }
    }

    private int bucketOf(int h) {
        return (h ^ (h >>> 16)) & (buckets.length - 1);
    }

    private int find(Object item, int h) {
        int p = buckets[bucketOf(h)] - 1;
        while (p >= 0) {
            if (hashes[p] == h && item.equals(items[p])) {
                return p;
            }
            p = next[p] - 1;
        }
        return -1;
    }

    private void linkIndex(int pos) {
        int b = bucketOf(hashes[pos]);
        next[pos] = buckets[b];
        buckets[b] = pos + 1;
    }

    private void rebuildIndex() {
        for (int i = 0; i < buckets.length; i++) {
            buckets[i] = 0;
        }
        for (int i = 0; i < size; i++) {
            linkIndex(i);
        }
    }

    private void ensureCapacity(int min) {
        if (items.length >= min) {
            return;
        }
        int newCap = items.length;
        while (newCap < min) {
            newCap <<= 1;
        }
        // Build all new structures before publishing them; readers cannot
        // observe this because the write lock is held throughout.
        Object[] newItems = new Object[newCap];
        int[] newHashes = new int[newCap];
        for (int i = 0; i < size; i++) {
            newItems[i] = items[i];
            newHashes[i] = hashes[i];
        }
        items = newItems;
        hashes = newHashes;
        next = new int[newCap];
        buckets = new int[newCap];
        rebuildIndex();
    }

    @SuppressWarnings("unchecked")
    private T removeAtInternal(int index) {
        T old = (T) items[index];
        System.arraycopy(items, index + 1, items, index, size - index - 1);
        System.arraycopy(hashes, index + 1, hashes, index, size - index - 1);
        size--;
        items[size] = null;
        hashes[size] = 0;
        rebuildIndex();
        return old;
    }

    // ------------------------------------------------------------------
    // Reader-writer lock using only monitors (wait/notifyAll in while loops)
    // ------------------------------------------------------------------

    private void lockRead() {
        boolean interrupted = false;
        synchronized (monitor) {
            while (writer || waitingWriters > 0) {
                try {
                    monitor.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            readers++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void unlockRead() {
        synchronized (monitor) {
            readers--;
            if (readers == 0) {
                monitor.notifyAll();
            }
        }
    }

    private void lockWrite() {
        boolean interrupted = false;
        synchronized (monitor) {
            waitingWriters++;
            while (writer || readers > 0) {
                try {
                    monitor.wait();
                } catch (InterruptedException e) {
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

    private void unlockWrite() {
        synchronized (monitor) {
            writer = false;
            monitor.notifyAll();
        }
    }
}

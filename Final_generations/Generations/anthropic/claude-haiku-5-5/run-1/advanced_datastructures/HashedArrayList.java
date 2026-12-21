@HashedArrayList.ThreadSafe
@SuppressWarnings("unchecked")
public final class HashedArrayList<T> {
    @interface ThreadSafe {}


    private static final int INITIAL_CAPACITY = 16;

    // Monitor used for the readers-writer coordination below.
    private final Object lock = new Object();
    private int activeReaders = 0;
    private boolean writerActive = false;
    private int waitingWriters = 0;

    // Sequence state. Only mutated while holding the write permission.
    // Arrays are indexed by sequence position. Hash-table links use encoding
    // (position + 1), so 0 means "empty" and arrays need no initialization.
    private Object[] items = new Object[INITIAL_CAPACITY];
    private int[] hashes = new int[INITIAL_CAPACITY];
    private int[] next = new int[INITIAL_CAPACITY];
    private int[] buckets = new int[INITIAL_CAPACITY];
    private int size = 0;

    public HashedArrayList() {
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    public boolean add(T item) {
        requireNonNull(item);
        int h = item.hashCode();
        lockWrite();
        try {
            if (findPos(item, h) != -1) {
                return false;
            }
            appendInternal(item, h);
            return true;
        } finally {
            unlockWrite();
        }
    }

    public boolean insert(int index, T item) {
        requireNonNull(item);
        int h = item.hashCode();
        lockWrite();
        try {
            if (index < 0 || index > size) {
                throw new IndexOutOfBoundsException("index: " + index + ", size: " + size);
            }
            if (findPos(item, h) != -1) {
                return false;
            }
            if (index == size) {
                appendInternal(item, h);
            } else {
                growIfFull();
                for (int i = size - 1; i >= index; i--) {
                    items[i + 1] = items[i];
                    hashes[i + 1] = hashes[i];
                }
                items[index] = item;
                hashes[index] = h;
                size++;
                rebuildIndex();
            }
            return true;
        } finally {
            unlockWrite();
        }
    }

    public T get(int index) {
        lockRead();
        try {
            checkIndex(index);
            return (T) items[index];
        } finally {
            unlockRead();
        }
    }

    public T set(int index, T item) {
        requireNonNull(item);
        int h = item.hashCode();
        lockWrite();
        try {
            checkIndex(index);
            int p = findPos(item, h);
            if (p != -1 && p != index) {
                throw new IllegalArgumentException("equal item already present at index " + p);
            }
            T old = (T) items[index];
            chainRemove(index);
            items[index] = item;
            hashes[index] = h;
            chainAdd(index);
            return old;
        } finally {
            unlockWrite();
        }
    }

    public T removeAt(int index) {
        lockWrite();
        try {
            checkIndex(index);
            T old = (T) items[index];
            removeInternal(index);
            return old;
        } finally {
            unlockWrite();
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);
        int h = item.hashCode();
        lockWrite();
        try {
            int p = findPos(item, h);
            if (p == -1) {
                return false;
            }
            removeInternal(p);
            return true;
        } finally {
            unlockWrite();
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        int h = item.hashCode();
        lockRead();
        try {
            return findPos(item, h) != -1;
        } finally {
            unlockRead();
        }
    }

    public int indexOf(T item) {
        requireNonNull(item);
        int h = item.hashCode();
        lockRead();
        try {
            return findPos(item, h);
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
            Object[] copy = new Object[size];
            for (int i = 0; i < size; i++) {
                copy[i] = items[i];
            }
            return copy;
        } finally {
            unlockRead();
        }
    }

    // ------------------------------------------------------------------
    // Internal structure maintenance (caller must hold write permission)
    // ------------------------------------------------------------------

    private void appendInternal(T item, int h) {
        growIfFull();
        items[size] = item;
        hashes[size] = h;
        size++;
        chainAdd(size - 1);
    }

    private void removeInternal(int p) {
        for (int i = p; i < size - 1; i++) {
            items[i] = items[i + 1];
            hashes[i] = hashes[i + 1];
        }
        size--;
        items[size] = null;
        rebuildIndex();
    }

    /** Grows the sequence arrays and hash table if full; rebuilds the index when grown. */
    private void growIfFull() {
        if (size < items.length) {
            return;
        }
        int newCap = items.length * 2;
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

    private static int spread(int h) {
        return h ^ (h >>> 16);
    }

    private int bucketOf(int h) {
        return spread(h) & (buckets.length - 1);
    }

    /** Clears all buckets and re-links every live position. */
    private void rebuildIndex() {
        for (int b = 0; b < buckets.length; b++) {
            buckets[b] = 0;
        }
        for (int p = 0; p < size; p++) {
            chainAdd(p);
        }
    }

    private void chainAdd(int p) {
        int b = bucketOf(hashes[p]);
        next[p] = buckets[b];
        buckets[b] = p + 1;
    }

    private void chainRemove(int p) {
        int b = bucketOf(hashes[p]);
        int e = buckets[b];
        if (e == p + 1) {
            buckets[b] = next[p];
            next[p] = 0;
            return;
        }
        while (e != 0) {
            int q = e - 1;
            if (next[q] == p + 1) {
                next[q] = next[p];
                next[p] = 0;
                return;
            }
            e = next[q];
        }
        throw new IllegalStateException("hash index corrupted");
    }

    /** Returns the position of an item equal to key, or -1. Resolves collisions by equals. */
    private int findPos(Object key, int h) {
        int b = bucketOf(h);
        for (int e = buckets[b]; e != 0; e = next[e - 1]) {
            int p = e - 1;
            if (hashes[p] == h && items[p].equals(key)) {
                return p;
            }
        }
        return -1;
    }

    private void checkIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + size);
        }
    }

    private static void requireNonNull(Object o) {
        if (o == null) {
            throw new NullPointerException();
        }
    }

    // ------------------------------------------------------------------
    // Readers-writer coordination built from monitors only.
    // Policy: readers share access; writers are exclusive and have
    // preference over newly arriving readers to avoid writer starvation.
    // Operations never block on capacity (the structure is unbounded);
    // they only wait for lock admission, guarded by while loops.
    // ------------------------------------------------------------------

    private void lockRead() {
        boolean interrupted = false;
        synchronized (lock) {
            while (writerActive || waitingWriters > 0) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            activeReaders++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void unlockRead() {
        synchronized (lock) {
            activeReaders--;
            if (activeReaders == 0) {
                lock.notifyAll();
            }
        }
    }

    private void lockWrite() {
        boolean interrupted = false;
        synchronized (lock) {
            waitingWriters++;
            while (writerActive || activeReaders > 0) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingWriters--;
            writerActive = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void unlockWrite() {
        synchronized (lock) {
            writerActive = false;
            lock.notifyAll();
        }
    }
}

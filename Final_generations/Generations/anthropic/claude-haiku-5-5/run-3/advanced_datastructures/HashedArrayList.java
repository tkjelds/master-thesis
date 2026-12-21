@HashedArrayList.ThreadSafe
public final class HashedArrayList<T> {
    @interface ThreadSafe {}


    private final Object lock = new Object();
    private int readers;
    private boolean writer;
    private int writersWaiting;

    private Object[] elems;
    private int[] hashes;
    private int[] next;
    private int[] buckets;
    private int size;

    public HashedArrayList() {
        elems = new Object[16];
        hashes = new int[16];
        next = new int[16];
        buckets = new int[16];
        fillBuckets();
    }

    public boolean add(T item) {
        checkNotNull(item);
        acquireWrite();
        try {
            int h = item.hashCode();
            if (find(item, h) >= 0) {
                return false;
            }
            ensureCapacity();
            elems[size] = item;
            hashes[size] = h;
            int b = bucketOf(h);
            next[size] = buckets[b];
            buckets[b] = size;
            size++;
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean insert(int index, T item) {
        checkNotNull(item);
        acquireWrite();
        try {
            if (index < 0 || index > size) {
                throw new IndexOutOfBoundsException("index: " + index + ", size: " + size);
            }
            int h = item.hashCode();
            if (find(item, h) >= 0) {
                return false;
            }
            ensureCapacity();
            System.arraycopy(elems, index, elems, index + 1, size - index);
            System.arraycopy(hashes, index, hashes, index + 1, size - index);
            elems[index] = item;
            hashes[index] = h;
            size++;
            rebuildIndex();
            return true;
        } finally {
            releaseWrite();
        }
    }

    public T get(int index) {
        acquireRead();
        try {
            checkIndex(index);
            return cast(elems[index]);
        } finally {
            releaseRead();
        }
    }

    public T set(int index, T item) {
        checkNotNull(item);
        acquireWrite();
        try {
            checkIndex(index);
            int h = item.hashCode();
            int p = find(item, h);
            if (p >= 0 && p != index) {
                throw new IllegalArgumentException("equal item already present at index " + p);
            }
            T old = cast(elems[index]);
            elems[index] = item;
            hashes[index] = h;
            return old;
        } finally {
            releaseWrite();
        }
    }

    public T removeAt(int index) {
        acquireWrite();
        try {
            checkIndex(index);
            T old = cast(elems[index]);
            removeAtUnlocked(index);
            return old;
        } finally {
            releaseWrite();
        }
    }

    public boolean remove(T item) {
        checkNotNull(item);
        acquireWrite();
        try {
            int p = find(item, item.hashCode());
            if (p < 0) {
                return false;
            }
            removeAtUnlocked(p);
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean contains(T item) {
        checkNotNull(item);
        acquireRead();
        try {
            return find(item, item.hashCode()) >= 0;
        } finally {
            releaseRead();
        }
    }

    public int indexOf(T item) {
        checkNotNull(item);
        acquireRead();
        try {
            return find(item, item.hashCode());
        } finally {
            releaseRead();
        }
    }

    public int size() {
        acquireRead();
        try {
            return size;
        } finally {
            releaseRead();
        }
    }

    public Object[] snapshot() {
        acquireRead();
        try {
            Object[] result = new Object[size];
            System.arraycopy(elems, 0, result, 0, size);
            return result;
        } finally {
            releaseRead();
        }
    }

    // ---- internal helpers (caller must hold appropriate lock) ----

    @SuppressWarnings("unchecked")
    private T cast(Object o) {
        return (T) o;
    }

    private static void checkNotNull(Object o) {
        if (o == null) {
            throw new NullPointerException();
        }
    }

    private void checkIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + size);
        }
    }

    private static int spread(int h) {
        return h ^ (h >>> 16);
    }

    private int bucketOf(int h) {
        return spread(h) & (buckets.length - 1);
    }

    private void fillBuckets() {
        for (int i = 0; i < buckets.length; i++) {
            buckets[i] = -1;
        }
    }

    // Returns position of the item equal to 'item' or -1.
    private int find(Object item, int h) {
        int p = buckets[bucketOf(h)];
        while (p != -1) {
            if (hashes[p] == h && item.equals(elems[p])) {
                return p;
            }
            p = next[p];
        }
        return -1;
    }

    // Rebuilds the entire hash index from the sequence arrays: O(n).
    private void rebuildIndex() {
        fillBuckets();
        for (int i = 0; i < size; i++) {
            int b = bucketOf(hashes[i]);
            next[i] = buckets[b];
            buckets[b] = i;
        }
    }

    // Grows arrays and bucket table while preserving existing contents.
    // Arrays are fully built before being published, then the index is rebuilt.
    private void ensureCapacity() {
        if (size < elems.length) {
            return;
        }
        int newCap = elems.length * 2;
        Object[] newElems = new Object[newCap];
        int[] newHashes = new int[newCap];
        System.arraycopy(elems, 0, newElems, 0, size);
        System.arraycopy(hashes, 0, newHashes, 0, size);
        elems = newElems;
        hashes = newHashes;
        next = new int[newCap];
        buckets = new int[newCap];
        fillBuckets();
        rebuildIndex();
    }

    private void removeAtUnlocked(int p) {
        System.arraycopy(elems, p + 1, elems, p, size - p - 1);
        System.arraycopy(hashes, p + 1, hashes, p, size - p - 1);
        size--;
        elems[size] = null;
        hashes[size] = 0;
        rebuildIndex();
    }

    // ---- read/write lock built from intrinsic monitors (writer-preferring) ----

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (lock) {
            while (writer || writersWaiting > 0) {
                try {
                    lock.wait();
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

    private void releaseRead() {
        synchronized (lock) {
            readers--;
            if (readers == 0) {
                lock.notifyAll();
            }
        }
    }

    private void acquireWrite() {
        boolean interrupted = false;
        synchronized (lock) {
            writersWaiting++;
            while (writer || readers > 0) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            writersWaiting--;
            writer = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseWrite() {
        synchronized (lock) {
            writer = false;
            lock.notifyAll();
        }
    }
}

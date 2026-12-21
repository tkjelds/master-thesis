@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}

    private static final int INITIAL_ARRAY_CAPACITY = 8;
    private static final int INITIAL_TABLE_CAPACITY = 16;

    private Entry<T>[] order;
    private Entry<T>[] table;
    private int size;

    private final Object lockMonitor = new Object();
    private int activeReaders;
    private int waitingWriters;
    private boolean writerActive;

    private static final class Entry<E> {
        E item;
        int hash;
        int index;
        Entry<E> next;

        Entry(E item, int hash, int index) {
            this.item = item;
            this.hash = hash;
            this.index = index;
        }
    }

    @SuppressWarnings("unchecked")
    public HashedArrayList() {
        order = (Entry<T>[]) new Entry[INITIAL_ARRAY_CAPACITY];
        table = (Entry<T>[]) new Entry[INITIAL_TABLE_CAPACITY];
    }

    private void acquireReadLock() {
        boolean interrupted = false;
        synchronized (lockMonitor) {
            while (writerActive || waitingWriters > 0) {
                try {
                    lockMonitor.wait();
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

    private void releaseReadLock() {
        synchronized (lockMonitor) {
            activeReaders--;
            if (activeReaders == 0) {
                lockMonitor.notifyAll();
            }
        }
    }

    private void acquireWriteLock() {
        boolean interrupted = false;
        synchronized (lockMonitor) {
            waitingWriters++;
            while (writerActive || activeReaders > 0) {
                try {
                    lockMonitor.wait();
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

    private void releaseWriteLock() {
        synchronized (lockMonitor) {
            writerActive = false;
            lockMonitor.notifyAll();
        }
    }

    private static int spread(int hash) {
        return hash ^ (hash >>> 16);
    }

    private Entry<T> find(Object item, int hash) {
        int bucket = spread(hash) & (table.length - 1);
        for (Entry<T> entry = table[bucket]; entry != null; entry = entry.next) {
            if (entry.hash == hash && item.equals(entry.item)) {
                return entry;
            }
        }
        return null;
    }

    private void putEntry(Entry<T> entry) {
        int bucket = spread(entry.hash) & (table.length - 1);
        entry.next = table[bucket];
        table[bucket] = entry;
    }

    private void removeEntry(Entry<T> target) {
        int bucket = spread(target.hash) & (table.length - 1);
        Entry<T> previous = null;
        Entry<T> current = table[bucket];

        while (current != null) {
            if (current == target) {
                if (previous == null) {
                    table[bucket] = current.next;
                } else {
                    previous.next = current.next;
                }
                current.next = null;
                return;
            }
            previous = current;
            current = current.next;
        }
    }

    @SuppressWarnings("unchecked")
    private void ensureArrayCapacity(int needed) {
        if (needed <= order.length) {
            return;
        }

        int oldCapacity = order.length;
        int newCapacity = oldCapacity == 0 ? INITIAL_ARRAY_CAPACITY : oldCapacity;
        while (newCapacity < needed) {
            if (newCapacity > Integer.MAX_VALUE / 2) {
                newCapacity = Integer.MAX_VALUE;
                break;
            }
            newCapacity *= 2;
        }

        Entry<T>[] replacement = (Entry<T>[]) new Entry[newCapacity];
        for (int i = 0; i < size; i++) {
            replacement[i] = order[i];
        }
        order = replacement;
    }

    @SuppressWarnings("unchecked")
    private void ensureTableCapacity(int neededSize) {
        if (neededSize <= table.length - table.length / 4
                || table.length >= (1 << 30)) {
            return;
        }

        int newCapacity = table.length * 2;
        Entry<T>[] replacement = (Entry<T>[]) new Entry[newCapacity];

        for (int i = 0; i < table.length; i++) {
            Entry<T> entry = table[i];
            while (entry != null) {
                Entry<T> next = entry.next;
                int bucket = spread(entry.hash) & (newCapacity - 1);
                entry.next = replacement[bucket];
                replacement[bucket] = entry;
                entry = next;
            }
        }
        table = replacement;
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        acquireWriteLock();
        try {
            int hash = item.hashCode();
            if (find(item, hash) != null) {
                return false;
            }

            Entry<T> entry = new Entry<T>(item, hash, size);
            ensureArrayCapacity(size + 1);
            ensureTableCapacity(size + 1);

            order[size] = entry;
            size++;
            putEntry(entry);
            return true;
        } finally {
            releaseWriteLock();
        }
    }

    public boolean insert(int index, T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        acquireWriteLock();
        try {
            if (index < 0 || index > size) {
                throw new IndexOutOfBoundsException();
            }

            int hash = item.hashCode();
            if (find(item, hash) != null) {
                return false;
            }

            Entry<T> entry = new Entry<T>(item, hash, index);
            ensureArrayCapacity(size + 1);
            ensureTableCapacity(size + 1);

            for (int i = size; i > index; i--) {
                order[i] = order[i - 1];
                order[i].index = i;
            }
            order[index] = entry;
            size++;
            putEntry(entry);
            return true;
        } finally {
            releaseWriteLock();
        }
    }

    public T get(int index) {
        acquireReadLock();
        try {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException();
            }
            return order[index].item;
        } finally {
            releaseReadLock();
        }
    }

    public T set(int index, T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        acquireWriteLock();
        try {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException();
            }

            int hash = item.hashCode();
            Entry<T> current = order[index];
            Entry<T> duplicate = find(item, hash);

            if (duplicate != null && duplicate != current) {
                throw new IllegalArgumentException();
            }

            T previous = current.item;
            if (duplicate == current) {
                current.item = item;
                return previous;
            }

            Entry<T> replacement = new Entry<T>(item, hash, index);
            removeEntry(current);
            order[index] = replacement;
            putEntry(replacement);
            return previous;
        } finally {
            releaseWriteLock();
        }
    }

    public T removeAt(int index) {
        acquireWriteLock();
        try {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException();
            }

            Entry<T> removed = order[index];
            removeEntry(removed);

            for (int i = index; i < size - 1; i++) {
                order[i] = order[i + 1];
                order[i].index = i;
            }
            order[size - 1] = null;
            size--;

            return removed.item;
        } finally {
            releaseWriteLock();
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        acquireWriteLock();
        try {
            int hash = item.hashCode();
            Entry<T> entry = find(item, hash);
            if (entry == null) {
                return false;
            }

            removeEntry(entry);
            int index = entry.index;
            for (int i = index; i < size - 1; i++) {
                order[i] = order[i + 1];
                order[i].index = i;
            }
            order[size - 1] = null;
            size--;
            return true;
        } finally {
            releaseWriteLock();
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        acquireReadLock();
        try {
            return find(item, item.hashCode()) != null;
        } finally {
            releaseReadLock();
        }
    }

    public int indexOf(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        acquireReadLock();
        try {
            Entry<T> entry = find(item, item.hashCode());
            return entry == null ? -1 : entry.index;
        } finally {
            releaseReadLock();
        }
    }

    public int size() {
        acquireReadLock();
        try {
            return size;
        } finally {
            releaseReadLock();
        }
    }

    public Object[] snapshot() {
        acquireReadLock();
        try {
            Object[] result = new Object[size];
            for (int i = 0; i < size; i++) {
                result[i] = order[i].item;
            }
            return result;
        } finally {
            releaseReadLock();
        }
    }
}

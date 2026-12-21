@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}

    private static final class Entry {
        Object item;
        int hash;
        int index;
        Entry next;

        Entry(Object item, int hash, int index) {
            this.item = item;
            this.hash = hash;
            this.index = index;
        }
    }

    private Entry[] order = new Entry[16];
    private Entry[] buckets = new Entry[16];
    private int size;

    /*
     * Readers may run concurrently. Writers are exclusive and have preference
     * over newly arriving readers. Lock acquisition waits uninterruptibly;
     * an interrupt encountered while waiting is restored before returning.
     */
    private final Object gate = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writer;

    private void readLock() {
        boolean interrupted = false;
        synchronized (gate) {
            while (writer || waitingWriters != 0) {
                try {
                    gate.wait();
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

    private void readUnlock() {
        synchronized (gate) {
            readers--;
            if (readers == 0) {
                gate.notifyAll();
            }
        }
    }

    private void writeLock() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            while (writer || readers != 0) {
                try {
                    gate.wait();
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

    private void writeUnlock() {
        synchronized (gate) {
            writer = false;
            gate.notifyAll();
        }
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }

    private static int hash(Object item) {
        int h = item.hashCode();
        return h ^ (h >>> 16);
    }

    private Entry find(Object item, int hash) {
        Entry entry = buckets[hash & (buckets.length - 1)];
        while (entry != null) {
            if (entry.hash == hash && item.equals(entry.item)) {
                return entry;
            }
            entry = entry.next;
        }
        return null;
    }

    private void checkElementIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index: " + index);
        }
    }

    private void checkInsertIndex(int index) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("index: " + index);
        }
    }

    private void ensureOrderCapacity() {
        if (size < order.length) {
            return;
        }
        if (size == Integer.MAX_VALUE) {
            throw new OutOfMemoryError("list is too large");
        }
        long proposed = order.length + (order.length >> 1) + 1L;
        int capacity = proposed > Integer.MAX_VALUE
                ? Integer.MAX_VALUE : (int) proposed;
        Entry[] replacement = new Entry[capacity];
        for (int i = 0; i < size; i++) {
            replacement[i] = order[i];
        }
        order = replacement;
    }

    private void ensureBucketCapacity() {
        int capacity = buckets.length;
        if (size < capacity - (capacity >>> 2) || capacity == (1 << 30)) {
            return;
        }

        Entry[] replacement = new Entry[capacity << 1];
        for (int i = 0; i < capacity; i++) {
            Entry entry = buckets[i];
            while (entry != null) {
                Entry next = entry.next;
                int bucket = entry.hash & (replacement.length - 1);
                entry.next = replacement[bucket];
                replacement[bucket] = entry;
                entry = next;
            }
        }
        buckets = replacement;
    }

    private void link(Entry entry) {
        int bucket = entry.hash & (buckets.length - 1);
        entry.next = buckets[bucket];
        buckets[bucket] = entry;
    }

    private void unlink(Entry target) {
        int bucket = target.hash & (buckets.length - 1);
        Entry previous = null;
        Entry entry = buckets[bucket];
        while (entry != target) {
            previous = entry;
            entry = entry.next;
        }
        if (previous == null) {
            buckets[bucket] = entry.next;
        } else {
            previous.next = entry.next;
        }
        entry.next = null;
    }

    private boolean insertInternal(int index, T item) {
        checkInsertIndex(index);
        int itemHash = hash(item);
        if (find(item, itemHash) != null) {
            return false;
        }

        ensureOrderCapacity();
        ensureBucketCapacity();
        Entry entry = new Entry(item, itemHash, index);

        for (int i = size; i > index; i--) {
            Entry shifted = order[i - 1];
            order[i] = shifted;
            shifted.index = i;
        }
        order[index] = entry;
        link(entry);
        size++;
        return true;
    }

    @SuppressWarnings("unchecked")
    private T removeEntry(Entry entry) {
        T previous = (T) entry.item;
        int index = entry.index;
        unlink(entry);
        for (int i = index; i < size - 1; i++) {
            Entry shifted = order[i + 1];
            order[i] = shifted;
            shifted.index = i;
        }
        order[--size] = null;
        return previous;
    }

    public boolean add(T item) {
        requireItem(item);
        writeLock();
        try {
            return insertInternal(size, item);
        } finally {
            writeUnlock();
        }
    }

    public boolean insert(int index, T item) {
        requireItem(item);
        writeLock();
        try {
            return insertInternal(index, item);
        } finally {
            writeUnlock();
        }
    }

    @SuppressWarnings("unchecked")
    public T get(int index) {
        readLock();
        try {
            checkElementIndex(index);
            return (T) order[index].item;
        } finally {
            readUnlock();
        }
    }

    @SuppressWarnings("unchecked")
    public T set(int index, T item) {
        requireItem(item);
        writeLock();
        try {
            checkElementIndex(index);
            int itemHash = hash(item);
            Entry existing = find(item, itemHash);
            Entry current = order[index];
            if (existing != null && existing != current) {
                throw new IllegalArgumentException("duplicate item");
            }

            T previous = (T) current.item;
            if (existing == current) {
                current.item = item;
            } else {
                unlink(current);
                current.item = item;
                current.hash = itemHash;
                link(current);
            }
            return previous;
        } finally {
            writeUnlock();
        }
    }

    public T removeAt(int index) {
        writeLock();
        try {
            checkElementIndex(index);
            return removeEntry(order[index]);
        } finally {
            writeUnlock();
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        writeLock();
        try {
            Entry entry = find(item, hash(item));
            if (entry == null) {
                return false;
            }
            removeEntry(entry);
            return true;
        } finally {
            writeUnlock();
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        readLock();
        try {
            return find(item, hash(item)) != null;
        } finally {
            readUnlock();
        }
    }

    public int indexOf(T item) {
        requireItem(item);
        readLock();
        try {
            Entry entry = find(item, hash(item));
            return entry == null ? -1 : entry.index;
        } finally {
            readUnlock();
        }
    }

    public int size() {
        readLock();
        try {
            return size;
        } finally {
            readUnlock();
        }
    }

    public Object[] snapshot() {
        readLock();
        try {
            Object[] result = new Object[size];
            for (int i = 0; i < size; i++) {
                result[i] = order[i].item;
            }
            return result;
        } finally {
            readUnlock();
        }
    }
}

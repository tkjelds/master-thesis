@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}

    private static final int MAX_ARRAY_SIZE = Integer.MAX_VALUE - 8;
    private static final int MAX_BUCKETS = 1 << 30;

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

    private final Object gate = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writer;

    private Entry[] items = new Entry[8];
    private Entry[] buckets = new Entry[16];
    private int count;

    /*
     * Readers may run concurrently; writers have exclusive access.
     * Operations wait for access, not for items or capacity. Interruptions
     * while waiting are remembered and restored after access is acquired.
     */
    private void beginRead() {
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

    private void endRead() {
        synchronized (gate) {
            readers--;
            if (readers == 0) {
                gate.notifyAll();
            }
        }
    }

    private void beginWrite() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            try {
                while (writer || readers != 0) {
                    try {
                        gate.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                writer = true;
            } finally {
                waitingWriters--;
                if (!writer) {
                    gate.notifyAll();
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void endWrite() {
        synchronized (gate) {
            writer = false;
            gate.notifyAll();
        }
    }

    private static int hash(Object item) {
        int h = item.hashCode();
        return h ^ (h >>> 16);
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException();
        }
    }

    private void checkIndex(int index) {
        if (index < 0 || index >= count) {
            throw new IndexOutOfBoundsException();
        }
    }

    private void checkInsertIndex(int index) {
        if (index < 0 || index > count) {
            throw new IndexOutOfBoundsException();
        }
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

    private void ensureInsertCapacity() {
        if (count >= MAX_ARRAY_SIZE) {
            throw new OutOfMemoryError("List capacity exceeded");
        }

        Entry[] expandedItems = items;
        if (count == items.length) {
            int newLength = items.length <= MAX_ARRAY_SIZE / 2
                    ? items.length * 2 : MAX_ARRAY_SIZE;
            expandedItems = new Entry[newLength];
            for (int i = 0; i < count; i++) {
                expandedItems[i] = items[i];
            }
        }

        Entry[] expandedBuckets = buckets;
        if (buckets.length < MAX_BUCKETS
                && count + 1 > buckets.length - (buckets.length >>> 2)) {
            expandedBuckets = new Entry[buckets.length * 2];
        }

        if (expandedBuckets != buckets) {
            for (int i = 0; i < count; i++) {
                Entry entry = items[i];
                int bucket = entry.hash & (expandedBuckets.length - 1);
                entry.next = expandedBuckets[bucket];
                expandedBuckets[bucket] = entry;
            }
            buckets = expandedBuckets;
        }
        items = expandedItems;
    }

    private void link(Entry entry) {
        int bucket = entry.hash & (buckets.length - 1);
        entry.next = buckets[bucket];
        buckets[bucket] = entry;
    }

    private void unlink(Entry entry) {
        int bucket = entry.hash & (buckets.length - 1);
        Entry current = buckets[bucket];
        Entry previous = null;
        while (current != entry) {
            previous = current;
            current = current.next;
        }
        if (previous == null) {
            buckets[bucket] = current.next;
        } else {
            previous.next = current.next;
        }
        current.next = null;
    }

    private boolean insertLocked(int index, T item) {
        checkInsertIndex(index);
        int h = hash(item);
        if (find(item, h) != null) {
            return false;
        }

        Entry entry = new Entry(item, h, index);
        ensureInsertCapacity();
        for (int i = count; i > index; i--) {
            items[i] = items[i - 1];
            items[i].index = i;
        }
        items[index] = entry;
        link(entry);
        count++;
        return true;
    }

    @SuppressWarnings("unchecked")
    private T removeLocked(int index) {
        Entry entry = items[index];
        unlink(entry);
        for (int i = index; i < count - 1; i++) {
            items[i] = items[i + 1];
            items[i].index = i;
        }
        items[--count] = null;
        return (T) entry.item;
    }

    public boolean add(T item) {
        requireItem(item);
        beginWrite();
        try {
            return insertLocked(count, item);
        } finally {
            endWrite();
        }
    }

    public boolean insert(int index, T item) {
        requireItem(item);
        beginWrite();
        try {
            return insertLocked(index, item);
        } finally {
            endWrite();
        }
    }

    @SuppressWarnings("unchecked")
    public T get(int index) {
        beginRead();
        try {
            checkIndex(index);
            return (T) items[index].item;
        } finally {
            endRead();
        }
    }

    @SuppressWarnings("unchecked")
    public T set(int index, T item) {
        requireItem(item);
        beginWrite();
        try {
            checkIndex(index);
            int h = hash(item);
            Entry existing = find(item, h);
            Entry entry = items[index];
            if (existing != null && existing != entry) {
                throw new IllegalArgumentException("Duplicate item");
            }

            T previous = (T) entry.item;
            unlink(entry);
            entry.item = item;
            entry.hash = h;
            link(entry);
            return previous;
        } finally {
            endWrite();
        }
    }

    public T removeAt(int index) {
        beginWrite();
        try {
            checkIndex(index);
            return removeLocked(index);
        } finally {
            endWrite();
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        beginWrite();
        try {
            Entry entry = find(item, hash(item));
            if (entry == null) {
                return false;
            }
            removeLocked(entry.index);
            return true;
        } finally {
            endWrite();
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        beginRead();
        try {
            return find(item, hash(item)) != null;
        } finally {
            endRead();
        }
    }

    public int indexOf(T item) {
        requireItem(item);
        beginRead();
        try {
            Entry entry = find(item, hash(item));
            return entry == null ? -1 : entry.index;
        } finally {
            endRead();
        }
    }

    public int size() {
        beginRead();
        try {
            return count;
        } finally {
            endRead();
        }
    }

    public Object[] snapshot() {
        beginRead();
        try {
            Object[] result = new Object[count];
            for (int i = 0; i < count; i++) {
                result[i] = items[i].item;
            }
            return result;
        } finally {
            endRead();
        }
    }
}

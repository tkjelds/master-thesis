@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}

    private static final int INITIAL_CAPACITY = 16;
    private static final int MAX_TABLE_CAPACITY = 1 << 30;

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

    /*
     * Readers may operate concurrently. Writers have exclusive access and
     * are favored over newly arriving readers. Waiting is uninterruptible;
     * an interrupt received while waiting is restored before returning.
     */
    private final Object gate = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writer;

    private Entry[] elements = new Entry[INITIAL_CAPACITY];
    private Entry[] buckets = new Entry[INITIAL_CAPACITY];
    private int size;

    private void acquireRead() {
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

    private void releaseRead() {
        synchronized (gate) {
            readers--;
            if (readers == 0) {
                gate.notifyAll();
            }
        }
    }

    private void acquireWrite() {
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
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseWrite() {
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
        int bucket = hash & (buckets.length - 1);
        for (Entry e = buckets[bucket]; e != null; e = e.next) {
            if (e.hash == hash && item.equals(e.item)) {
                return e;
            }
        }
        return null;
    }

    private void checkElementIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + size);
        }
    }

    private void checkInsertionIndex(int index) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + size);
        }
    }

    private void ensureElementCapacity(int required) {
        if (required <= elements.length) {
            return;
        }
        int oldCapacity = elements.length;
        int newCapacity = oldCapacity + (oldCapacity >>> 1) + 1;
        if (newCapacity < 0 || newCapacity < required) {
            newCapacity = required;
        }
        Entry[] replacement = new Entry[newCapacity];
        for (int i = 0; i < size; i++) {
            replacement[i] = elements[i];
        }
        elements = replacement;
    }

    private void ensureTableCapacity(int required) {
        int capacity = buckets.length;
        if (capacity == MAX_TABLE_CAPACITY ||
                required <= capacity - (capacity >>> 2)) {
            return;
        }

        Entry[] replacement = new Entry[capacity << 1];
        for (int i = 0; i < capacity; i++) {
            Entry e = buckets[i];
            while (e != null) {
                Entry next = e.next;
                int bucket = e.hash & (replacement.length - 1);
                e.next = replacement[bucket];
                replacement[bucket] = e;
                e = next;
            }
        }
        buckets = replacement;
    }

    private void link(Entry entry) {
        int bucket = entry.hash & (buckets.length - 1);
        entry.next = buckets[bucket];
        buckets[bucket] = entry;
    }

    private void unlink(Entry entry) {
        int bucket = entry.hash & (buckets.length - 1);
        Entry previous = null;
        Entry current = buckets[bucket];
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

    private void insertNew(int index, Object item, int hash) {
        if (size == Integer.MAX_VALUE) {
            throw new OutOfMemoryError("list too large");
        }
        Entry entry = new Entry(item, hash, index);
        ensureElementCapacity(size + 1);
        ensureTableCapacity(size + 1);

        for (int i = size; i > index; i--) {
            Entry shifted = elements[i - 1];
            elements[i] = shifted;
            shifted.index = i;
        }
        elements[index] = entry;
        link(entry);
        size++;
    }

    private Object removeEntry(Entry entry) {
        int index = entry.index;
        unlink(entry);
        for (int i = index; i < size - 1; i++) {
            Entry shifted = elements[i + 1];
            elements[i] = shifted;
            shifted.index = i;
        }
        elements[--size] = null;
        return entry.item;
    }

    public boolean add(T item) {
        requireItem(item);
        acquireWrite();
        try {
            int h = hash(item);
            if (find(item, h) != null) {
                return false;
            }
            insertNew(size, item, h);
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean insert(int index, T item) {
        requireItem(item);
        acquireWrite();
        try {
            checkInsertionIndex(index);
            int h = hash(item);
            if (find(item, h) != null) {
                return false;
            }
            insertNew(index, item, h);
            return true;
        } finally {
            releaseWrite();
        }
    }

    @SuppressWarnings("unchecked")
    public T get(int index) {
        acquireRead();
        try {
            checkElementIndex(index);
            return (T) elements[index].item;
        } finally {
            releaseRead();
        }
    }

    @SuppressWarnings("unchecked")
    public T set(int index, T item) {
        requireItem(item);
        acquireWrite();
        try {
            checkElementIndex(index);
            int h = hash(item);
            Entry existing = find(item, h);
            Entry target = elements[index];
            if (existing != null && existing != target) {
                throw new IllegalArgumentException("duplicate item");
            }

            Object previous = target.item;
            if (target.hash != h) {
                unlink(target);
                target.hash = h;
                target.item = item;
                link(target);
            } else {
                target.item = item;
            }
            return (T) previous;
        } finally {
            releaseWrite();
        }
    }

    @SuppressWarnings("unchecked")
    public T removeAt(int index) {
        acquireWrite();
        try {
            checkElementIndex(index);
            return (T) removeEntry(elements[index]);
        } finally {
            releaseWrite();
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        acquireWrite();
        try {
            Entry entry = find(item, hash(item));
            if (entry == null) {
                return false;
            }
            removeEntry(entry);
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        acquireRead();
        try {
            return find(item, hash(item)) != null;
        } finally {
            releaseRead();
        }
    }

    public int indexOf(T item) {
        requireItem(item);
        acquireRead();
        try {
            Entry entry = find(item, hash(item));
            return entry == null ? -1 : entry.index;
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
            Object[] copy = new Object[size];
            for (int i = 0; i < size; i++) {
                copy[i] = elements[i].item;
            }
            return copy;
        } finally {
            releaseRead();
        }
    }
}

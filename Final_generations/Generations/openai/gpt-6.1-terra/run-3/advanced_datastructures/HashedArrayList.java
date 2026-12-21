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

    private Entry[] elements = new Entry[INITIAL_CAPACITY];
    private Entry[] table = new Entry[INITIAL_CAPACITY];
    private int count;

    /*
     * Readers may operate concurrently. Writers exclude readers and other
     * writers. Waiting writers prevent new readers from indefinitely delaying
     * them. Operations wait only for this lock, not for list contents or space.
     */
    private final Object lock = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writer;

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (lock) {
            while (writer || waitingWriters != 0) {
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
            waitingWriters++;
            try {
                while (writer || readers != 0) {
                    try {
                        lock.wait();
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
        synchronized (lock) {
            writer = false;
            lock.notifyAll();
        }
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException();
        }
    }

    private static int hash(Object item) {
        int h = item.hashCode();
        return h ^ (h >>> 16);
    }

    private Entry find(Object item, int hash) {
        int bucket = hash & (table.length - 1);
        for (Entry e = table[bucket]; e != null; e = e.next) {
            if (e.hash == hash && e.item.equals(item)) {
                return e;
            }
        }
        return null;
    }

    private void checkElementIndex(int index) {
        if (index < 0 || index >= count) {
            throw new IndexOutOfBoundsException();
        }
    }

    private void checkInsertionIndex(int index) {
        if (index < 0 || index > count) {
            throw new IndexOutOfBoundsException();
        }
    }

    private void ensureElementCapacity() {
        if (count < elements.length) {
            return;
        }
        if (elements.length == Integer.MAX_VALUE) {
            throw new OutOfMemoryError("List is too large");
        }

        long proposed = (long) elements.length * 2;
        int capacity = proposed > Integer.MAX_VALUE
                ? Integer.MAX_VALUE : (int) proposed;
        Entry[] replacement = new Entry[capacity];
        for (int i = 0; i < count; i++) {
            replacement[i] = elements[i];
        }
        elements = replacement;
    }

    private void ensureTableCapacity() {
        int capacity = table.length;
        if (capacity == MAX_TABLE_CAPACITY
                || count < capacity - (capacity >>> 2)) {
            return;
        }

        Entry[] replacement = new Entry[capacity * 2];
        for (int i = 0; i < table.length; i++) {
            Entry e = table[i];
            while (e != null) {
                Entry next = e.next;
                int bucket = e.hash & (replacement.length - 1);
                e.next = replacement[bucket];
                replacement[bucket] = e;
                e = next;
            }
        }
        table = replacement;
    }

    private void link(Entry entry) {
        int bucket = entry.hash & (table.length - 1);
        entry.next = table[bucket];
        table[bucket] = entry;
    }

    private void unlink(Entry entry) {
        int bucket = entry.hash & (table.length - 1);
        Entry previous = null;
        Entry current = table[bucket];
        while (current != entry) {
            previous = current;
            current = current.next;
        }
        if (previous == null) {
            table[bucket] = current.next;
        } else {
            previous.next = current.next;
        }
        current.next = null;
    }

    private boolean insertLocked(int index, T item) {
        int itemHash = hash(item);
        if (find(item, itemHash) != null) {
            return false;
        }

        Entry entry = new Entry(item, itemHash, index);
        ensureElementCapacity();
        ensureTableCapacity();

        for (int i = count; i > index; i--) {
            Entry shifted = elements[i - 1];
            elements[i] = shifted;
            shifted.index = i;
        }
        elements[index] = entry;
        link(entry);
        count++;
        return true;
    }

    public boolean add(T item) {
        requireItem(item);
        acquireWrite();
        try {
            return insertLocked(count, item);
        } finally {
            releaseWrite();
        }
    }

    public boolean insert(int index, T item) {
        requireItem(item);
        acquireWrite();
        try {
            checkInsertionIndex(index);
            return insertLocked(index, item);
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
            int itemHash = hash(item);
            Entry matching = find(item, itemHash);
            if (matching != null && matching.index != index) {
                throw new IllegalArgumentException("Item already exists");
            }

            Entry entry = elements[index];
            T previous = (T) entry.item;
            unlink(entry);
            entry.item = item;
            entry.hash = itemHash;
            link(entry);
            return previous;
        } finally {
            releaseWrite();
        }
    }

    @SuppressWarnings("unchecked")
    private T removeLocked(Entry entry) {
        T previous = (T) entry.item;
        int index = entry.index;
        unlink(entry);

        for (int i = index; i < count - 1; i++) {
            Entry shifted = elements[i + 1];
            elements[i] = shifted;
            shifted.index = i;
        }
        elements[count - 1] = null;
        count--;
        return previous;
    }

    public T removeAt(int index) {
        acquireWrite();
        try {
            checkElementIndex(index);
            return removeLocked(elements[index]);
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
            removeLocked(entry);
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
            return count;
        } finally {
            releaseRead();
        }
    }

    public Object[] snapshot() {
        acquireRead();
        try {
            Object[] result = new Object[count];
            for (int i = 0; i < count; i++) {
                result[i] = elements[i].item;
            }
            return result;
        } finally {
            releaseRead();
        }
    }
}

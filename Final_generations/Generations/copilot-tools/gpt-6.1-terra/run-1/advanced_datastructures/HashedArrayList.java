@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}

    private static final class Entry {
        Object item;
        final int hash;
        int index;
        Entry next;

        Entry(Object item, int hash, int index) {
            this.item = item;
            this.hash = hash;
            this.index = index;
        }
    }

    private Entry[] items = new Entry[8];
    private Entry[] buckets = new Entry[16];
    private int count;

    private final Object gate = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writerActive;

    // Readers can overlap; waiting writers take priority over new readers.
    // Interrupts during lock acquisition are restored after acquisition.
    private void beginRead() {
        boolean interrupted = false;
        synchronized (gate) {
            while (writerActive || waitingWriters != 0) {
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
                while (writerActive || readers != 0) {
                    try {
                        gate.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                writerActive = true;
            } finally {
                waitingWriters--;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void endWrite() {
        synchronized (gate) {
            writerActive = false;
            gate.notifyAll();
        }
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

    private void ensureItemCapacity() {
        if (count < items.length) {
            return;
        }
        if (count == Integer.MAX_VALUE) {
            throw new OutOfMemoryError("List too large");
        }
        int newLength = items.length + (items.length >> 1) + 1;
        if (newLength < 0) {
            newLength = Integer.MAX_VALUE;
        }
        Entry[] expanded = new Entry[newLength];
        for (int i = 0; i < count; i++) {
            expanded[i] = items[i];
        }
        items = expanded;
    }

    private void ensureBucketCapacity() {
        int length = buckets.length;
        if (count < length - (length >> 2) || length == (1 << 30)) {
            return;
        }
        Entry[] expanded = new Entry[length << 1];
        for (int i = 0; i < length; i++) {
            Entry entry = buckets[i];
            while (entry != null) {
                Entry next = entry.next;
                int bucket = entry.hash & (expanded.length - 1);
                entry.next = expanded[bucket];
                expanded[bucket] = entry;
                entry = next;
            }
        }
        buckets = expanded;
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

    private void insertNew(int index, T item, int hash) {
        Entry entry = new Entry(item, hash, index);
        ensureItemCapacity();
        ensureBucketCapacity();
        for (int i = count; i > index; i--) {
            items[i] = items[i - 1];
            items[i].index = i;
        }
        items[index] = entry;
        link(entry);
        count++;
    }

    @SuppressWarnings("unchecked")
    private T removeEntry(Entry entry) {
        T previous = (T) entry.item;
        int index = entry.index;
        unlink(entry);
        for (int i = index; i < count - 1; i++) {
            items[i] = items[i + 1];
            items[i].index = i;
        }
        items[--count] = null;
        return previous;
    }

    public boolean add(T item) {
        requireItem(item);
        beginWrite();
        try {
            int h = hash(item);
            if (find(item, h) != null) {
                return false;
            }
            insertNew(count, item, h);
            return true;
        } finally {
            endWrite();
        }
    }

    public boolean insert(int index, T item) {
        requireItem(item);
        beginWrite();
        try {
            checkInsertIndex(index);
            int h = hash(item);
            if (find(item, h) != null) {
                return false;
            }
            insertNew(index, item, h);
            return true;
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
            Entry old = items[index];
            if (existing != null && existing != old) {
                throw new IllegalArgumentException();
            }

            T previous = (T) old.item;
            if (old.hash == h) {
                old.item = item;
            } else {
                Entry replacement = new Entry(item, h, index);
                unlink(old);
                items[index] = replacement;
                link(replacement);
            }
            return previous;
        } finally {
            endWrite();
        }
    }

    public T removeAt(int index) {
        beginWrite();
        try {
            checkIndex(index);
            return removeEntry(items[index]);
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
            removeEntry(entry);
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

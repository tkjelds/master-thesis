@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}

    private static final Entry TOMBSTONE = new Entry(null, 0, -1);

    private final Object mutationLock = new Object();
    private volatile long version;
    private volatile Object[] elements = new Object[8];
    private volatile int size;
    private volatile Table table = new Table(8);

    private static final class Entry {
        final Object item;
        final int hash;
        volatile int index;

        Entry(Object item, int hash, int index) {
            this.item = item;
            this.hash = hash;
            this.index = index;
        }
    }

    private static final class Table {
        final Entry[] slots;
        int used;

        Table(int capacity) {
            slots = new Entry[capacity];
        }
    }

    public boolean add(T item) {
        requireNonNull(item);
        synchronized (mutationLock) {
            return insertLocked(size, item);
        }
    }

    public boolean insert(int index, T item) {
        requireNonNull(item);
        synchronized (mutationLock) {
            int currentSize = size;
            if (index < 0 || index > currentSize) {
                throw new IndexOutOfBoundsException();
            }
            return insertLocked(index, item);
        }
    }

    private boolean insertLocked(int index, T item) {
        int hash = spread(item.hashCode());
        Table currentTable = table;
        if (findEntrySlot(currentTable, item, hash) >= 0) {
            return false;
        }

        int newSize = size + 1;
        Object[] currentElements = elements;
        Object[] newElements = currentElements;
        if (newSize > currentElements.length) {
            int newCapacity = currentElements.length + (currentElements.length >> 1) + 1;
            if (newCapacity < newSize || newCapacity <= currentElements.length) {
                throw new OutOfMemoryError();
            }
            newElements = new Object[newCapacity];
            System.arraycopy(currentElements, 0, newElements, 0, size);
        }

        Table newTable = tableForInsertion(currentTable, newSize);
        int insertSlot = findInsertSlot(newTable, hash);
        Entry newEntry = new Entry(item, hash, index);

        version++;
        if (newElements != currentElements) {
            elements = newElements;
        }
        if (newTable != currentTable) {
            table = newTable;
        }

        for (int i = size; i > index; i--) {
            newElements[i] = newElements[i - 1];
        }
        newElements[index] = item;

        for (Entry entry : newTable.slots) {
            if (entry != null && entry != TOMBSTONE && entry.index >= index) {
                entry.index++;
            }
        }

        if (newTable.slots[insertSlot] == null) {
            newTable.used++;
        }
        newTable.slots[insertSlot] = newEntry;
        size = newSize;
        version++;
        return true;
    }

    public T get(int index) {
        for (;;) {
            long before = version;
            if ((before & 1L) != 0L) {
                continue;
            }
            Object[] currentElements = elements;
            int currentSize = size;
            if (index < 0 || index >= currentSize) {
                if (version == before) {
                    throw new IndexOutOfBoundsException();
                }
                continue;
            }
            Object result = currentElements[index];
            if (version == before) {
                return cast(result);
            }
        }
    }

    public T set(int index, T item) {
        requireNonNull(item);
        synchronized (mutationLock) {
            int currentSize = size;
            if (index < 0 || index >= currentSize) {
                throw new IndexOutOfBoundsException();
            }

            int hash = spread(item.hashCode());
            Table currentTable = table;
            int foundSlot = findEntrySlot(currentTable, item, hash);
            if (foundSlot >= 0 && currentTable.slots[foundSlot].index != index) {
                throw new IllegalArgumentException();
            }

            Object[] currentElements = elements;
            Object previous = currentElements[index];
            Entry replacement = new Entry(item, hash, index);

            version++;
            currentElements[index] = item;
            if (foundSlot >= 0) {
                currentTable.slots[foundSlot] = replacement;
            } else {
                int insertSlot = findInsertSlot(currentTable, hash);
                if (currentTable.slots[insertSlot] == null) {
                    currentTable.used++;
                }
                currentTable.slots[insertSlot] = replacement;

                int previousHash = spread(previous.hashCode());
                int previousSlot = findEntrySlot(currentTable, previous, previousHash);
                if (previousSlot >= 0 && previousSlot != insertSlot) {
                    currentTable.slots[previousSlot] = TOMBSTONE;
                }
            }
            version++;
            return cast(previous);
        }
    }

    public T removeAt(int index) {
        synchronized (mutationLock) {
            int currentSize = size;
            if (index < 0 || index >= currentSize) {
                throw new IndexOutOfBoundsException();
            }

            Object[] currentElements = elements;
            Object removed = currentElements[index];
            int hash = spread(removed.hashCode());
            Table currentTable = table;
            int slot = findEntrySlot(currentTable, removed, hash);

            version++;
            if (slot >= 0) {
                currentTable.slots[slot] = TOMBSTONE;
            }
            for (int i = index; i < currentSize - 1; i++) {
                currentElements[i] = currentElements[i + 1];
            }
            currentElements[currentSize - 1] = null;

            for (Entry entry : currentTable.slots) {
                if (entry != null && entry != TOMBSTONE && entry.index > index) {
                    entry.index--;
                }
            }
            size = currentSize - 1;
            version++;
            return cast(removed);
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);
        synchronized (mutationLock) {
            int hash = spread(item.hashCode());
            Table currentTable = table;
            int slot = findEntrySlot(currentTable, item, hash);
            if (slot < 0) {
                return false;
            }

            int index = currentTable.slots[slot].index;
            int currentSize = size;
            Object[] currentElements = elements;

            version++;
            currentTable.slots[slot] = TOMBSTONE;
            for (int i = index; i < currentSize - 1; i++) {
                currentElements[i] = currentElements[i + 1];
            }
            currentElements[currentSize - 1] = null;

            for (Entry entry : currentTable.slots) {
                if (entry != null && entry != TOMBSTONE && entry.index > index) {
                    entry.index--;
                }
            }
            size = currentSize - 1;
            version++;
            return true;
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        int hash = spread(item.hashCode());
        for (;;) {
            long before = version;
            if ((before & 1L) != 0L) {
                continue;
            }
            Table currentTable = table;
            boolean found = findEntrySlot(currentTable, item, hash) >= 0;
            if (version == before) {
                return found;
            }
        }
    }

    public int indexOf(T item) {
        requireNonNull(item);
        int hash = spread(item.hashCode());
        for (;;) {
            long before = version;
            if ((before & 1L) != 0L) {
                continue;
            }
            Table currentTable = table;
            int slot = findEntrySlot(currentTable, item, hash);
            int result = slot < 0 ? -1 : currentTable.slots[slot].index;
            if (version == before) {
                return result;
            }
        }
    }

    public int size() {
        for (;;) {
            long before = version;
            if ((before & 1L) != 0L) {
                continue;
            }
            int result = size;
            if (version == before) {
                return result;
            }
        }
    }

    public Object[] snapshot() {
        for (;;) {
            long before = version;
            if ((before & 1L) != 0L) {
                continue;
            }
            int currentSize = size;
            Object[] currentElements = elements;
            Object[] result = new Object[currentSize];
            System.arraycopy(currentElements, 0, result, 0, currentSize);
            if (version == before) {
                return result;
            }
        }
    }

    private static Table tableForInsertion(Table current, int newSize) {
        int capacity = current.slots.length;
        if (current.used + 1 < capacity - capacity / 3) {
            return current;
        }

        int newCapacity = capacity;
        if (newSize >= capacity / 2) {
            if (capacity > (1 << 29)) {
                throw new OutOfMemoryError();
            }
            newCapacity = capacity << 1;
        }

        Table resized = new Table(newCapacity);
        for (Entry entry : current.slots) {
            if (entry != null && entry != TOMBSTONE) {
                int slot = findInsertSlot(resized, entry.hash);
                resized.slots[slot] = new Entry(entry.item, entry.hash, entry.index);
                resized.used++;
            }
        }
        return resized;
    }

    private static int findEntrySlot(Table table, Object item, int hash) {
        Entry[] slots = table.slots;
        int mask = slots.length - 1;
        int slot = hash & mask;

        for (int probes = 0; probes < slots.length; probes++) {
            Entry entry = slots[slot];
            if (entry == null) {
                return -1;
            }
            if (entry != TOMBSTONE && entry.hash == hash && entry.item.equals(item)) {
                return slot;
            }
            slot = (slot + 1) & mask;
        }
        return -1;
    }

    private static int findInsertSlot(Table table, int hash) {
        Entry[] slots = table.slots;
        int mask = slots.length - 1;
        int slot = hash & mask;
        int firstTombstone = -1;

        for (int probes = 0; probes < slots.length; probes++) {
            Entry entry = slots[slot];
            if (entry == null) {
                return firstTombstone >= 0 ? firstTombstone : slot;
            }
            if (entry == TOMBSTONE && firstTombstone < 0) {
                firstTombstone = slot;
            }
            slot = (slot + 1) & mask;
        }
        return firstTombstone;
    }

    private static int spread(int hash) {
        return hash ^ (hash >>> 16);
    }

    private static void requireNonNull(Object item) {
        if (item == null) {
            throw new NullPointerException();
        }
    }

    @SuppressWarnings("unchecked")
    private static <E> E cast(Object item) {
        return (E) item;
    }
}

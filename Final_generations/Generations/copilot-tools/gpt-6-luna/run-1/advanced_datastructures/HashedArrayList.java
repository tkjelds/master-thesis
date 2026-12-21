@HashedArrayList.ThreadSafe
public final class HashedArrayList<T> {
    @interface ThreadSafe {}

    private static final int INITIAL_ARRAY_CAPACITY = 8;
    private static final int INITIAL_TABLE_CAPACITY = 16;

    private final Object mutationLock = new Object();
    private volatile Object[] elements = new Object[INITIAL_ARRAY_CAPACITY];
    private volatile int[] elementHashes = new int[INITIAL_ARRAY_CAPACITY];
    private volatile HashTable table = new HashTable(INITIAL_TABLE_CAPACITY);
    private volatile int size;
    private volatile Version version = new Version(true);

    private static final class Version {
        final boolean stable;

        Version(boolean stable) {
            this.stable = stable;
        }
    }

    private static final class HashTable {
        final Object[] keys;
        final int[] hashes;
        final int[] indices;
        final byte[] states;
        int count;
        int used;

        HashTable(int capacity) {
            keys = new Object[capacity];
            hashes = new int[capacity];
            indices = new int[capacity];
            states = new byte[capacity];
        }
    }

    public boolean add(T item) {
        requireItem(item);
        int hash = hash(item);

        synchronized (mutationLock) {
            HashTable currentTable = table;
            if (findSlot(currentTable, item, hash) >= 0) {
                return false;
            }

            HashTable preparedTable = prepareForInsert(currentTable);
            int insertionSlot = findInsertionSlot(preparedTable, hash);
            Object[] currentElements = elements;
            int[] currentHashes = elementHashes;
            Object[] preparedElements = currentElements;
            int[] preparedHashes = currentHashes;
            if (size == currentElements.length) {
                int capacity = growCapacity(currentElements.length);
                preparedElements = copyOf(currentElements, capacity);
                preparedHashes = copyOf(currentHashes, capacity);
            }

            version = new Version(false);
            elements = preparedElements;
            elementHashes = preparedHashes;
            table = preparedTable;
            preparedElements[size] = item;
            preparedHashes[size] = hash;
            insertAt(preparedTable, insertionSlot, item, hash, size);
            size++;
            version = new Version(true);
            return true;
        }
    }

    public boolean insert(int index, T item) {
        requireItem(item);
        int hash = hash(item);

        synchronized (mutationLock) {
            int currentSize = size;
            checkInsertIndex(index, currentSize);
            HashTable currentTable = table;
            if (findSlot(currentTable, item, hash) >= 0) {
                return false;
            }

            HashTable preparedTable = prepareForInsert(currentTable);
            int insertionSlot = findInsertionSlot(preparedTable, hash);
            int[] shiftedSlots = findShiftedSlots(preparedTable, elements, elementHashes,
                    index, currentSize);
            Object[] currentElements = elements;
            int[] currentHashes = elementHashes;
            Object[] preparedElements = currentElements;
            int[] preparedHashes = currentHashes;
            if (currentSize == currentElements.length) {
                int capacity = growCapacity(currentElements.length);
                preparedElements = copyOf(currentElements, capacity);
                preparedHashes = copyOf(currentHashes, capacity);
            }

            version = new Version(false);
            elements = preparedElements;
            elementHashes = preparedHashes;
            table = preparedTable;
            for (int i = currentSize - 1; i >= index; i--) {
                preparedElements[i + 1] = preparedElements[i];
                preparedHashes[i + 1] = preparedHashes[i];
                preparedTable.indices[shiftedSlots[i - index]] = i + 1;
            }
            preparedElements[index] = item;
            preparedHashes[index] = hash;
            insertAt(preparedTable, insertionSlot, item, hash, index);
            size = currentSize + 1;
            version = new Version(true);
            return true;
        }
    }

    public T get(int index) {
        for (;;) {
            Version observed = version;
            if (!observed.stable) {
                continue;
            }

            int currentSize = size;
            Object[] currentElements = elements;
            if (index < 0 || index >= currentSize) {
                if (version == observed) {
                    throw new IndexOutOfBoundsException();
                }
                continue;
            }

            Object result = currentElements[index];
            if (version == observed) {
                return cast(result);
            }
        }
    }

    public T set(int index, T item) {
        requireItem(item);
        int hash = hash(item);

        synchronized (mutationLock) {
            int currentSize = size;
            checkElementIndex(index, currentSize);
            HashTable currentTable = table;
            Object[] currentElements = elements;
            int[] currentHashes = elementHashes;
            int oldHash = currentHashes[index];
            Object oldItem = currentElements[index];
            int oldSlot = findSlot(currentTable, oldItem, oldHash);
            int matchingSlot = findSlot(currentTable, item, hash);

            if (matchingSlot >= 0 && currentTable.indices[matchingSlot] != index) {
                throw new IllegalArgumentException("An equal item already exists at another index");
            }

            int newSlot = matchingSlot >= 0
                    ? oldSlot
                    : findReplacementSlot(currentTable, hash, oldSlot);

            version = new Version(false);
            if (matchingSlot < 0) {
                deleteAt(currentTable, oldSlot);
                insertAt(currentTable, newSlot, item, hash, index);
            } else {
                currentTable.keys[oldSlot] = item;
                currentTable.hashes[oldSlot] = hash;
            }
            currentElements[index] = item;
            currentHashes[index] = hash;
            version = new Version(true);
            return cast(oldItem);
        }
    }

    public T removeAt(int index) {
        synchronized (mutationLock) {
            int currentSize = size;
            checkElementIndex(index, currentSize);
            HashTable currentTable = table;
            Object[] currentElements = elements;
            int[] currentHashes = elementHashes;
            int removedHash = currentHashes[index];
            Object removedItem = currentElements[index];
            int removedSlot = findSlot(currentTable, removedItem, removedHash);
            int[] shiftedSlots = findShiftedSlots(currentTable, currentElements, currentHashes,
                    index + 1, currentSize);

            version = new Version(false);
            deleteAt(currentTable, removedSlot);
            for (int i = index + 1; i < currentSize; i++) {
                currentElements[i - 1] = currentElements[i];
                currentHashes[i - 1] = currentHashes[i];
                currentTable.indices[shiftedSlots[i - index - 1]] = i - 1;
            }
            currentElements[currentSize - 1] = null;
            currentHashes[currentSize - 1] = 0;
            size = currentSize - 1;
            version = new Version(true);
            return cast(removedItem);
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        int hash = hash(item);

        synchronized (mutationLock) {
            HashTable currentTable = table;
            int slot = findSlot(currentTable, item, hash);
            if (slot < 0) {
                return false;
            }

            int index = currentTable.indices[slot];
            int currentSize = size;
            Object[] currentElements = elements;
            int[] currentHashes = elementHashes;
            int[] shiftedSlots = findShiftedSlots(currentTable, currentElements, currentHashes,
                    index + 1, currentSize);

            version = new Version(false);
            deleteAt(currentTable, slot);
            for (int i = index + 1; i < currentSize; i++) {
                currentElements[i - 1] = currentElements[i];
                currentHashes[i - 1] = currentHashes[i];
                currentTable.indices[shiftedSlots[i - index - 1]] = i - 1;
            }
            currentElements[currentSize - 1] = null;
            currentHashes[currentSize - 1] = 0;
            size = currentSize - 1;
            version = new Version(true);
            return true;
        }
    }

    public boolean contains(T item) {
        return indexOf(item) >= 0;
    }

    public int indexOf(T item) {
        requireItem(item);
        int hash = hash(item);

        for (;;) {
            Version observed = version;
            if (!observed.stable) {
                continue;
            }

            HashTable currentTable = table;
            int slot = findSlot(currentTable, item, hash);
            int result = slot < 0 ? -1 : currentTable.indices[slot];
            if (version == observed) {
                return result;
            }
        }
    }

    public int size() {
        for (;;) {
            Version observed = version;
            if (!observed.stable) {
                continue;
            }

            int result = size;
            if (version == observed) {
                return result;
            }
        }
    }

    public Object[] snapshot() {
        for (;;) {
            Version observed = version;
            if (!observed.stable) {
                continue;
            }

            int currentSize = size;
            Object[] currentElements = elements;
            Object[] result = new Object[currentSize];
            System.arraycopy(currentElements, 0, result, 0, currentSize);
            if (version == observed) {
                return result;
            }
        }
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }

    private static int hash(Object item) {
        int value = item.hashCode();
        return value ^ (value >>> 16);
    }

    private static int findSlot(HashTable table, Object item, int hash) {
        int mask = table.keys.length - 1;
        int slot = hash & mask;
        for (int probes = 0; probes < table.keys.length; probes++) {
            byte state = table.states[slot];
            if (state == 0) {
                return -1;
            }
            if (state == 1 && table.hashes[slot] == hash
                    && table.keys[slot].equals(item)) {
                return slot;
            }
            slot = (slot + 1) & mask;
        }
        return -1;
    }

    private static int findInsertionSlot(HashTable table, int hash) {
        int mask = table.keys.length - 1;
        int slot = hash & mask;
        int firstDeleted = -1;
        for (int probes = 0; probes < table.keys.length; probes++) {
            byte state = table.states[slot];
            if (state == 0) {
                return firstDeleted >= 0 ? firstDeleted : slot;
            }
            if (state == 2 && firstDeleted < 0) {
                firstDeleted = slot;
            }
            slot = (slot + 1) & mask;
        }
        return firstDeleted;
    }

    private static int findReplacementSlot(HashTable table, int hash, int removedSlot) {
        int mask = table.keys.length - 1;
        int slot = hash & mask;
        int firstDeleted = -1;
        for (int probes = 0; probes < table.keys.length; probes++) {
            byte state = slot == removedSlot ? (byte) 2 : table.states[slot];
            if (state == 0) {
                return firstDeleted >= 0 ? firstDeleted : slot;
            }
            if (state == 2 && firstDeleted < 0) {
                firstDeleted = slot;
            }
            slot = (slot + 1) & mask;
        }
        return firstDeleted;
    }

    private static void insertAt(HashTable table, int slot, Object item, int hash, int index) {
        if (table.states[slot] == 0) {
            table.used++;
        }
        table.states[slot] = 1;
        table.keys[slot] = item;
        table.hashes[slot] = hash;
        table.indices[slot] = index;
        table.count++;
    }

    private static void deleteAt(HashTable table, int slot) {
        table.states[slot] = 2;
        table.keys[slot] = null;
        table.count--;
    }

    private static HashTable prepareForInsert(HashTable current) {
        int capacity = current.keys.length;
        if ((long) (current.used + 1) * 10 < (long) capacity * 7) {
            return current;
        }

        int newCapacity = capacity;
        if ((long) (current.count + 1) * 10 >= (long) capacity * 6) {
            if (capacity > (1 << 29)) {
                throw new IllegalStateException("Hash table capacity exceeded");
            }
            newCapacity = capacity << 1;
        }
        return rehash(current, newCapacity);
    }

    private static HashTable rehash(HashTable source, int capacity) {
        HashTable result = new HashTable(capacity);
        for (int i = 0; i < source.keys.length; i++) {
            if (source.states[i] == 1) {
                int slot = findInsertionSlot(result, source.hashes[i]);
                insertAt(result, slot, source.keys[i], source.hashes[i], source.indices[i]);
            }
        }
        return result;
    }

    private static int[] findShiftedSlots(HashTable table, Object[] elements, int[] hashes,
                                          int start, int end) {
        int[] slots = new int[end - start];
        for (int i = start; i < end; i++) {
            slots[i - start] = findSlot(table, elements[i], hashes[i]);
        }
        return slots;
    }

    private static int growCapacity(int current) {
        if (current > (1 << 29)) {
            throw new IllegalStateException("Array capacity exceeded");
        }
        return current << 1;
    }

    private static Object[] copyOf(Object[] source, int capacity) {
        Object[] result = new Object[capacity];
        System.arraycopy(source, 0, result, 0, source.length);
        return result;
    }

    private static int[] copyOf(int[] source, int capacity) {
        int[] result = new int[capacity];
        System.arraycopy(source, 0, result, 0, source.length);
        return result;
    }

    private static void checkInsertIndex(int index, int size) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException();
        }
    }

    private static void checkElementIndex(int index, int size) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException();
        }
    }

    @SuppressWarnings("unchecked")
    private static <E> E cast(Object value) {
        return (E) value;
    }
}

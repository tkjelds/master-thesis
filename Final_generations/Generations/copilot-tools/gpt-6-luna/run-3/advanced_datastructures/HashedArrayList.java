@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}

    private static final int INITIAL_ARRAY_CAPACITY = 8;
    private static final int INITIAL_TABLE_CAPACITY = 16;

    private final Object lockMonitor = new Object();
    private int activeReaders;
    private int waitingWriters;
    private boolean activeWriter;

    private Object[] elements = new Object[INITIAL_ARRAY_CAPACITY];
    private int[] elementSlots = new int[INITIAL_ARRAY_CAPACITY];
    private int size;

    private Object[] keys = new Object[INITIAL_TABLE_CAPACITY];
    private int[] indices = new int[INITIAL_TABLE_CAPACITY];
    private int[] hashes = new int[INITIAL_TABLE_CAPACITY];
    private byte[] states = new byte[INITIAL_TABLE_CAPACITY];
    private int usedSlots;

    public boolean add(T item) {
        requireNonNull(item);
        acquireWrite();
        try {
            if (size == Integer.MAX_VALUE) {
                throw new OutOfMemoryError();
            }
            int hash = spread(item.hashCode());
            if (findExisting(item, hash) >= 0) {
                return false;
            }
            ensureArrayCapacity(size + 1);
            ensureTableCapacity();
            insertAt(size, item, hash);
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean insert(int index, T item) {
        requireNonNull(item);
        acquireWrite();
        try {
            checkIndexForInsert(index);
            if (size == Integer.MAX_VALUE) {
                throw new OutOfMemoryError();
            }
            int hash = spread(item.hashCode());
            if (findExisting(item, hash) >= 0) {
                return false;
            }
            ensureArrayCapacity(size + 1);
            ensureTableCapacity();
            insertAt(index, item, hash);
            return true;
        } finally {
            releaseWrite();
        }
    }

    @SuppressWarnings("unchecked")
    public T get(int index) {
        acquireRead();
        try {
            checkIndex(index);
            return (T) elements[index];
        } finally {
            releaseRead();
        }
    }

    @SuppressWarnings("unchecked")
    public T set(int index, T item) {
        requireNonNull(item);
        acquireWrite();
        try {
            checkIndex(index);
            int hash = spread(item.hashCode());
            int existing = findExisting(item, hash);
            if (existing >= 0 && indices[existing] != index) {
                throw new IllegalArgumentException("An equal item already exists at another index");
            }

            T previous = (T) elements[index];
            if (existing >= 0) {
                elements[index] = item;
                keys[existing] = item;
                hashes[existing] = hash;
            } else {
                int oldSlot = elementSlots[index];
                states[oldSlot] = 2;
                keys[oldSlot] = null;
                indices[oldSlot] = 0;
                usedSlots++;

                int newSlot = findInsertionSlot(hash);
                if (states[newSlot] == 0) {
                    usedSlots++;
                }
                states[newSlot] = 1;
                keys[newSlot] = item;
                hashes[newSlot] = hash;
                indices[newSlot] = index;
                elementSlots[index] = newSlot;
                elements[index] = item;
            }
            return previous;
        } finally {
            releaseWrite();
        }
    }

    @SuppressWarnings("unchecked")
    public T removeAt(int index) {
        acquireWrite();
        try {
            checkIndex(index);
            return (T) removeAtLocked(index);
        } finally {
            releaseWrite();
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);
        acquireWrite();
        try {
            int hash = spread(item.hashCode());
            int slot = findExisting(item, hash);
            if (slot < 0) {
                return false;
            }
            removeAtLocked(indices[slot]);
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        acquireRead();
        try {
            int hash = spread(item.hashCode());
            return findExisting(item, hash) >= 0;
        } finally {
            releaseRead();
        }
    }

    public int indexOf(T item) {
        requireNonNull(item);
        acquireRead();
        try {
            int hash = spread(item.hashCode());
            int slot = findExisting(item, hash);
            return slot < 0 ? -1 : indices[slot];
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
            for (int i = 0; i < size; i++) {
                result[i] = elements[i];
            }
            return result;
        } finally {
            releaseRead();
        }
    }

    private void insertAt(int index, Object item, int hash) {
        for (int i = size; i > index; i--) {
            elements[i] = elements[i - 1];
            elementSlots[i] = elementSlots[i - 1];
            indices[elementSlots[i]] = i;
        }

        int slot = findInsertionSlot(hash);
        if (states[slot] == 0) {
            usedSlots++;
        }
        states[slot] = 1;
        keys[slot] = item;
        hashes[slot] = hash;
        indices[slot] = index;

        elements[index] = item;
        elementSlots[index] = slot;
        size++;
    }

    private Object removeAtLocked(int index) {
        Object removed = elements[index];
        int removedSlot = elementSlots[index];
        states[removedSlot] = 2;
        keys[removedSlot] = null;
        indices[removedSlot] = 0;
        usedSlots++;

        for (int i = index; i < size - 1; i++) {
            elements[i] = elements[i + 1];
            elementSlots[i] = elementSlots[i + 1];
            indices[elementSlots[i]] = i;
        }

        size--;
        elements[size] = null;
        elementSlots[size] = 0;
        return removed;
    }

    private int findExisting(Object item, int hash) {
        int mask = states.length - 1;
        int slot = hash & mask;

        while (states[slot] != 0) {
            if (states[slot] == 1
                    && hashes[slot] == hash
                    && keys[slot].equals(item)) {
                return slot;
            }
            slot = (slot + 1) & mask;
        }
        return -1;
    }

    private int findInsertionSlot(int hash) {
        int mask = states.length - 1;
        int slot = hash & mask;
        int firstDeleted = -1;

        while (states[slot] != 0) {
            if (states[slot] == 2 && firstDeleted < 0) {
                firstDeleted = slot;
            }
            slot = (slot + 1) & mask;
        }
        return firstDeleted >= 0 ? firstDeleted : slot;
    }

    private void ensureArrayCapacity(int required) {
        if (required <= elements.length) {
            return;
        }

        int newCapacity;
        if (elements.length > Integer.MAX_VALUE / 2) {
            newCapacity = required;
        } else {
            newCapacity = elements.length * 2;
            if (newCapacity < required) {
                newCapacity = required;
            }
        }

        Object[] newElements = new Object[newCapacity];
        int[] newElementSlots = new int[newCapacity];
        for (int i = 0; i < size; i++) {
            newElements[i] = elements[i];
            newElementSlots[i] = elementSlots[i];
        }
        elements = newElements;
        elementSlots = newElementSlots;
    }

    private void ensureTableCapacity() {
        int threshold = states.length - states.length / 3;
        if (usedSlots + 1 <= threshold) {
            return;
        }

        int newCapacity = states.length;
        if (size + 1 > threshold) {
            if (states.length > Integer.MAX_VALUE / 2) {
                throw new OutOfMemoryError();
            }
            newCapacity = states.length * 2;
        }
        rehash(newCapacity);
    }

    private void rehash(int newCapacity) {
        Object[] newKeys = new Object[newCapacity];
        int[] newIndices = new int[newCapacity];
        int[] newHashes = new int[newCapacity];
        byte[] newStates = new byte[newCapacity];

        for (int oldSlot = 0; oldSlot < states.length; oldSlot++) {
            if (states[oldSlot] == 1) {
                int hash = hashes[oldSlot];
                int slot = hash & (newCapacity - 1);
                while (newStates[slot] == 1) {
                    slot = (slot + 1) & (newCapacity - 1);
                }
                newStates[slot] = 1;
                newKeys[slot] = keys[oldSlot];
                newHashes[slot] = hash;
                newIndices[slot] = indices[oldSlot];
                elementSlots[indices[oldSlot]] = slot;
            }
        }

        keys = newKeys;
        indices = newIndices;
        hashes = newHashes;
        states = newStates;
        usedSlots = size;
    }

    private static int spread(int hash) {
        return hash ^ (hash >>> 16);
    }

    private static void requireNonNull(Object item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }

    private void checkIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
        }
    }

    private void checkIndexForInsert(int index) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
        }
    }

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (lockMonitor) {
            while (activeWriter || waitingWriters > 0) {
                try {
                    lockMonitor.wait();
                } catch (InterruptedException exception) {
                    interrupted = true;
                }
            }
            activeReaders++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseRead() {
        synchronized (lockMonitor) {
            activeReaders--;
            if (activeReaders == 0) {
                lockMonitor.notifyAll();
            }
        }
    }

    private void acquireWrite() {
        boolean interrupted = false;
        synchronized (lockMonitor) {
            waitingWriters++;
            while (activeWriter || activeReaders > 0) {
                try {
                    lockMonitor.wait();
                } catch (InterruptedException exception) {
                    interrupted = true;
                }
            }
            waitingWriters--;
            activeWriter = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseWrite() {
        synchronized (lockMonitor) {
            activeWriter = false;
            lockMonitor.notifyAll();
        }
    }
}

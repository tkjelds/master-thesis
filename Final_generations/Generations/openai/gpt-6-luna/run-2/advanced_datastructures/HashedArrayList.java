@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}

    private static final int MIN_TABLE_CAPACITY = 16;

    private final Object writerLock = new Object();

    private Object[] elements = new Object[8];
    private int size;
    private Index index = new Index(MIN_TABLE_CAPACITY);

    /*
     * Even values denote a stable state; odd values denote a write in progress.
     * Readers try one optimistic read and fall back to writerLock if necessary.
     */
    private volatile long version;

    private static final class Index {
        final Object[] keys;
        final int[] hashes;
        final int[] positions;
        final byte[] states; // 0 = empty, 1 = occupied, 2 = deleted
        int occupied;
        int filled;

        Index(int capacity) {
            keys = new Object[capacity];
            hashes = new int[capacity];
            positions = new int[capacity];
            states = new byte[capacity];
        }

        int find(Object key, int hash) {
            int mask = keys.length - 1;
            int slot = spread(hash) & mask;

            for (int probes = 0; probes < keys.length; probes++) {
                byte state = states[slot];
                if (state == 0) {
                    return -1;
                }
                if (state == 1 && hashes[slot] == hash && keys[slot].equals(key)) {
                    return slot;
                }
                slot = (slot + 1) & mask;
            }
            return -1;
        }

        int insertionSlot(int hash) {
            int mask = keys.length - 1;
            int slot = spread(hash) & mask;
            int firstDeleted = -1;

            for (int probes = 0; probes < keys.length; probes++) {
                byte state = states[slot];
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

        void putKnownAbsent(Object key, int hash, int position) {
            int slot = insertionSlot(hash);
            if (states[slot] == 0) {
                filled++;
            }
            states[slot] = 1;
            keys[slot] = key;
            hashes[slot] = hash;
            positions[slot] = position;
            occupied++;
        }

        void deleteAt(int slot) {
            states[slot] = 2;
            keys[slot] = null;
            occupied--;
        }

        static Index rehashed(Index old, int capacity) {
            Index replacement = new Index(capacity);
            for (int i = 0; i < old.keys.length; i++) {
                if (old.states[i] == 1) {
                    replacement.putKnownAbsent(old.keys[i], old.hashes[i], old.positions[i]);
                }
            }
            return replacement;
        }
    }

    private static int spread(int hash) {
        return hash ^ (hash >>> 16);
    }

    private static void requireNonNull(Object item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }

    private static int checkedIndex(int requested, int currentSize) {
        if (requested < 0 || requested >= currentSize) {
            throw new IndexOutOfBoundsException("index: " + requested + ", size: " + currentSize);
        }
        return requested;
    }

    private static int checkedInsertIndex(int requested, int currentSize) {
        if (requested < 0 || requested > currentSize) {
            throw new IndexOutOfBoundsException("index: " + requested + ", size: " + currentSize);
        }
        return requested;
    }

    private Object[] grownElements(int required) {
        if (required <= elements.length) {
            return elements;
        }
        int capacity = elements.length;
        while (capacity < required) {
            capacity = capacity <= Integer.MAX_VALUE / 2 ? capacity * 2 : Integer.MAX_VALUE;
            if (capacity < required && capacity == Integer.MAX_VALUE) {
                throw new OutOfMemoryError("list too large");
            }
        }
        Object[] grown = new Object[capacity];
        System.arraycopy(elements, 0, grown, 0, size);
        return grown;
    }

    private Index indexForOneMore() {
        int capacity = index.keys.length;
        if ((index.filled + 1) * 10 < capacity * 7) {
            return index;
        }

        int newCapacity = capacity;
        if ((index.occupied + 1) * 10 >= capacity * 7) {
            if (capacity > Integer.MAX_VALUE / 2) {
                throw new OutOfMemoryError("hash table too large");
            }
            newCapacity = capacity * 2;
        }
        return Index.rehashed(index, newCapacity);
    }

    private void beginWrite() {
        version++;
    }

    private void endWrite() {
        version++;
    }

    public boolean add(T item) {
        requireNonNull(item);
        synchronized (writerLock) {
            int hash = item.hashCode();
            if (index.find(item, hash) >= 0) {
                return false;
            }

            Object[] newElements = grownElements(size + 1);
            Index newIndex = indexForOneMore();

            beginWrite();
            elements = newElements;
            index = newIndex;
            elements[size] = item;
            index.putKnownAbsent(item, hash, size);
            size++;
            endWrite();
            return true;
        }
    }

    public boolean insert(int requestedIndex, T item) {
        requireNonNull(item);
        synchronized (writerLock) {
            int position = checkedInsertIndex(requestedIndex, size);
            int hash = item.hashCode();
            if (index.find(item, hash) >= 0) {
                return false;
            }

            Object[] newElements = grownElements(size + 1);
            Index newIndex = indexForOneMore();

            beginWrite();
            elements = newElements;
            index = newIndex;

            System.arraycopy(elements, position, elements, position + 1, size - position);
            for (int i = 0; i < index.keys.length; i++) {
                if (index.states[i] == 1 && index.positions[i] >= position) {
                    index.positions[i]++;
                }
            }
            elements[position] = item;
            index.putKnownAbsent(item, hash, position);
            size++;
            endWrite();
            return true;
        }
    }

    public T get(int requestedIndex) {
        long observed = version;
        if ((observed & 1L) == 0L) {
            int observedSize = size;
            if (requestedIndex < 0 || requestedIndex >= observedSize) {
                long after = version;
                if (observed == after && (after & 1L) == 0L) {
                    throw new IndexOutOfBoundsException(
                            "index: " + requestedIndex + ", size: " + observedSize);
                }
            } else {
                Object[] observedElements = elements;
                if (requestedIndex < observedElements.length) {
                    Object result = observedElements[requestedIndex];
                    long after = version;
                    if (observed == after && (after & 1L) == 0L) {
                        return cast(result);
                    }
                }
            }
        }

        synchronized (writerLock) {
            checkedIndex(requestedIndex, size);
            return cast(elements[requestedIndex]);
        }
    }

    public T set(int requestedIndex, T item) {
        requireNonNull(item);
        synchronized (writerLock) {
            int position = checkedIndex(requestedIndex, size);
            Object previous = elements[position];
            int newHash = item.hashCode();
            int matchingSlot = index.find(item, newHash);

            if (matchingSlot >= 0 && index.positions[matchingSlot] != position) {
                throw new IllegalArgumentException("an equal item already exists at another index");
            }

            int oldHash = previous.hashCode();
            int oldSlot = index.find(previous, oldHash);

            beginWrite();
            elements[position] = item;
            index.keys[oldSlot] = item;
            index.hashes[oldSlot] = newHash;
            endWrite();
            return cast(previous);
        }
    }

    public T removeAt(int requestedIndex) {
        synchronized (writerLock) {
            int position = checkedIndex(requestedIndex, size);
            Object removed = elements[position];
            int hash = removed.hashCode();
            int slot = index.find(removed, hash);

            beginWrite();
            index.deleteAt(slot);
            int moved = size - position - 1;
            if (moved > 0) {
                System.arraycopy(elements, position + 1, elements, position, moved);
            }
            elements[--size] = null;
            for (int i = 0; i < index.keys.length; i++) {
                if (index.states[i] == 1 && index.positions[i] > position) {
                    index.positions[i]--;
                }
            }
            endWrite();
            return cast(removed);
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);
        synchronized (writerLock) {
            int hash = item.hashCode();
            int slot = index.find(item, hash);
            if (slot < 0) {
                return false;
            }

            int position = index.positions[slot];
            beginWrite();
            index.deleteAt(slot);
            int moved = size - position - 1;
            if (moved > 0) {
                System.arraycopy(elements, position + 1, elements, position, moved);
            }
            elements[--size] = null;
            for (int i = 0; i < index.keys.length; i++) {
                if (index.states[i] == 1 && index.positions[i] > position) {
                    index.positions[i]--;
                }
            }
            endWrite();
            return true;
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        int hash = item.hashCode();

        long observed = version;
        if ((observed & 1L) == 0L) {
            Index observedIndex = index;
            boolean result = observedIndex.find(item, hash) >= 0;
            long after = version;
            if (observed == after && (after & 1L) == 0L) {
                return result;
            }
        }

        synchronized (writerLock) {
            return index.find(item, hash) >= 0;
        }
    }

    public int indexOf(T item) {
        requireNonNull(item);
        int hash = item.hashCode();

        long observed = version;
        if ((observed & 1L) == 0L) {
            Index observedIndex = index;
            int slot = observedIndex.find(item, hash);
            int result = slot < 0 ? -1 : observedIndex.positions[slot];
            long after = version;
            if (observed == after && (after & 1L) == 0L) {
                return result;
            }
        }

        synchronized (writerLock) {
            int slot = index.find(item, hash);
            return slot < 0 ? -1 : index.positions[slot];
        }
    }

    public int size() {
        long observed = version;
        if ((observed & 1L) == 0L) {
            int result = size;
            long after = version;
            if (observed == after && (after & 1L) == 0L) {
                return result;
            }
        }

        synchronized (writerLock) {
            return size;
        }
    }

    public Object[] snapshot() {
        long observed = version;
        if ((observed & 1L) == 0L) {
            int observedSize = size;
            Object[] observedElements = elements;
            if (observedSize <= observedElements.length) {
                Object[] result = new Object[observedSize];
                System.arraycopy(observedElements, 0, result, 0, observedSize);
                long after = version;
                if (observed == after && (after & 1L) == 0L) {
                    return result;
                }
            }
        }

        synchronized (writerLock) {
            Object[] result = new Object[size];
            System.arraycopy(elements, 0, result, 0, size);
            return result;
        }
    }

    @SuppressWarnings("unchecked")
    private T cast(Object value) {
        return (T) value;
    }
}

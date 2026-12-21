@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}

    private static final int INITIAL_CAPACITY = 8;
    private T[] items;
    private Object[] hashTable;
    private int size;

    @SuppressWarnings("unchecked")
    public HashedArrayList() {
        items = (T[]) new Object[INITIAL_CAPACITY];
        hashTable = new Object[INITIAL_CAPACITY];
        size = 0;
    }

    @SuppressWarnings("unchecked")
    private void resize(int newSize) {
        T[] newItems = (T[]) new Object[newSize];
        Object[] newHashTable = new Object[newSize];

        for (int i = 0; i < size; i++) {
            T item = items[i];
            int hash = item.hashCode() & (newSize - 1);
            while (newHashTable[hash] != null) {
                hash = (hash + 1) & (newSize - 1);
            }
            newHashTable[hash] = item;
            newItems[i] = item;
        }

        items = newItems;
        hashTable = newHashTable;
    }

    public boolean add(T item) {
        synchronized (hashTable) {
            if (item == null) throw new NullPointerException();

            int hash = item.hashCode() & (hashTable.length - 1);
            while (hashTable[hash] != null) {
                if (hashTable[hash].equals(item)) return false;
                hash = (hash + 1) & (hashTable.length - 1);
            }

            if (size == items.length) resize(items.length << 1);

            items[size] = item;
            hashTable[hash] = item;
            size++;
            return true;
        }
    }

    public boolean insert(int index, T item) {
        synchronized (hashTable) {
            if (item == null) throw new NullPointerException();
            if (index < 0 || index > size) throw new IndexOutOfBoundsException();

            int hash = item.hashCode() & (hashTable.length - 1);
            while (hashTable[hash] != null) {
                if (hashTable[hash].equals(item)) return false;
                hash = (hash + 1) & (hashTable.length - 1);
            }

            if (size == items.length) resize(items.length << 1);

            System.arraycopy(items, index, items, index + 1, size - index);
            items[index] = item;
            hashTable[hash] = item;
            size++;
            return true;
        }
    }

    public T get(int index) {
        synchronized (hashTable) {
            if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
            return items[index];
        }
    }

    public T set(int index, T item) {
        synchronized (hashTable) {
            if (item == null) throw new NullPointerException();
            if (index < 0 || index >= size) throw new IndexOutOfBoundsException();

            T oldItem = items[index];
            if (!oldItem.equals(item)) {
                int hash = item.hashCode() & (hashTable.length - 1);
                while (hashTable[hash] != null && !hashTable[hash].equals(item)) {
                    hash = (hash + 1) & (hashTable.length - 1);
                }
                if (hashTable[hash] != null) throw new IllegalArgumentException();

                hash = oldItem.hashCode() & (hashTable.length - 1);
                while ((int) hashTable[hash] != index) {
                    hash = (hash + 1) & (hashTable.length - 1);
                }
                hashTable[hash] = (int) size;
            }

            items[index] = item;
            return oldItem;
        }
    }

    public T removeAt(int index) {
        synchronized (hashTable) {
            if (index < 0 || index >= size) throw new IndexOutOfBoundsException();

            T removedItem = items[index];
            int hash = removedItem.hashCode() & (hashTable.length - 1);
            while ((int) hashTable[hash] != index) {
                hash = (hash + 1) & (hashTable.length - 1);
            }
            hashTable[hash] = null;

            System.arraycopy(items, index + 1, items, index, size - index - 1);
            size--;
            return removedItem;
        }
    }

    public boolean remove(T item) {
        synchronized (hashTable) {
            if (item == null) throw new NullPointerException();

            int hash = item.hashCode() & (hashTable.length - 1);
            while (hashTable[hash] != null && !hashTable[hash].equals(item)) {
                hash = (hash + 1) & (hashTable.length - 1);
            }
            if (hashTable[hash] == null) return false;

            hashTable[hash] = null;
            int fromIndex = hash + 1 & (hashTable.length - 1);
            while (fromIndex != hash) {
                int fromHash = ((T) items[fromIndex]).hashCode() & (hashTable.length - 1);
                while (fromHash != fromIndex && hashTable[fromHash] != null) {
                    fromHash = (fromHash + 1) & (hashTable.length - 1);
                }
                if (fromHash == fromIndex) {
                    hashTable[fromHash] = (int) fromIndex;
                    break;
                }

                items[hash] = items[fromIndex];
                hashTable[hash] = (int) fromHash;
                hash = fromHash;
            }
            size--;
            return true;
        }
    }

    public boolean contains(T item) {
        synchronized (hashTable) {
            if (item == null) throw new NullPointerException();

            int hash = item.hashCode() & (hashTable.length - 1);
            while (hashTable[hash] != null && !hashTable[hash].equals(item)) {
                hash = (hash + 1) & (hashTable.length - 1);
            }
            return hashTable[hash] != null;
        }
    }

    public int indexOf(T item) {
        synchronized (hashTable) {
            if (item == null) throw new NullPointerException();

            int hash = item.hashCode() & (hashTable.length - 1);
            while (hashTable[hash] != null && !hashTable[hash].equals(item)) {
                hash = (hash + 1) & (hashTable.length - 1);
            }
            return hashTable[hash] != null ? hash : -1;
        }
    }

    public int size() {
        synchronized (hashTable) {
            return size;
        }
    }

    public Object[] snapshot() {
        synchronized (hashTable) {
            return Arrays.copyOf(items, size);
        }
    }
}

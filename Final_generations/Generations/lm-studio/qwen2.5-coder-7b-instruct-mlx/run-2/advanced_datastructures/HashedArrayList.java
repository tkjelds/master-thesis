@HashedArrayList.ThreadSafe
class HashedArrayList<T> {
    @interface ThreadSafe {}

    private static final int INITIAL_CAPACITY = 16;
    private T[] items;
    private int[] hashIndex;
    private int size;

    @SuppressWarnings("unchecked")
    public HashedArrayList() {
        items = (T[]) new Object[INITIAL_CAPACITY];
        hashIndex = new int[INITIAL_CAPACITY];
        for (int i = 0; i < INITIAL_CAPACITY; i++) {
            hashIndex[i] = -1;
        }
    }

    private synchronized boolean addInternal(T item, int index) {
        if (item == null) throw new NullPointerException();
        if (index < 0 || index > size) throw new IndexOutOfBoundsException();

        int hash = item.hashCode();
        int bucketIndex;
        do {
            bucketIndex = Math.abs(hash) % items.length;
        } while (hashIndex[bucketIndex] != -1 && !items[hashIndex[bucketIndex]].equals(item));

        if (hashIndex[bucketIndex] != -1) return false;

        items[index] = item;
        hashIndex[hash] = index;
        size++;

        if (size == items.length) resize();
        return true;
    }

    public boolean add(T item) {
        return addInternal(item, size);
    }

    public boolean insert(int index, T item) {
        return addInternal(item, index);
    }

    public T get(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
        return items[index];
    }

    public T set(int index, T item) {
        if (item == null) throw new NullPointerException();
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();

        T oldValue = items[index];
        if (oldValue.equals(item)) return oldValue;

        int hashOld = oldValue.hashCode();
        int hashNew = item.hashCode();

        if (hashIndex[hashOld] != index) throw new IllegalArgumentException("Cannot replace with equal item at another index");

        items[index] = item;
        hashIndex[hashOld] = -1;
        hashIndex[hashNew] = index;

        return oldValue;
    }

    public T removeAt(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();

        T item = items[index];
        int hash = item.hashCode();
        hashIndex[hash] = -1;
        items[index] = null;

        for (int i = index + 1; i < size; i++) {
            items[i - 1] = items[i];
        }
        items[size - 1] = null;
        size--;

        return item;
    }

    public boolean remove(T item) {
        if (item == null) throw new NullPointerException();

        int hash = item.hashCode();
        int index = hashIndex[hash];

        if (index == -1) return false;

        items[index] = null;
        hashIndex[hash] = -1;

        for (int i = index + 1; i < size; i++) {
            items[i - 1] = items[i];
        }
        items[size - 1] = null;
        size--;

        return true;
    }

    public boolean contains(T item) {
        if (item == null) throw new NullPointerException();

        int hash = item.hashCode();
        return hashIndex[hash] != -1;
    }

    public int indexOf(T item) {
        if (item == null) throw new NullPointerException();

        int hash = item.hashCode();
        return hashIndex[hash];
    }

    public int size() {
        return size;
    }

    @SuppressWarnings("unchecked")
    private void resize() {
        int newSize = items.length * 2;
        T[] newItems = (T[]) new Object[newSize];
        int[] newHashIndex = new int[newSize];

        for (int i = 0; i < newSize; i++) {
            newHashIndex[i] = -1;
        }

        for (int i = 0; i < items.length; i++) {
            if (items[i] != null) {
                int hash = items[i].hashCode();
                int bucketIndex;
                do {
                    bucketIndex = Math.abs(hash) % newItems.length;
                } while (newHashIndex[bucketIndex] != -1 && !items[i].equals(newItems[newHashIndex[bucketIndex]]));

                if (newHashIndex[bucketIndex] == -1) {
                    newItems[bucketIndex] = items[i];
                    newHashIndex[hash] = bucketIndex;
                }
            }
        }

        items = newItems;
        hashIndex = newHashIndex;
    }

    public Object[] snapshot() {
        return items.clone();
    }
}

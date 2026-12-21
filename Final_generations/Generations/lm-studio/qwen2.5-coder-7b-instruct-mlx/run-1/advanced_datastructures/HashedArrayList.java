@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}

    private static final float LOAD_FACTOR = 0.75f;
    private int size = 0;
    private T[] elements;
    private Object[] hashes;

    @SuppressWarnings("unchecked")
    public HashedArrayList() {
        elements = (T[]) new Object[16];
        hashes = new Object[16];
    }

    @SuppressWarnings("unchecked")
    private void resize() {
        int newCapacity = elements.length * 2;
        T[] newElements = (T[]) new Object[newCapacity];
        Object[] newHashes = new Object[newCapacity];

        for (int i = 0; i < size; i++) {
            int newIndex = calculateHashIndex(hashes[i], newCapacity);
            while (newElements[newIndex] != null) {
                newIndex = (newIndex + 1) % newCapacity;
            }
            newElements[newIndex] = elements[i];
            newHashes[newIndex] = hashes[i];
        }

        elements = newElements;
        hashes = newHashes;
    }

    private int calculateHashIndex(Object hash, int capacity) {
        return Math.abs(hash.hashCode()) % capacity;
    }

    @SuppressWarnings("unchecked")
    public synchronized boolean add(T item) {
        if (item == null) throw new NullPointerException();
        int index = calculateHashIndex(item.hashCode(), elements.length);
        while (elements[index] != null) {
            if (elements[index].equals(item)) return false;
            index = (index + 1) % elements.length;
        }
        if (size >= elements.length * LOAD_FACTOR) resize();
        elements[index] = item;
        hashes[index] = item.hashCode();
        size++;
        return true;
    }

    @SuppressWarnings("unchecked")
    public synchronized boolean insert(int index, T item) {
        if (item == null) throw new NullPointerException();
        if (index < 0 || index > size) throw new IndexOutOfBoundsException();

        int newIndex = calculateHashIndex(item.hashCode(), elements.length);
        while (elements[newIndex] != null) {
            if (elements[newIndex].equals(item)) return false;
            newIndex = (newIndex + 1) % elements.length;
        }
        if (size >= elements.length * LOAD_FACTOR) resize();

        for (int i = size; i > index; i--) {
            elements[i] = elements[i - 1];
            hashes[i] = hashes[i - 1];
        }
        elements[index] = item;
        hashes[index] = item.hashCode();
        size++;
        return true;
    }

    @SuppressWarnings("unchecked")
    public synchronized T get(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
        return elements[index];
    }

    @SuppressWarnings("unchecked")
    public synchronized T set(int index, T item) {
        if (item == null) throw new NullPointerException();
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();

        T oldItem = elements[index];
        if (oldItem.equals(item)) return item;
        int newIndex = calculateHashIndex(item.hashCode(), elements.length);
        while (elements[newIndex] != null) {
            if (elements[newIndex].equals(item)) throw new IllegalArgumentException();
            newIndex = (newIndex + 1) % elements.length;
        }

        for (int i = index; i < size - 1; i++) {
            elements[i] = elements[i + 1];
            hashes[i] = hashes[i + 1];
        }
        size--;
        elements[size] = item;
        hashes[index] = item.hashCode();
        return oldItem;
    }

    public synchronized T removeAt(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
        T item = elements[index];
        for (int i = index; i < size - 1; i++) {
            elements[i] = elements[i + 1];
            hashes[i] = hashes[i + 1];
        }
        size--;
        return item;
    }

    @SuppressWarnings("unchecked")
    public synchronized boolean remove(T item) {
        if (item == null) throw new NullPointerException();
        int index = calculateHashIndex(item.hashCode(), elements.length);
        while (elements[index] != null) {
            if (elements[index].equals(item)) {
                for (int i = index; i < size - 1; i++) {
                    elements[i] = elements[i + 1];
                    hashes[i] = hashes[i + 1];
                }
                size--;
                return true;
            }
            index = (index + 1) % elements.length;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    public synchronized boolean contains(T item) {
        return indexOf(item) != -1;
    }

    @SuppressWarnings("unchecked")
    public synchronized int indexOf(T item) {
        if (item == null) throw new NullPointerException();
        int index = calculateHashIndex(item.hashCode(), elements.length);
        while (elements[index] != null) {
            if (elements[index].equals(item)) return index;
            index = (index + 1) % elements.length;
        }
        return -1;
    }

    public synchronized int size() {
        return size;
    }

    @SuppressWarnings("unchecked")
    public synchronized Object[] snapshot() {
        T[] snapshot = (T[]) new Object[size];
        System.arraycopy(elements, 0, snapshot, 0, size);
        return snapshot;
    }
}

@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}

    private static final int LOCK_COUNT = 64;
    private static final int INITIAL_CAPACITY = 16;

    private final Object[] locks = new Object[LOCK_COUNT];
    private Object[] elements = new Object[INITIAL_CAPACITY];
    private Entry[] positions = new Entry[INITIAL_CAPACITY];
    private Entry[] buckets = new Entry[INITIAL_CAPACITY];
    private int size;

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

    public HashedArrayList() {
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new Object();
        }
    }

    public boolean add(T item) {
        requireNonNull(item);
        synchronized (locks[0]) {
            lockAllExceptFirst();
            try {
                int hash = spread(item.hashCode());
                if (find(item, hash) != null) {
                    return false;
                }
                ensureElementCapacity(size + 1);
                ensureBucketCapacity(size + 1);
                append(item, hash);
                return true;
            } finally {
                unlockAllExceptFirst();
            }
        }
    }

    public boolean insert(int index, T item) {
        requireNonNull(item);
        synchronized (locks[0]) {
            lockAllExceptFirst();
            try {
                checkInsertIndex(index);
                int hash = spread(item.hashCode());
                if (find(item, hash) != null) {
                    return false;
                }
                ensureElementCapacity(size + 1);
                ensureBucketCapacity(size + 1);
                for (int i = size; i > index; i--) {
                    elements[i] = elements[i - 1];
                    positions[i] = positions[i - 1];
                    positions[i].index = i;
                }
                Entry entry = new Entry(item, hash, index);
                elements[index] = item;
                positions[index] = entry;
                link(entry);
                size++;
                return true;
            } finally {
                unlockAllExceptFirst();
            }
        }
    }

    public T get(int index) {
        synchronized (locks[index & (LOCK_COUNT - 1)]) {
            checkElementIndex(index);
            return itemAt(index);
        }
    }

    public T set(int index, T item) {
        requireNonNull(item);
        synchronized (locks[0]) {
            lockAllExceptFirst();
            try {
                checkElementIndex(index);
                int hash = spread(item.hashCode());
                Entry duplicate = find(item, hash);
                Entry current = positions[index];
                if (duplicate != null && duplicate != current) {
                    throw new IllegalArgumentException("Item already exists at another index");
                }
                T previous = itemAt(index);
                current.item = item;
                elements[index] = item;
                return previous;
            } finally {
                unlockAllExceptFirst();
            }
        }
    }

    public T removeAt(int index) {
        synchronized (locks[0]) {
            lockAllExceptFirst();
            try {
                checkElementIndex(index);
                Entry removed = positions[index];
                T previous = itemAt(index);
                unlink(removed);
                for (int i = index; i < size - 1; i++) {
                    elements[i] = elements[i + 1];
                    positions[i] = positions[i + 1];
                    positions[i].index = i;
                }
                elements[--size] = null;
                positions[size] = null;
                return previous;
            } finally {
                unlockAllExceptFirst();
            }
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);
        synchronized (locks[0]) {
            lockAllExceptFirst();
            try {
                Entry entry = find(item, spread(item.hashCode()));
                if (entry == null) {
                    return false;
                }
                removeEntryAt(entry);
                return true;
            } finally {
                unlockAllExceptFirst();
            }
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        int hash = spread(item.hashCode());
        synchronized (locks[bucketIndex(hash, buckets.length) & (LOCK_COUNT - 1)]) {
            return find(item, hash) != null;
        }
    }

    public int indexOf(T item) {
        requireNonNull(item);
        int hash = spread(item.hashCode());
        synchronized (locks[bucketIndex(hash, buckets.length) & (LOCK_COUNT - 1)]) {
            Entry entry = find(item, hash);
            return entry == null ? -1 : entry.index;
        }
    }

    public int size() {
        synchronized (locks[0]) {
            lockAllExceptFirst();
            try {
                return size;
            } finally {
                unlockAllExceptFirst();
            }
        }
    }

    public Object[] snapshot() {
        synchronized (locks[0]) {
            lockAllExceptFirst();
            try {
                Object[] copy = new Object[size];
                System.arraycopy(elements, 0, copy, 0, size);
                return copy;
            } finally {
                unlockAllExceptFirst();
            }
        }
    }

    private void append(T item, int hash) {
        Entry entry = new Entry(item, hash, size);
        elements[size] = item;
        positions[size] = entry;
        link(entry);
        size++;
    }

    private void removeEntryAt(Entry entry) {
        int index = entry.index;
        unlink(entry);
        for (int i = index; i < size - 1; i++) {
            elements[i] = elements[i + 1];
            positions[i] = positions[i + 1];
            positions[i].index = i;
        }
        elements[--size] = null;
        positions[size] = null;
    }

    private Entry find(Object item, int hash) {
        for (Entry entry = buckets[bucketIndex(hash, buckets.length)];
             entry != null; entry = entry.next) {
            if (entry.hash == hash && entry.item.equals(item)) {
                return entry;
            }
        }
        return null;
    }

    private void link(Entry entry) {
        int bucket = bucketIndex(entry.hash, buckets.length);
        entry.next = buckets[bucket];
        buckets[bucket] = entry;
    }

    private void unlink(Entry target) {
        int bucket = bucketIndex(target.hash, buckets.length);
        Entry previous = null;
        for (Entry entry = buckets[bucket]; entry != null; entry = entry.next) {
            if (entry == target) {
                if (previous == null) {
                    buckets[bucket] = entry.next;
                } else {
                    previous.next = entry.next;
                }
                entry.next = null;
                return;
            }
            previous = entry;
        }
    }

    private void ensureElementCapacity(int required) {
        if (required <= elements.length) {
            return;
        }
        int capacity = elements.length << 1;
        while (capacity < required) {
            capacity <<= 1;
        }
        Object[] newElements = new Object[capacity];
        Entry[] newPositions = new Entry[capacity];
        System.arraycopy(elements, 0, newElements, 0, size);
        System.arraycopy(positions, 0, newPositions, 0, size);
        elements = newElements;
        positions = newPositions;
    }

    private void ensureBucketCapacity(int required) {
        if (required * 4 <= buckets.length * 3) {
            return;
        }
        int capacity = buckets.length << 1;
        while (required * 4 > capacity * 3) {
            capacity <<= 1;
        }
        Entry[] newBuckets = new Entry[capacity];
        for (int i = 0; i < size; i++) {
            Entry entry = positions[i];
            int bucket = bucketIndex(entry.hash, capacity);
            entry.next = newBuckets[bucket];
            newBuckets[bucket] = entry;
        }
        buckets = newBuckets;
    }

    private void checkElementIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
        }
    }

    private void checkInsertIndex(int index) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
        }
    }

    private static int spread(int hash) {
        return hash ^ (hash >>> 16);
    }

    private static int bucketIndex(int hash, int capacity) {
        return hash & (capacity - 1);
    }

    private static void requireNonNull(Object item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }

    private void lockAllExceptFirst() {
        for (int i = 1; i < locks.length; i++) {
            synchronized (locks[i]) {
                // Acquire each stripe in a fixed order.
            }
        }
    }

    private void unlockAllExceptFirst() {
    }

    @SuppressWarnings("unchecked")
    private T itemAt(int index) {
        return (T) elements[index];
    }
}

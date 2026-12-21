@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}

    private static final int LOCK_COUNT = 16;
    private static final int INITIAL_CAPACITY = 16;
    private static final int MAX_TABLE_CAPACITY = 1 << 30;

    private static final int ADD = 0;
    private static final int INSERT = 1;
    private static final int SET = 2;
    private static final int REMOVE_AT = 3;
    private static final int REMOVE = 4;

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

    private static final class Mutation {
        final int kind;
        final int index;
        final Object item;
        Object result;
        boolean changed;

        Mutation(int kind, int index, Object item) {
            this.kind = kind;
            this.index = index;
            this.item = item;
        }
    }

    private final Object writerLock = new Object();
    private final Object[] readLocks = new Object[LOCK_COUNT];
    private Entry[] sequence = new Entry[INITIAL_CAPACITY];
    private Entry[] table = new Entry[INITIAL_CAPACITY];
    private int size;

    public HashedArrayList() {
        for (int i = 0; i < readLocks.length; i++) {
            readLocks[i] = new Object();
        }
    }

    public boolean add(T item) {
        requireItem(item);
        Mutation mutation = new Mutation(ADD, 0, item);
        mutate(mutation);
        return mutation.changed;
    }

    public boolean insert(int index, T item) {
        requireItem(item);
        Mutation mutation = new Mutation(INSERT, index, item);
        mutate(mutation);
        return mutation.changed;
    }

    public T get(int index) {
        synchronized (readLocks[index & (LOCK_COUNT - 1)]) {
            checkElementIndex(index);
            return cast(sequence[index].item);
        }
    }

    public T set(int index, T item) {
        requireItem(item);
        Mutation mutation = new Mutation(SET, index, item);
        mutate(mutation);
        return cast(mutation.result);
    }

    public T removeAt(int index) {
        Mutation mutation = new Mutation(REMOVE_AT, index, null);
        mutate(mutation);
        return cast(mutation.result);
    }

    public boolean remove(T item) {
        requireItem(item);
        Mutation mutation = new Mutation(REMOVE, 0, item);
        mutate(mutation);
        return mutation.changed;
    }

    public boolean contains(T item) {
        return indexOf(item) >= 0;
    }

    public int indexOf(T item) {
        requireItem(item);
        int hash = hash(item);
        synchronized (readLocks[hash & (LOCK_COUNT - 1)]) {
            Entry entry = find(item, hash);
            return entry == null ? -1 : entry.index;
        }
    }

    public int size() {
        synchronized (readLocks[0]) {
            return size;
        }
    }

    public Object[] snapshot() {
        synchronized (readLocks[0]) {
            Object[] result = new Object[size];
            for (int i = 0; i < size; i++) {
                result[i] = sequence[i].item;
            }
            return result;
        }
    }

    /*
     * Readers hold one stripe. Writers acquire every stripe in a fixed order,
     * so readers can overlap while no reader can observe a partial mutation.
     * Monitor contention can block; no fairness guarantee is made.
     */
    private void mutate(Mutation mutation) {
        synchronized (writerLock) {
            lockForMutation(mutation, 0);
        }
    }

    private void lockForMutation(Mutation mutation, int stripe) {
        if (stripe == LOCK_COUNT) {
            applyMutation(mutation);
            return;
        }
        synchronized (readLocks[stripe]) {
            lockForMutation(mutation, stripe + 1);
        }
    }

    private void applyMutation(Mutation mutation) {
        switch (mutation.kind) {
            case ADD:
                insertItem(size, mutation);
                break;
            case INSERT:
                checkInsertIndex(mutation.index);
                insertItem(mutation.index, mutation);
                break;
            case SET:
                setItem(mutation);
                break;
            case REMOVE_AT:
                checkElementIndex(mutation.index);
                mutation.result = removeEntry(sequence[mutation.index]);
                break;
            case REMOVE:
                int hash = hash(mutation.item);
                Entry entry = find(mutation.item, hash);
                if (entry != null) {
                    removeEntry(entry);
                    mutation.changed = true;
                }
                break;
            default:
                throw new AssertionError();
        }
    }

    private void insertItem(int index, Mutation mutation) {
        int hash = hash(mutation.item);
        if (find(mutation.item, hash) != null) {
            return;
        }
        if (size == Integer.MAX_VALUE) {
            throw new OutOfMemoryError("List too large");
        }

        Entry entry = new Entry(mutation.item, hash, index);
        ensureSequenceCapacity(size + 1);
        ensureTableCapacity(size + 1);

        for (int i = size; i > index; i--) {
            sequence[i] = sequence[i - 1];
            sequence[i].index = i;
        }
        sequence[index] = entry;
        link(entry);
        size++;
        mutation.changed = true;
    }

    private void setItem(Mutation mutation) {
        checkElementIndex(mutation.index);
        int hash = hash(mutation.item);
        Entry existing = find(mutation.item, hash);
        Entry current = sequence[mutation.index];

        if (existing != null && existing != current) {
            throw new IllegalArgumentException("Duplicate item");
        }

        mutation.result = current.item;
        if (existing == current) {
            current.item = mutation.item;
        } else {
            unlink(current);
            current.item = mutation.item;
            current.hash = hash;
            link(current);
        }
    }

    private Object removeEntry(Entry entry) {
        Object oldItem = entry.item;
        int index = entry.index;
        unlink(entry);

        for (int i = index; i < size - 1; i++) {
            sequence[i] = sequence[i + 1];
            sequence[i].index = i;
        }
        sequence[--size] = null;
        return oldItem;
    }

    private Entry find(Object item, int hash) {
        Entry entry = table[hash & (table.length - 1)];
        while (entry != null) {
            if (entry.hash == hash
                    && (entry.item == item || item.equals(entry.item))) {
                return entry;
            }
            entry = entry.next;
        }
        return null;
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

    private void ensureSequenceCapacity(int required) {
        if (required <= sequence.length) {
            return;
        }
        int capacity = sequence.length <= Integer.MAX_VALUE / 2
                ? sequence.length * 2 : Integer.MAX_VALUE;
        if (capacity < required) {
            capacity = required;
        }
        Entry[] expanded = new Entry[capacity];
        for (int i = 0; i < size; i++) {
            expanded[i] = sequence[i];
        }
        sequence = expanded;
    }

    private void ensureTableCapacity(int required) {
        if (required <= table.length - table.length / 4
                || table.length == MAX_TABLE_CAPACITY) {
            return;
        }
        Entry[] expanded = new Entry[table.length * 2];
        for (int i = 0; i < table.length; i++) {
            Entry entry = table[i];
            while (entry != null) {
                Entry next = entry.next;
                int bucket = entry.hash & (expanded.length - 1);
                entry.next = expanded[bucket];
                expanded[bucket] = entry;
                entry = next;
            }
        }
        table = expanded;
    }

    private void checkElementIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException();
        }
    }

    private void checkInsertIndex(int index) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException();
        }
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException();
        }
    }

    private static int hash(Object item) {
        int hash = item.hashCode();
        return hash ^ (hash >>> 16);
    }

    @SuppressWarnings("unchecked")
    private T cast(Object item) {
        return (T) item;
    }
}

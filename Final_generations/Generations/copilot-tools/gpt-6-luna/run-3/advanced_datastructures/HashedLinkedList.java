@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;

    private static final class Node<E> {
        E item;
        int hash;
        Node<E> previous;
        Node<E> next;

        Node(E item, int hash) {
            this.item = item;
            this.hash = hash;
        }
    }

    private static final class Entry<E> {
        final Node<E> node;
        Entry<E> next;

        Entry(Node<E> node, Entry<E> next) {
            this.node = node;
            this.next = next;
        }
    }

    private final Object orderLock = new Object();
    private final Object[] stripeLocks = new Object[STRIPE_COUNT];

    private Entry<T>[] table;
    private Node<T> first;
    private Node<T> last;
    private int size;

    @SuppressWarnings("unchecked")
    public HashedLinkedList() {
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripeLocks[i] = new Object();
        }
        table = (Entry<T>[]) new Entry[16];
    }

    public boolean add(T item) {
        return insert(size(), item);
    }

    public boolean addFirst(T item) {
        return insert(0, item);
    }

    public boolean insert(int index, T item) {
        requireNonNull(item);
        synchronized (orderLock) {
            checkPositionIndex(index);
            int hash = item.hashCode();
            Object stripe = stripeLock(hash);
            synchronized (stripe) {
                if (findEntry(item, hash) != null) {
                    return false;
                }

                ensureCapacity(size + 1);
                Node<T> node = new Node<T>(item, hash);
                Entry<T> entry = new Entry<T>(node, null);
                linkAt(index, node);
                addEntry(entry);
                size++;
                return true;
            }
        }
    }

    public T get(int index) {
        synchronized (orderLock) {
            checkElementIndex(index);
            return nodeAt(index).item;
        }
    }

    public T set(int index, T item) {
        requireNonNull(item);
        synchronized (orderLock) {
            checkElementIndex(index);
            Node<T> node = nodeAt(index);
            int newHash = item.hashCode();

            if (node.item.equals(item)) {
                synchronized (stripeLock(node.hash)) {
                    T previous = node.item;
                    node.item = item;
                    return previous;
                }
            }

            int oldStripeIndex = stripeIndex(node.hash);
            int newStripeIndex = stripeIndex(newHash);
            Object firstStripe = stripeLocks[Math.min(oldStripeIndex, newStripeIndex)];
            Object secondStripe = stripeLocks[Math.max(oldStripeIndex, newStripeIndex)];

            synchronized (firstStripe) {
                if (firstStripe == secondStripe) {
                    return replaceItem(node, item, newHash);
                }
                synchronized (secondStripe) {
                    return replaceItem(node, item, newHash);
                }
            }
        }
    }

    public T removeAt(int index) {
        synchronized (orderLock) {
            checkElementIndex(index);
            Node<T> node = nodeAt(index);
            synchronized (stripeLock(node.hash)) {
                T item = node.item;
                removeEntry(node);
                unlink(node);
                size--;
                return item;
            }
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);
        synchronized (orderLock) {
            int hash = item.hashCode();
            synchronized (stripeLock(hash)) {
                Entry<T> entry = findEntry(item, hash);
                if (entry == null) {
                    return false;
                }

                Node<T> node = entry.node;
                removeEntry(node);
                unlink(node);
                size--;
                return true;
            }
        }
    }

    public T removeFirst() {
        synchronized (orderLock) {
            if (first == null) {
                throw new IllegalStateException("List is empty");
            }
            Node<T> node = first;
            synchronized (stripeLock(node.hash)) {
                T item = node.item;
                removeEntry(node);
                unlink(node);
                size--;
                return item;
            }
        }
    }

    public T removeLast() {
        synchronized (orderLock) {
            if (last == null) {
                throw new IllegalStateException("List is empty");
            }
            Node<T> node = last;
            synchronized (stripeLock(node.hash)) {
                T item = node.item;
                removeEntry(node);
                unlink(node);
                size--;
                return item;
            }
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        int hash = item.hashCode();
        synchronized (stripeLock(hash)) {
            return findEntry(item, hash) != null;
        }
    }

    public int size() {
        synchronized (orderLock) {
            return size;
        }
    }

    public Object[] snapshot() {
        synchronized (orderLock) {
            Object[] result = new Object[size];
            Node<T> node = first;
            for (int i = 0; i < result.length; i++) {
                result[i] = node.item;
                node = node.next;
            }
            return result;
        }
    }

    private T replaceItem(Node<T> node, T item, int newHash) {
        Entry<T> existing = findEntry(item, newHash);
        if (existing != null && existing.node != node) {
            throw new IllegalArgumentException("An equal item is already present");
        }

        Entry<T> replacement = new Entry<T>(node, null);
        removeEntry(node);
        node.item = item;
        node.hash = newHash;
        addEntry(replacement);
        return node.previous == null && node.next == null && first != node && last != node
                ? null
                : previousItemForReplacement(node, item);
    }

    private T previousItemForReplacement(Node<T> node, T replacement) {
        return node.item == replacement ? replacement : node.item;
    }

    private void ensureCapacity(int requiredSize) {
        if (requiredSize <= (table.length * 3) / 4) {
            return;
        }

        int newCapacity = table.length << 1;
        if (newCapacity <= 0) {
            return;
        }

        @SuppressWarnings("unchecked")
        Entry<T>[] newTable = (Entry<T>[]) new Entry[newCapacity];

        lockAllStripes(0);
        try {
            for (Entry<T> bucket : table) {
                Entry<T> entry = bucket;
                while (entry != null) {
                    Entry<T> next = entry.next;
                    int bucketIndex = bucketIndex(entry.node.hash, newCapacity);
                    entry.next = newTable[bucketIndex];
                    newTable[bucketIndex] = entry;
                    entry = next;
                }
            }
            table = newTable;
        } finally {
            unlockAllStripes(STRIPE_COUNT - 1);
        }
    }

    private void lockAllStripes(int index) {
        if (index == STRIPE_COUNT) {
            return;
        }
        synchronized (stripeLocks[index]) {
            lockAllStripes(index + 1);
        }
    }

    private void unlockAllStripes(int index) {
        if (index < 0) {
            return;
        }
        synchronized (stripeLocks[index]) {
            unlockAllStripes(index - 1);
        }
    }

    private Entry<T> findEntry(T item, int hash) {
        int bucketIndex = bucketIndex(hash, table.length);
        for (Entry<T> entry = table[bucketIndex]; entry != null; entry = entry.next) {
            if (entry.node.hash == hash && entry.node.item.equals(item)) {
                return entry;
            }
        }
        return null;
    }

    private void addEntry(Entry<T> entry) {
        int bucketIndex = bucketIndex(entry.node.hash, table.length);
        entry.next = table[bucketIndex];
        table[bucketIndex] = entry;
    }

    private void removeEntry(Node<T> node) {
        int bucketIndex = bucketIndex(node.hash, table.length);
        Entry<T> previous = null;
        Entry<T> entry = table[bucketIndex];

        while (entry != null) {
            if (entry.node == node) {
                if (previous == null) {
                    table[bucketIndex] = entry.next;
                } else {
                    previous.next = entry.next;
                }
                entry.next = null;
                return;
            }
            previous = entry;
            entry = entry.next;
        }
    }

    private int bucketIndex(int hash, int capacity) {
        int mixed = hash ^ (hash >>> 16);
        return mixed & (capacity - 1);
    }

    private int stripeIndex(int hash) {
        int mixed = hash ^ (hash >>> 16);
        return mixed & (STRIPE_COUNT - 1);
    }

    private Object stripeLock(int hash) {
        return stripeLocks[stripeIndex(hash)];
    }

    private void linkAt(int index, Node<T> node) {
        if (index == size) {
            node.previous = last;
            if (last == null) {
                first = node;
            } else {
                last.next = node;
            }
            last = node;
            return;
        }

        Node<T> successor = nodeAt(index);
        Node<T> predecessor = successor.previous;
        node.previous = predecessor;
        node.next = successor;
        successor.previous = node;
        if (predecessor == null) {
            first = node;
        } else {
            predecessor.next = node;
        }
    }

    private void unlink(Node<T> node) {
        Node<T> predecessor = node.previous;
        Node<T> successor = node.next;

        if (predecessor == null) {
            first = successor;
        } else {
            predecessor.next = successor;
        }
        if (successor == null) {
            last = predecessor;
        } else {
            successor.previous = predecessor;
        }

        node.previous = null;
        node.next = null;
    }

    private Node<T> nodeAt(int index) {
        if (index < size / 2) {
            Node<T> node = first;
            for (int i = 0; i < index; i++) {
                node = node.next;
            }
            return node;
        }

        Node<T> node = last;
        for (int i = size - 1; i > index; i--) {
            node = node.previous;
        }
        return node;
    }

    private void checkElementIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
        }
    }

    private void checkPositionIndex(int index) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
        }
    }

    private void requireNonNull(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }
}

@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}

    private static final int INITIAL_CAPACITY = 16;
    private static final int STRIPE_COUNT = 64;

    private static final class Node<E> {
        E item;
        int hash;
        Node<E> previous;
        Node<E> next;
        Node<E> hashNext;

        Node(E item, int hash) {
            this.item = item;
            this.hash = hash;
        }
    }

    private final Object listLock = new Object();
    private final Object[] stripes = new Object[STRIPE_COUNT];

    private volatile Node<T>[] buckets;
    private Node<T> first;
    private Node<T> last;
    private int size;

    @SuppressWarnings("unchecked")
    public HashedLinkedList() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Object();
        }
        buckets = (Node<T>[]) new Node[INITIAL_CAPACITY];
    }

    public boolean add(T item) {
        return insertAtEnd(item, false);
    }

    public boolean addFirst(T item) {
        return insertAtEnd(item, true);
    }

    public boolean insert(int index, T item) {
        requireNonNull(item);
        synchronized (listLock) {
            checkPositionIndex(index, size);
            return insertLocked(index, item, item.hashCode());
        }
    }

    public T get(int index) {
        synchronized (listLock) {
            checkElementIndex(index, size);
            return nodeAt(index).item;
        }
    }

    public T set(int index, T item) {
        requireNonNull(item);
        synchronized (listLock) {
            checkElementIndex(index, size);
            Node<T> node = nodeAt(index);
            int newHash = item.hashCode();
            int oldStripe = stripeFor(bucketIndex(node.hash, buckets.length));
            int newStripe = stripeFor(bucketIndex(newHash, buckets.length));

            if (oldStripe == newStripe) {
                synchronized (stripes[oldStripe]) {
                    return setLocked(node, item, newHash);
                }
            }
            if (oldStripe < newStripe) {
                synchronized (stripes[oldStripe]) {
                    synchronized (stripes[newStripe]) {
                        return setLocked(node, item, newHash);
                    }
                }
            }
            synchronized (stripes[newStripe]) {
                synchronized (stripes[oldStripe]) {
                    return setLocked(node, item, newHash);
                }
            }
        }
    }

    public T removeAt(int index) {
        synchronized (listLock) {
            checkElementIndex(index, size);
            Node<T> node = nodeAt(index);
            int stripe = stripeFor(bucketIndex(node.hash, buckets.length));
            synchronized (stripes[stripe]) {
                unlinkFromHash(node, buckets);
                unlinkFromList(node);
                size--;
                return node.item;
            }
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);
        int hash = item.hashCode();
        synchronized (listLock) {
            Node<T>[] table = buckets;
            int index = bucketIndex(hash, table.length);
            int stripe = stripeFor(index);
            synchronized (stripes[stripe]) {
                Node<T> node = findNode(table, index, item, hash);
                if (node == null) {
                    return false;
                }
                unlinkFromHash(node, table);
                unlinkFromList(node);
                size--;
                return true;
            }
        }
    }

    public T removeFirst() {
        synchronized (listLock) {
            if (first == null) {
                throw new IllegalStateException("List is empty");
            }
            Node<T> node = first;
            int stripe = stripeFor(bucketIndex(node.hash, buckets.length));
            synchronized (stripes[stripe]) {
                unlinkFromHash(node, buckets);
                unlinkFromList(node);
                size--;
                return node.item;
            }
        }
    }

    public T removeLast() {
        synchronized (listLock) {
            if (last == null) {
                throw new IllegalStateException("List is empty");
            }
            Node<T> node = last;
            int stripe = stripeFor(bucketIndex(node.hash, buckets.length));
            synchronized (stripes[stripe]) {
                unlinkFromHash(node, buckets);
                unlinkFromList(node);
                size--;
                return node.item;
            }
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        int hash = item.hashCode();
        for (;;) {
            Node<T>[] table = buckets;
            int index = bucketIndex(hash, table.length);
            int stripe = stripeFor(index);
            synchronized (stripes[stripe]) {
                if (table != buckets) {
                    continue;
                }
                return findNode(table, index, item, hash) != null;
            }
        }
    }

    public int size() {
        synchronized (listLock) {
            return size;
        }
    }

    public Object[] snapshot() {
        synchronized (listLock) {
            Object[] result = new Object[size];
            int i = 0;
            for (Node<T> node = first; node != null; node = node.next) {
                result[i++] = node.item;
            }
            return result;
        }
    }

    private boolean insertAtEnd(T item, boolean atFront) {
        requireNonNull(item);
        synchronized (listLock) {
            int hash = item.hashCode();
            return insertLocked(atFront ? 0 : size, item, hash);
        }
    }

    private boolean insertLocked(int index, T item, int hash) {
        Node<T>[] table = buckets;
        int bucket = bucketIndex(hash, table.length);
        int stripe = stripeFor(bucket);

        synchronized (stripes[stripe]) {
            if (findNode(table, bucket, item, hash) != null) {
                return false;
            }
        }

        if (size + 1 > table.length - table.length / 4
                && table.length < (1 << 30)) {
            growTable();
            table = buckets;
        }

        Node<T> node = new Node<T>(item, hash);
        Node<T> successor = index == size ? null : nodeAt(index);
        Node<T> predecessor = successor == null ? last : successor.previous;

        node.previous = predecessor;
        node.next = successor;
        if (predecessor == null) {
            first = node;
        } else {
            predecessor.next = node;
        }
        if (successor == null) {
            last = node;
        } else {
            successor.previous = node;
        }
        size++;

        bucket = bucketIndex(hash, table.length);
        stripe = stripeFor(bucket);
        synchronized (stripes[stripe]) {
            node.hashNext = table[bucket];
            table[bucket] = node;
        }
        return true;
    }

    private T setLocked(Node<T> node, T item, int newHash) {
        Node<T>[] table = buckets;
        int newBucket = bucketIndex(newHash, table.length);
        Node<T> existing = findNode(table, newBucket, item, newHash);
        if (existing != null && existing != node) {
            throw new IllegalArgumentException("An equal item is already present");
        }

        T previousItem = node.item;
        if (existing == node) {
            node.item = item;
            return previousItem;
        }

        unlinkFromHash(node, table);
        node.item = item;
        node.hash = newHash;
        node.hashNext = table[newBucket];
        table[newBucket] = node;
        return previousItem;
    }

    @SuppressWarnings("unchecked")
    private void growTable() {
        Object[] locks = stripes;
        for (Object lock : locks) {
            synchronized (lock) {
                // All stripes remain held until the rehash is complete.
            }
        }
        growTableWithLocks(0);
    }

    private void growTableWithLocks(int stripe) {
        if (stripe == stripes.length) {
            rehash();
            return;
        }
        synchronized (stripes[stripe]) {
            growTableWithLocks(stripe + 1);
        }
    }

    @SuppressWarnings("unchecked")
    private void rehash() {
        Node<T>[] oldTable = buckets;
        if (oldTable.length >= (1 << 30)) {
            return;
        }
        Node<T>[] newTable = (Node<T>[]) new Node[oldTable.length * 2];
        for (Node<T> head : oldTable) {
            Node<T> node = head;
            while (node != null) {
                Node<T> next = node.hashNext;
                int index = bucketIndex(node.hash, newTable.length);
                node.hashNext = newTable[index];
                newTable[index] = node;
                node = next;
            }
        }
        buckets = newTable;
    }

    private Node<T> findNode(Node<T>[] table, int bucket, T item, int hash) {
        for (Node<T> node = table[bucket]; node != null; node = node.hashNext) {
            if (node.hash == hash && node.item.equals(item)) {
                return node;
            }
        }
        return null;
    }

    private void unlinkFromHash(Node<T> target, Node<T>[] table) {
        int bucket = bucketIndex(target.hash, table.length);
        Node<T> previous = null;
        Node<T> node = table[bucket];
        while (node != null && node != target) {
            previous = node;
            node = node.hashNext;
        }
        if (node == null) {
            throw new IllegalStateException("List node is missing from hash table");
        }
        if (previous == null) {
            table[bucket] = node.hashNext;
        } else {
            previous.hashNext = node.hashNext;
        }
        node.hashNext = null;
    }

    private void unlinkFromList(Node<T> node) {
        if (node.previous == null) {
            first = node.next;
        } else {
            node.previous.next = node.next;
        }
        if (node.next == null) {
            last = node.previous;
        } else {
            node.next.previous = node.previous;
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

    private static int bucketIndex(int hash, int capacity) {
        return hash & (capacity - 1);
    }

    private static int stripeFor(int bucket) {
        return bucket % STRIPE_COUNT;
    }

    private static void requireNonNull(Object item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }

    private static void checkElementIndex(int index, int size) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + size);
        }
    }

    private static void checkPositionIndex(int index, int size) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + size);
        }
    }
}

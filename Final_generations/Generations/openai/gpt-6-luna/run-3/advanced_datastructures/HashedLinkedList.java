@HashedLinkedList.ThreadSafe
public final class HashedLinkedList<T> {
    @interface ThreadSafe {}

    private static final int INITIAL_CAPACITY = 16;
    private static final int STRIPE_COUNT = 32;

    private final Object stateLock = new Object();
    private final Object[] stripes = new Object[STRIPE_COUNT];

    private Node<T> head;
    private Node<T> tail;
    private int size;
    private Entry<T>[] buckets;

    private static final class Node<E> {
        E item;
        Node<E> prev;
        Node<E> next;

        Node(E item) {
            this.item = item;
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

    @SuppressWarnings("unchecked")
    public HashedLinkedList() {
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Object();
        }
        buckets = (Entry<T>[]) new Entry[INITIAL_CAPACITY];
    }

    public boolean add(T item) {
        requireNonNull(item);
        synchronized (stateLock) {
            int stripe = stripeFor(item.hashCode());
            synchronized (stripes[stripe]) {
                if (findEntry(item) != null) {
                    return false;
                }
                Node<T> node = new Node<T>(item);
                linkBefore(null, node);
                insertEntry(node);
                return true;
            }
        }
    }

    public boolean addFirst(T item) {
        requireNonNull(item);
        synchronized (stateLock) {
            int stripe = stripeFor(item.hashCode());
            synchronized (stripes[stripe]) {
                if (findEntry(item) != null) {
                    return false;
                }
                Node<T> node = new Node<T>(item);
                linkBefore(head, node);
                insertEntry(node);
                return true;
            }
        }
    }

    public boolean insert(int index, T item) {
        requireNonNull(item);
        synchronized (stateLock) {
            checkInsertIndex(index);
            int stripe = stripeFor(item.hashCode());
            synchronized (stripes[stripe]) {
                if (findEntry(item) != null) {
                    return false;
                }
                Node<T> node = new Node<T>(item);
                linkBefore(nodeAt(index), node);
                insertEntry(node);
                return true;
            }
        }
    }

    public T get(int index) {
        synchronized (stateLock) {
            return nodeAtChecked(index).item;
        }
    }

    public T set(int index, T item) {
        requireNonNull(item);
        synchronized (stateLock) {
            Node<T> node = nodeAtChecked(index);
            T previous = node.item;

            int oldStripe = stripeFor(previous.hashCode());
            int newStripe = stripeFor(item.hashCode());

            if (oldStripe == newStripe) {
                synchronized (stripes[oldStripe]) {
                    return setNodeItem(node, item, previous);
                }
            }

            int first = oldStripe < newStripe ? oldStripe : newStripe;
            int second = oldStripe < newStripe ? newStripe : oldStripe;
            synchronized (stripes[first]) {
                synchronized (stripes[second]) {
                    return setNodeItem(node, item, previous);
                }
            }
        }
    }

    private T setNodeItem(Node<T> node, T item, T previous) {
        Entry<T> existing = findEntry(item);
        if (existing != null && existing.node != node) {
            throw new IllegalArgumentException("An equal item is already present");
        }
        removeEntryForNode(node);
        node.item = item;
        insertEntry(node);
        return previous;
    }

    public T removeAt(int index) {
        synchronized (stateLock) {
            Node<T> node = nodeAtChecked(index);
            int stripe = stripeFor(node.item.hashCode());
            synchronized (stripes[stripe]) {
                T result = node.item;
                removeEntryForNode(node);
                unlink(node);
                return result;
            }
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);
        synchronized (stateLock) {
            int stripe = stripeFor(item.hashCode());
            synchronized (stripes[stripe]) {
                Entry<T> entry = findEntry(item);
                if (entry == null) {
                    return false;
                }
                unlink(entry.node);
                removeEntryForNode(entry.node);
                return true;
            }
        }
    }

    public T removeFirst() {
        synchronized (stateLock) {
            if (head == null) {
                throw new IllegalStateException("The list is empty");
            }
            Node<T> node = head;
            int stripe = stripeFor(node.item.hashCode());
            synchronized (stripes[stripe]) {
                T result = node.item;
                removeEntryForNode(node);
                unlink(node);
                return result;
            }
        }
    }

    public T removeLast() {
        synchronized (stateLock) {
            if (tail == null) {
                throw new IllegalStateException("The list is empty");
            }
            Node<T> node = tail;
            int stripe = stripeFor(node.item.hashCode());
            synchronized (stripes[stripe]) {
                T result = node.item;
                removeEntryForNode(node);
                unlink(node);
                return result;
            }
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        int stripe = stripeFor(item.hashCode());
        synchronized (stripes[stripe]) {
            return findEntry(item) != null;
        }
    }

    public int size() {
        synchronized (stateLock) {
            return size;
        }
    }

    public Object[] snapshot() {
        synchronized (stateLock) {
            Object[] result = new Object[size];
            Node<T> node = head;
            for (int i = 0; i < result.length; i++) {
                result[i] = node.item;
                node = node.next;
            }
            return result;
        }
    }

    private void linkBefore(Node<T> successor, Node<T> node) {
        if (successor == null) {
            node.prev = tail;
            node.next = null;
            if (tail == null) {
                head = node;
            } else {
                tail.next = node;
            }
            tail = node;
        } else {
            node.next = successor;
            node.prev = successor.prev;
            if (successor.prev == null) {
                head = node;
            } else {
                successor.prev.next = node;
            }
            successor.prev = node;
        }
        size++;
    }

    private void unlink(Node<T> node) {
        if (node.prev == null) {
            head = node.next;
        } else {
            node.prev.next = node.next;
        }
        if (node.next == null) {
            tail = node.prev;
        } else {
            node.next.prev = node.prev;
        }
        node.prev = null;
        node.next = null;
        size--;
    }

    private Node<T> nodeAtChecked(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", size: " + size);
        }
        return nodeAt(index);
    }

    private Node<T> nodeAt(int index) {
        if (index < size / 2) {
            Node<T> node = head;
            for (int i = 0; i < index; i++) {
                node = node.next;
            }
            return node;
        }
        Node<T> node = tail;
        for (int i = size - 1; i > index; i--) {
            node = node.prev;
        }
        return node;
    }

    private void checkInsertIndex(int index) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", size: " + size);
        }
    }

    private Entry<T> findEntry(T item) {
        int bucket = bucketFor(item.hashCode(), buckets.length);
        for (Entry<T> entry = buckets[bucket]; entry != null; entry = entry.next) {
            if (entry.node.item.equals(item)) {
                return entry;
            }
        }
        return null;
    }

    private void insertEntry(Node<T> node) {
        int bucket = bucketFor(node.item.hashCode(), buckets.length);
        buckets[bucket] = new Entry<T>(node, buckets[bucket]);
        if (size > buckets.length * 3 / 4) {
            resizeWithAllStripesLocked(0);
        }
    }

    private void removeEntryForNode(Node<T> node) {
        int bucket = bucketFor(node.item.hashCode(), buckets.length);
        Entry<T> current = buckets[bucket];
        Entry<T> previous = null;
        while (current != null) {
            if (current.node == node) {
                if (previous == null) {
                    buckets[bucket] = current.next;
                } else {
                    previous.next = current.next;
                }
                return;
            }
            previous = current;
            current = current.next;
        }
    }

    private void resizeWithAllStripesLocked(int stripe) {
        if (stripe < STRIPE_COUNT) {
            synchronized (stripes[stripe]) {
                resizeWithAllStripesLocked(stripe + 1);
            }
            return;
        }

        if (size <= buckets.length * 3 / 4) {
            return;
        }

        @SuppressWarnings("unchecked")
        Entry<T>[] newBuckets = (Entry<T>[]) new Entry[buckets.length * 2];
        for (Node<T> node = head; node != null; node = node.next) {
            int bucket = bucketFor(node.item.hashCode(), newBuckets.length);
            newBuckets[bucket] = new Entry<T>(node, newBuckets[bucket]);
        }
        buckets = newBuckets;
    }

    private static int bucketFor(int hash, int capacity) {
        int h = hash ^ (hash >>> 16);
        return h & (capacity - 1);
    }

    private static int stripeFor(int hash) {
        int h = hash ^ (hash >>> 16);
        return h & (STRIPE_COUNT - 1);
    }

    private static void requireNonNull(Object item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }
}

@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 64;

    private final Object stateLock = new Object();
    private final Segment<T>[] segments;

    private Node<T> first;
    private Node<T> last;
    private int size;

    private static final class Node<E> {
        E item;
        Node<E> previous;
        Node<E> next;

        Node(E item) {
            this.item = item;
        }
    }

    private static final class Entry<E> {
        final int hash;
        final Node<E> node;
        Entry<E> next;

        Entry(int hash, Node<E> node, Entry<E> next) {
            this.hash = hash;
            this.node = node;
            this.next = next;
        }
    }

    private static final class Segment<E> {
        Entry<E>[] buckets;
        int entryCount;

        @SuppressWarnings("unchecked")
        Segment() {
            buckets = (Entry<E>[]) new Entry[4];
        }
    }

    @SuppressWarnings("unchecked")
    public HashedLinkedList() {
        segments = (Segment<T>[]) new Segment[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            segments[i] = new Segment<T>();
        }
    }

    public boolean add(T item) {
        requireNonNull(item);
        int hash = item.hashCode();

        synchronized (stateLock) {
            int stripe = stripeFor(hash);
            synchronized (segments[stripe]) {
                if (findEntry(hash, stripe, item) != null) {
                    return false;
                }
                insertNewNode(size, item, hash, stripe);
                return true;
            }
        }
    }

    public boolean addFirst(T item) {
        requireNonNull(item);
        int hash = item.hashCode();

        synchronized (stateLock) {
            int stripe = stripeFor(hash);
            synchronized (segments[stripe]) {
                if (findEntry(hash, stripe, item) != null) {
                    return false;
                }
                insertNewNode(0, item, hash, stripe);
                return true;
            }
        }
    }

    public boolean insert(int index, T item) {
        requireNonNull(item);
        int hash = item.hashCode();

        synchronized (stateLock) {
            checkPositionIndex(index);
            int stripe = stripeFor(hash);
            synchronized (segments[stripe]) {
                if (findEntry(hash, stripe, item) != null) {
                    return false;
                }
                insertNewNode(index, item, hash, stripe);
                return true;
            }
        }
    }

    public T get(int index) {
        synchronized (stateLock) {
            checkElementIndex(index);
            return nodeAt(index).item;
        }
    }

    public T set(int index, T item) {
        requireNonNull(item);
        int newHash = item.hashCode();

        synchronized (stateLock) {
            checkElementIndex(index);
            Node<T> node = nodeAt(index);
            T previousItem = node.item;
            int oldHash = previousItem.hashCode();
            int oldStripe = stripeFor(oldHash);
            int newStripe = stripeFor(newHash);

            if (oldStripe == newStripe) {
                synchronized (segments[oldStripe]) {
                    return setWithStripes(node, previousItem, oldHash,
                                          item, newHash, oldStripe, newStripe);
                }
            }

            int lower = oldStripe < newStripe ? oldStripe : newStripe;
            int upper = oldStripe < newStripe ? newStripe : oldStripe;
            synchronized (segments[lower]) {
                synchronized (segments[upper]) {
                    return setWithStripes(node, previousItem, oldHash,
                                          item, newHash, oldStripe, newStripe);
                }
            }
        }
    }

    public T removeAt(int index) {
        synchronized (stateLock) {
            checkElementIndex(index);
            Node<T> node = nodeAt(index);
            int hash = node.item.hashCode();
            int stripe = stripeFor(hash);

            synchronized (segments[stripe]) {
                removeEntryForNode(hash, stripe, node);
                unlinkNode(node);
                return node.item;
            }
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);
        int hash = item.hashCode();
        int stripe = stripeFor(hash);

        synchronized (stateLock) {
            synchronized (segments[stripe]) {
                Entry<T> entry = findEntry(hash, stripe, item);
                if (entry == null) {
                    return false;
                }
                removeEntryForNode(hash, stripe, entry.node);
                unlinkNode(entry.node);
                return true;
            }
        }
    }

    public T removeFirst() {
        synchronized (stateLock) {
            if (first == null) {
                throw new IllegalStateException("List is empty");
            }
            Node<T> node = first;
            int hash = node.item.hashCode();
            int stripe = stripeFor(hash);

            synchronized (segments[stripe]) {
                removeEntryForNode(hash, stripe, node);
                unlinkNode(node);
                return node.item;
            }
        }
    }

    public T removeLast() {
        synchronized (stateLock) {
            if (last == null) {
                throw new IllegalStateException("List is empty");
            }
            Node<T> node = last;
            int hash = node.item.hashCode();
            int stripe = stripeFor(hash);

            synchronized (segments[stripe]) {
                removeEntryForNode(hash, stripe, node);
                unlinkNode(node);
                return node.item;
            }
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        int hash = item.hashCode();
        int stripe = stripeFor(hash);

        synchronized (segments[stripe]) {
            return findEntry(hash, stripe, item) != null;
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
            Node<T> node = first;
            for (int i = 0; i < result.length; i++) {
                result[i] = node.item;
                node = node.next;
            }
            return result;
        }
    }

    private T setWithStripes(Node<T> node, T previousItem, int oldHash,
                             T item, int newHash, int oldStripe, int newStripe) {
        Entry<T> matching = findEntry(newHash, newStripe, item);
        if (matching != null && matching.node != node) {
            throw new IllegalArgumentException("An equal item is already present");
        }

        if (previousItem.equals(item)) {
            node.item = item;
            return previousItem;
        }

        removeEntryForNode(oldHash, oldStripe, node);
        node.item = item;
        addEntry(newHash, newStripe, node);
        return previousItem;
    }

    private void insertNewNode(int index, T item, int hash, int stripe) {
        Node<T> node = new Node<T>(item);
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
        addEntry(hash, stripe, node);
    }

    private void unlinkNode(Node<T> node) {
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
        size--;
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

    private Entry<T> findEntry(int hash, int stripe, T item) {
        Segment<T> segment = segments[stripe];
        Entry<T> entry = segment.buckets[bucketIndex(hash, segment.buckets.length)];
        while (entry != null) {
            if (entry.hash == hash && entry.node.item.equals(item)) {
                return entry;
            }
            entry = entry.next;
        }
        return null;
    }

    private void addEntry(int hash, int stripe, Node<T> node) {
        Segment<T> segment = segments[stripe];
        int bucket = bucketIndex(hash, segment.buckets.length);
        segment.buckets[bucket] =
            new Entry<T>(hash, node, segment.buckets[bucket]);
        segment.entryCount++;

        if (segment.entryCount > segment.buckets.length * 3 / 4) {
            growSegment(segment);
        }
    }

    private void removeEntryForNode(int hash, int stripe, Node<T> node) {
        Segment<T> segment = segments[stripe];
        int bucket = bucketIndex(hash, segment.buckets.length);
        Entry<T> current = segment.buckets[bucket];
        Entry<T> previous = null;

        while (current != null) {
            if (current.node == node) {
                if (previous == null) {
                    segment.buckets[bucket] = current.next;
                } else {
                    previous.next = current.next;
                }
                current.next = null;
                segment.entryCount--;
                return;
            }
            previous = current;
            current = current.next;
        }
    }

    @SuppressWarnings("unchecked")
    private void growSegment(Segment<T> segment) {
        Entry<T>[] oldBuckets = segment.buckets;
        if (oldBuckets.length >= (1 << 29)) {
            return;
        }

        Entry<T>[] newBuckets = (Entry<T>[]) new Entry[oldBuckets.length << 1];
        for (int i = 0; i < oldBuckets.length; i++) {
            Entry<T> entry = oldBuckets[i];
            while (entry != null) {
                Entry<T> next = entry.next;
                int bucket = bucketIndex(entry.hash, newBuckets.length);
                entry.next = newBuckets[bucket];
                newBuckets[bucket] = entry;
                entry = next;
            }
        }
        segment.buckets = newBuckets;
    }

    private static int stripeFor(int hash) {
        return spread(hash) & (STRIPE_COUNT - 1);
    }

    private static int bucketIndex(int hash, int capacity) {
        return spread(hash) & (capacity - 1);
    }

    private static int spread(int hash) {
        hash ^= (hash >>> 16);
        hash *= 0x7feb352d;
        hash ^= (hash >>> 15);
        hash *= 0x846ca68b;
        hash ^= (hash >>> 16);
        return hash;
    }

    private static void requireNonNull(Object item) {
        if (item == null) {
            throw new NullPointerException("Null items are not allowed");
        }
    }
}

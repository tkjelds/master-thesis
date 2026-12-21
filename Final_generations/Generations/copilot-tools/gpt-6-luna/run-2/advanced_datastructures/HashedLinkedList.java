@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}

    private static final int INITIAL_CAPACITY = 16;

    private static final class Node {
        Object item;
        int hash;
        Node previous;
        Node next;

        Node(Object item, int hash) {
            this.item = item;
            this.hash = hash;
        }
    }

    private static final class Entry {
        Object item;
        int hash;
        Node node;
        Entry next;

        Entry(Object item, int hash, Node node, Entry next) {
            this.item = item;
            this.hash = hash;
            this.node = node;
            this.next = next;
        }
    }

    private static final class Bucket {
        Entry head;
    }

    private static final class Table {
        final Bucket[] buckets;
        final int threshold;
        int count;

        Table(int capacity) {
            buckets = new Bucket[capacity];
            for (int i = 0; i < capacity; i++) {
                buckets[i] = new Bucket();
            }
            threshold = capacity - capacity / 4;
        }
    }

    private final Object listLock = new Object();
    private volatile Table table = new Table(INITIAL_CAPACITY);
    private Node first;
    private Node last;
    private volatile int size;

    public boolean add(T item) {
        requireItem(item);
        int hash = item.hashCode();

        synchronized (listLock) {
            Table current = table;
            int index = bucketIndex(hash, current.buckets.length);
            synchronized (current.buckets[index]) {
                if (findEntry(current.buckets[index], item) != null) {
                    return false;
                }

                Node node = new Node(item, hash);
                linkAt(size, node);
                current.buckets[index].head =
                    new Entry(item, hash, node, current.buckets[index].head);
                current.count++;
                size++;
            }

            resizeIfNeeded(current);
            return true;
        }
    }

    public boolean addFirst(T item) {
        requireItem(item);
        int hash = item.hashCode();

        synchronized (listLock) {
            Table current = table;
            int index = bucketIndex(hash, current.buckets.length);
            synchronized (current.buckets[index]) {
                if (findEntry(current.buckets[index], item) != null) {
                    return false;
                }

                Node node = new Node(item, hash);
                linkAt(0, node);
                current.buckets[index].head =
                    new Entry(item, hash, node, current.buckets[index].head);
                current.count++;
                size++;
            }

            resizeIfNeeded(current);
            return true;
        }
    }

    public boolean insert(int index, T item) {
        requireItem(item);
        int hash = item.hashCode();

        synchronized (listLock) {
            checkPositionIndex(index);
            Table current = table;
            int bucket = bucketIndex(hash, current.buckets.length);
            synchronized (current.buckets[bucket]) {
                if (findEntry(current.buckets[bucket], item) != null) {
                    return false;
                }

                Node node = new Node(item, hash);
                linkAt(index, node);
                current.buckets[bucket].head =
                    new Entry(item, hash, node, current.buckets[bucket].head);
                current.count++;
                size++;
            }

            resizeIfNeeded(current);
            return true;
        }
    }

    public T get(int index) {
        synchronized (listLock) {
            checkElementIndex(index);
            return valueOf(nodeAt(index).item);
        }
    }

    public T set(int index, T item) {
        requireItem(item);
        int newHash = item.hashCode();

        synchronized (listLock) {
            checkElementIndex(index);
            Node node = nodeAt(index);
            Table current = table;
            int oldBucket = bucketIndex(node.hash, current.buckets.length);
            int newBucket = bucketIndex(newHash, current.buckets.length);

            if (oldBucket == newBucket) {
                synchronized (current.buckets[oldBucket]) {
                    return replaceItem(current, node, item, newHash, oldBucket);
                }
            }

            int firstBucket = oldBucket < newBucket ? oldBucket : newBucket;
            int secondBucket = oldBucket < newBucket ? newBucket : oldBucket;
            synchronized (current.buckets[firstBucket]) {
                synchronized (current.buckets[secondBucket]) {
                    return replaceItem(current, node, item, newHash, newBucket);
                }
            }
        }
    }

    public T removeAt(int index) {
        synchronized (listLock) {
            checkElementIndex(index);
            Node node = nodeAt(index);
            Table current = table;
            int bucket = bucketIndex(node.hash, current.buckets.length);
            synchronized (current.buckets[bucket]) {
                T removed = valueOf(node.item);
                unlink(node);
                removeEntryForNode(current.buckets[bucket], node);
                current.count--;
                size--;
                return removed;
            }
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        int hash = item.hashCode();

        synchronized (listLock) {
            Table current = table;
            int bucket = bucketIndex(hash, current.buckets.length);
            synchronized (current.buckets[bucket]) {
                Entry entry = findEntry(current.buckets[bucket], item);
                if (entry == null) {
                    return false;
                }

                unlink(entry.node);
                removeEntryForNode(current.buckets[bucket], entry.node);
                current.count--;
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
            return removeEndpoint(first);
        }
    }

    public T removeLast() {
        synchronized (listLock) {
            if (last == null) {
                throw new IllegalStateException("List is empty");
            }
            return removeEndpoint(last);
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        int hash = item.hashCode();

        while (true) {
            Table current = table;
            int bucket = bucketIndex(hash, current.buckets.length);
            synchronized (current.buckets[bucket]) {
                if (current != table) {
                    continue;
                }
                return findEntry(current.buckets[bucket], item) != null;
            }
        }
    }

    public int size() {
        return size;
    }

    public Object[] snapshot() {
        synchronized (listLock) {
            Object[] result = new Object[size];
            Node node = first;
            for (int i = 0; i < result.length; i++) {
                result[i] = node.item;
                node = node.next;
            }
            return result;
        }
    }

    private T removeEndpoint(Node node) {
        Table current = table;
        int bucket = bucketIndex(node.hash, current.buckets.length);
        synchronized (current.buckets[bucket]) {
            T removed = valueOf(node.item);
            unlink(node);
            removeEntryForNode(current.buckets[bucket], node);
            current.count--;
            size--;
            return removed;
        }
    }

    private T replaceItem(Table current, Node node, T item, int newHash, int newBucket) {
        Bucket destination = current.buckets[newBucket];
        for (Entry entry = destination.head; entry != null; entry = entry.next) {
            if (entry.node != node && entry.item.equals(item)) {
                throw new IllegalArgumentException("An equal item is already present");
            }
        }

        T previous = valueOf(node.item);
        int oldBucket = bucketIndex(node.hash, current.buckets.length);
        if (oldBucket == newBucket) {
            Entry entry = findEntryForNode(current.buckets[oldBucket], node);
            entry.item = item;
            entry.hash = newHash;
        } else {
            removeEntryForNode(current.buckets[oldBucket], node);
            current.buckets[newBucket].head =
                new Entry(item, newHash, node, current.buckets[newBucket].head);
        }

        node.item = item;
        node.hash = newHash;
        return previous;
    }

    private void linkAt(int index, Node node) {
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

        Node successor = nodeAt(index);
        Node predecessor = successor.previous;
        node.previous = predecessor;
        node.next = successor;
        successor.previous = node;
        if (predecessor == null) {
            first = node;
        } else {
            predecessor.next = node;
        }
    }

    private void unlink(Node node) {
        Node predecessor = node.previous;
        Node successor = node.next;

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

    private Node nodeAt(int index) {
        if (index < size / 2) {
            Node node = first;
            for (int i = 0; i < index; i++) {
                node = node.next;
            }
            return node;
        }

        Node node = last;
        for (int i = size - 1; i > index; i--) {
            node = node.previous;
        }
        return node;
    }

    private void resizeIfNeeded(Table current) {
        if (current.count <= current.threshold || current.buckets.length >= (1 << 30)) {
            return;
        }

        Table replacement = new Table(current.buckets.length << 1);
        for (Bucket bucket : current.buckets) {
            for (Entry entry = bucket.head; entry != null; entry = entry.next) {
                int index = bucketIndex(entry.hash, replacement.buckets.length);
                replacement.buckets[index].head =
                    new Entry(entry.item, entry.hash, entry.node, replacement.buckets[index].head);
                replacement.count++;
            }
        }
        table = replacement;
    }

    private static Entry findEntry(Bucket bucket, Object item) {
        for (Entry entry = bucket.head; entry != null; entry = entry.next) {
            if (entry.item.equals(item)) {
                return entry;
            }
        }
        return null;
    }

    private static Entry findEntryForNode(Bucket bucket, Node node) {
        for (Entry entry = bucket.head; entry != null; entry = entry.next) {
            if (entry.node == node) {
                return entry;
            }
        }
        throw new IllegalStateException("List node is missing from the hash table");
    }

    private static void removeEntryForNode(Bucket bucket, Node node) {
        Entry previous = null;
        Entry entry = bucket.head;
        while (entry != null) {
            if (entry.node == node) {
                if (previous == null) {
                    bucket.head = entry.next;
                } else {
                    previous.next = entry.next;
                }
                entry.next = null;
                return;
            }
            previous = entry;
            entry = entry.next;
        }
        throw new IllegalStateException("List node is missing from the hash table");
    }

    private static int bucketIndex(int hash, int capacity) {
        int spread = hash ^ (hash >>> 16);
        return spread & (capacity - 1);
    }

    private void checkElementIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", size: " + size);
        }
    }

    private void checkPositionIndex(int index) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", size: " + size);
        }
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException("Null items are not supported");
        }
    }

    @SuppressWarnings("unchecked")
    private T valueOf(Object item) {
        return (T) item;
    }
}

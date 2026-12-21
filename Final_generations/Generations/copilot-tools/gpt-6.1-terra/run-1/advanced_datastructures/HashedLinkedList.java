@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}

    private static final int SEGMENT_COUNT = 16;

    private static final class Node {
        Object item;
        int hash;
        Node previous;
        Node next;
        Node hashNext;

        Node(Object item, int hash) {
            this.item = item;
            this.hash = hash;
        }
    }

    private static final class Segment {
        Node[] buckets = new Node[16];
        int count;

        Node find(Object item, int hash) {
            Node node = buckets[bucketIndex(hash, buckets.length)];
            while (node != null) {
                if (node.hash == hash && item.equals(node.item)) {
                    return node;
                }
                node = node.hashNext;
            }
            return null;
        }

        void ensureCapacityForInsert() {
            if (count < buckets.length - buckets.length / 4
                    || buckets.length == (1 << 30)) {
                return;
            }

            Node[] newBuckets = new Node[buckets.length * 2];
            for (int i = 0; i < buckets.length; i++) {
                Node node = buckets[i];
                while (node != null) {
                    Node next = node.hashNext;
                    int index = bucketIndex(node.hash, newBuckets.length);
                    node.hashNext = newBuckets[index];
                    newBuckets[index] = node;
                    node = next;
                }
            }
            buckets = newBuckets;
        }

        void add(Node node) {
            int index = bucketIndex(node.hash, buckets.length);
            node.hashNext = buckets[index];
            buckets[index] = node;
            count++;
        }

        void remove(Node node) {
            int index = bucketIndex(node.hash, buckets.length);
            Node current = buckets[index];
            Node previous = null;
            while (current != node) {
                previous = current;
                current = current.hashNext;
            }
            if (previous == null) {
                buckets[index] = node.hashNext;
            } else {
                previous.hashNext = node.hashNext;
            }
            node.hashNext = null;
            count--;
        }
    }

    private final Object listLock = new Object();
    private final Segment[] segments = new Segment[SEGMENT_COUNT];
    private Node first;
    private Node last;
    private volatile int count;

    public HashedLinkedList() {
        for (int i = 0; i < segments.length; i++) {
            segments[i] = new Segment();
        }
    }

    private static int hash(Object item) {
        int value = item.hashCode();
        return value ^ (value >>> 16);
    }

    private static int segmentIndex(int hash) {
        return hash & (SEGMENT_COUNT - 1);
    }

    private static int bucketIndex(int hash, int length) {
        return (hash >>> 4) & (length - 1);
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException();
        }
    }

    private void checkElementIndex(int index) {
        if (index < 0 || index >= count) {
            throw new IndexOutOfBoundsException();
        }
    }

    private Node nodeAt(int index) {
        if (index < count / 2) {
            Node node = first;
            for (int i = 0; i < index; i++) {
                node = node.next;
            }
            return node;
        }

        Node node = last;
        for (int i = count - 1; i > index; i--) {
            node = node.previous;
        }
        return node;
    }

    @SuppressWarnings("unchecked")
    private T valueOf(Node node) {
        return (T) node.item;
    }

    private boolean insertLocked(int index, T item, int itemHash) {
        Segment segment = segments[segmentIndex(itemHash)];
        synchronized (segment) {
            if (segment.find(item, itemHash) != null) {
                return false;
            }
            if (count == Integer.MAX_VALUE) {
                throw new IllegalStateException("List is too large");
            }

            Node successor = index == count ? null : nodeAt(index);
            Node predecessor = successor == null ? last : successor.previous;
            Node node = new Node(item, itemHash);
            segment.ensureCapacityForInsert();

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
            segment.add(node);
            count++;
            return true;
        }
    }

    public boolean add(T item) {
        requireItem(item);
        int itemHash = hash(item);
        synchronized (listLock) {
            return insertLocked(count, item, itemHash);
        }
    }

    public boolean addFirst(T item) {
        requireItem(item);
        int itemHash = hash(item);
        synchronized (listLock) {
            return insertLocked(0, item, itemHash);
        }
    }

    public boolean insert(int index, T item) {
        requireItem(item);
        synchronized (listLock) {
            if (index < 0 || index > count) {
                throw new IndexOutOfBoundsException();
            }
            return insertLocked(index, item, hash(item));
        }
    }

    public T get(int index) {
        synchronized (listLock) {
            checkElementIndex(index);
            return valueOf(nodeAt(index));
        }
    }

    private T replaceLocked(Node node, T item, int itemHash,
                            Segment oldSegment, Segment newSegment) {
        Node existing = newSegment.find(item, itemHash);
        if (existing != null && existing != node) {
            throw new IllegalArgumentException("Duplicate item");
        }

        T previous = valueOf(node);
        if (oldSegment != newSegment) {
            newSegment.ensureCapacityForInsert();
        }
        oldSegment.remove(node);
        node.item = item;
        node.hash = itemHash;
        newSegment.add(node);
        return previous;
    }

    public T set(int index, T item) {
        requireItem(item);
        synchronized (listLock) {
            checkElementIndex(index);
            Node node = nodeAt(index);
            int itemHash = hash(item);
            int oldIndex = segmentIndex(node.hash);
            int newIndex = segmentIndex(itemHash);
            Segment oldSegment = segments[oldIndex];
            Segment newSegment = segments[newIndex];

            if (oldIndex == newIndex) {
                synchronized (oldSegment) {
                    return replaceLocked(node, item, itemHash, oldSegment, newSegment);
                }
            }

            Segment lower = segments[oldIndex < newIndex ? oldIndex : newIndex];
            Segment higher = segments[oldIndex < newIndex ? newIndex : oldIndex];
            synchronized (lower) {
                synchronized (higher) {
                    return replaceLocked(node, item, itemHash, oldSegment, newSegment);
                }
            }
        }
    }

    private void unlinkLocked(Node node, Segment segment) {
        segment.remove(node);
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
        count--;
    }

    private T removeNodeLocked(Node node) {
        Segment segment = segments[segmentIndex(node.hash)];
        synchronized (segment) {
            T item = valueOf(node);
            unlinkLocked(node, segment);
            return item;
        }
    }

    public T removeAt(int index) {
        synchronized (listLock) {
            checkElementIndex(index);
            return removeNodeLocked(nodeAt(index));
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        int itemHash = hash(item);
        synchronized (listLock) {
            Segment segment = segments[segmentIndex(itemHash)];
            synchronized (segment) {
                Node node = segment.find(item, itemHash);
                if (node == null) {
                    return false;
                }
                unlinkLocked(node, segment);
                return true;
            }
        }
    }

    public T removeFirst() {
        synchronized (listLock) {
            if (first == null) {
                throw new IllegalStateException("List is empty");
            }
            return removeNodeLocked(first);
        }
    }

    public T removeLast() {
        synchronized (listLock) {
            if (last == null) {
                throw new IllegalStateException("List is empty");
            }
            return removeNodeLocked(last);
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        int itemHash = hash(item);
        Segment segment = segments[segmentIndex(itemHash)];
        synchronized (segment) {
            return segment.find(item, itemHash) != null;
        }
    }

    public int size() {
        return count;
    }

    public Object[] snapshot() {
        synchronized (listLock) {
            Object[] result = new Object[count];
            Node node = first;
            for (int i = 0; i < result.length; i++) {
                result[i] = node.item;
                node = node.next;
            }
            return result;
        }
    }
}

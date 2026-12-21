@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}

    private static final int INITIAL_CAPACITY = 16;
    private static final int MAX_CAPACITY = 1 << 30;

    private static final class Node<E> {
        E item;
        final int hash;
        Node<E> prev;
        Node<E> next;
        Node<E> bucketNext;

        Node(E item, int hash) {
            this.item = item;
            this.hash = hash;
        }
    }

    /*
     * Readers may execute concurrently. Writers are exclusive and are given
     * preference over newly arriving readers. Waiting is only for access to
     * the list; endpoint removals never wait for an item to appear.
     */
    private final Object accessMonitor = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writerActive;

    private Node<T> first;
    private Node<T> last;
    private volatile int count;
    private Node<T>[] buckets;

    @SuppressWarnings("unchecked")
    public HashedLinkedList() {
        buckets = (Node<T>[]) new Node<?>[INITIAL_CAPACITY];
    }

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (accessMonitor) {
            while (writerActive || waitingWriters != 0) {
                try {
                    accessMonitor.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            readers++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseRead() {
        synchronized (accessMonitor) {
            readers--;
            if (readers == 0) {
                accessMonitor.notifyAll();
            }
        }
    }

    private void acquireWrite() {
        boolean interrupted = false;
        synchronized (accessMonitor) {
            waitingWriters++;
            try {
                while (writerActive || readers != 0) {
                    try {
                        accessMonitor.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                writerActive = true;
            } finally {
                waitingWriters--;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseWrite() {
        synchronized (accessMonitor) {
            writerActive = false;
            accessMonitor.notifyAll();
        }
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException();
        }
    }

    private static int hash(Object item) {
        int h = item.hashCode();
        return h ^ (h >>> 16);
    }

    private Node<T> find(Object item, int hash) {
        int bucket = hash & (buckets.length - 1);
        for (Node<T> node = buckets[bucket]; node != null; node = node.bucketNext) {
            if (node.hash == hash && node.item.equals(item)) {
                return node;
            }
        }
        return null;
    }

    private void checkElementIndex(int index) {
        if (index < 0 || index >= count) {
            throw new IndexOutOfBoundsException();
        }
    }

    private void checkInsertionIndex(int index) {
        if (index < 0 || index > count) {
            throw new IndexOutOfBoundsException();
        }
    }

    private Node<T> nodeAt(int index) {
        if (index < count / 2) {
            Node<T> node = first;
            for (int i = 0; i < index; i++) {
                node = node.next;
            }
            return node;
        } else {
            Node<T> node = last;
            for (int i = count - 1; i > index; i--) {
                node = node.prev;
            }
            return node;
        }
    }

    @SuppressWarnings("unchecked")
    private void growIfNeeded() {
        int capacity = buckets.length;
        if (capacity == MAX_CAPACITY || count < capacity - capacity / 4) {
            return;
        }

        Node<T>[] expanded = (Node<T>[]) new Node<?>[capacity * 2];
        for (int i = 0; i < capacity; i++) {
            Node<T> node = buckets[i];
            while (node != null) {
                Node<T> next = node.bucketNext;
                int bucket = node.hash & (expanded.length - 1);
                node.bucketNext = expanded[bucket];
                expanded[bucket] = node;
                node = next;
            }
        }
        buckets = expanded;
    }

    /* Inserts immediately before successor, or at the end if it is null. */
    private void insertNew(T item, int hash, Node<T> successor) {
        if (count == Integer.MAX_VALUE) {
            throw new OutOfMemoryError("List is too large");
        }

        Node<T> node = new Node<T>(item, hash);
        growIfNeeded();

        int bucket = hash & (buckets.length - 1);
        node.bucketNext = buckets[bucket];
        buckets[bucket] = node;

        Node<T> predecessor = successor == null ? last : successor.prev;
        node.prev = predecessor;
        node.next = successor;
        if (predecessor == null) {
            first = node;
        } else {
            predecessor.next = node;
        }
        if (successor == null) {
            last = node;
        } else {
            successor.prev = node;
        }
        count++;
    }

    private void unlinkBucket(Node<T> target) {
        int bucket = target.hash & (buckets.length - 1);
        Node<T> previous = null;
        Node<T> node = buckets[bucket];
        while (node != target) {
            previous = node;
            node = node.bucketNext;
        }
        if (previous == null) {
            buckets[bucket] = node.bucketNext;
        } else {
            previous.bucketNext = node.bucketNext;
        }
        node.bucketNext = null;
    }

    private T unlink(Node<T> node) {
        unlinkBucket(node);

        if (node.prev == null) {
            first = node.next;
        } else {
            node.prev.next = node.next;
        }
        if (node.next == null) {
            last = node.prev;
        } else {
            node.next.prev = node.prev;
        }

        node.prev = null;
        node.next = null;
        count--;
        return node.item;
    }

    public boolean add(T item) {
        requireItem(item);
        acquireWrite();
        try {
            int h = hash(item);
            if (find(item, h) != null) {
                return false;
            }
            insertNew(item, h, null);
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean addFirst(T item) {
        requireItem(item);
        acquireWrite();
        try {
            int h = hash(item);
            if (find(item, h) != null) {
                return false;
            }
            insertNew(item, h, first);
            return true;
        } finally {
            releaseWrite();
        }
    }

    public boolean insert(int index, T item) {
        requireItem(item);
        acquireWrite();
        try {
            checkInsertionIndex(index);
            int h = hash(item);
            if (find(item, h) != null) {
                return false;
            }
            Node<T> successor = index == count ? null : nodeAt(index);
            insertNew(item, h, successor);
            return true;
        } finally {
            releaseWrite();
        }
    }

    public T get(int index) {
        acquireRead();
        try {
            checkElementIndex(index);
            return nodeAt(index).item;
        } finally {
            releaseRead();
        }
    }

    public T set(int index, T item) {
        requireItem(item);
        acquireWrite();
        try {
            checkElementIndex(index);
            Node<T> oldNode = nodeAt(index);
            int h = hash(item);
            Node<T> existing = find(item, h);
            if (existing != null && existing != oldNode) {
                throw new IllegalArgumentException("Duplicate item");
            }

            T previous = oldNode.item;
            if (h == oldNode.hash) {
                oldNode.item = item;
            } else {
                /*
                 * Allocate before modifying either index or list. This also
                 * handles replacement by an item with a different hash.
                 */
                Node<T> replacement = new Node<T>(item, h);
                unlinkBucket(oldNode);

                replacement.prev = oldNode.prev;
                replacement.next = oldNode.next;
                if (replacement.prev == null) {
                    first = replacement;
                } else {
                    replacement.prev.next = replacement;
                }
                if (replacement.next == null) {
                    last = replacement;
                } else {
                    replacement.next.prev = replacement;
                }

                int bucket = h & (buckets.length - 1);
                replacement.bucketNext = buckets[bucket];
                buckets[bucket] = replacement;
                oldNode.prev = null;
                oldNode.next = null;
            }
            return previous;
        } finally {
            releaseWrite();
        }
    }

    public T removeAt(int index) {
        acquireWrite();
        try {
            checkElementIndex(index);
            return unlink(nodeAt(index));
        } finally {
            releaseWrite();
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        acquireWrite();
        try {
            Node<T> node = find(item, hash(item));
            if (node == null) {
                return false;
            }
            unlink(node);
            return true;
        } finally {
            releaseWrite();
        }
    }

    public T removeFirst() {
        acquireWrite();
        try {
            if (first == null) {
                throw new IllegalStateException("List is empty");
            }
            return unlink(first);
        } finally {
            releaseWrite();
        }
    }

    public T removeLast() {
        acquireWrite();
        try {
            if (last == null) {
                throw new IllegalStateException("List is empty");
            }
            return unlink(last);
        } finally {
            releaseWrite();
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        acquireRead();
        try {
            return find(item, hash(item)) != null;
        } finally {
            releaseRead();
        }
    }

    public int size() {
        return count;
    }

    public Object[] snapshot() {
        acquireRead();
        try {
            Object[] result = new Object[count];
            Node<T> node = first;
            for (int i = 0; i < result.length; i++) {
                result[i] = node.item;
                node = node.next;
            }
            return result;
        } finally {
            releaseRead();
        }
    }
}

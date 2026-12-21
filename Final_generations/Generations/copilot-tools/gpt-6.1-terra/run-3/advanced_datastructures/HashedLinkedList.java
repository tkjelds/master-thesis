@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}

    private static final int INITIAL_CAPACITY = 16;
    private static final int MAX_CAPACITY = 1 << 30;

    private static final class Node<E> {
        E item;
        int hash;
        Node<E> previous;
        Node<E> next;
        Node<E> bucketNext;

        Node(E item, int hash) {
            this.item = item;
            this.hash = hash;
        }
    }

    private final Object monitor = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writer;

    private Node<T>[] buckets = newTable(INITIAL_CAPACITY);
    private int threshold = INITIAL_CAPACITY - (INITIAL_CAPACITY >>> 2);
    private Node<T> first;
    private Node<T> last;
    private int count;

    @SuppressWarnings("unchecked")
    private static <E> Node<E>[] newTable(int capacity) {
        return (Node<E>[]) new Node<?>[capacity];
    }

    /*
     * Readers may run concurrently. Writers have exclusive access and are
     * favored over new readers. Waiting is uninterruptible, but interruption
     * status is restored before the operation proceeds.
     */
    private void beginRead() {
        boolean interrupted = false;
        synchronized (monitor) {
            while (writer || waitingWriters != 0) {
                try {
                    monitor.wait();
                } catch (InterruptedException ex) {
                    interrupted = true;
                }
            }
            readers++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void endRead() {
        synchronized (monitor) {
            readers--;
            if (readers == 0) {
                monitor.notifyAll();
            }
        }
    }

    private void beginWrite() {
        boolean interrupted = false;
        synchronized (monitor) {
            waitingWriters++;
            try {
                while (writer || readers != 0) {
                    try {
                        monitor.wait();
                    } catch (InterruptedException ex) {
                        interrupted = true;
                    }
                }
                writer = true;
            } finally {
                waitingWriters--;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void endWrite() {
        synchronized (monitor) {
            writer = false;
            monitor.notifyAll();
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
        int index = hash & (buckets.length - 1);
        for (Node<T> node = buckets[index]; node != null; node = node.bucketNext) {
            if (node.hash == hash && item.equals(node.item)) {
                return node;
            }
        }
        return null;
    }

    private void growIfNeeded() {
        if (count < threshold) {
            return;
        }
        int oldCapacity = buckets.length;
        if (oldCapacity == MAX_CAPACITY) {
            threshold = Integer.MAX_VALUE;
            return;
        }
        int newCapacity = oldCapacity << 1;
        Node<T>[] newBuckets = newTable(newCapacity);
        for (int i = 0; i < oldCapacity; i++) {
            Node<T> node = buckets[i];
            while (node != null) {
                Node<T> next = node.bucketNext;
                int index = node.hash & (newCapacity - 1);
                node.bucketNext = newBuckets[index];
                newBuckets[index] = node;
                node = next;
            }
        }
        buckets = newBuckets;
        threshold = newCapacity - (newCapacity >>> 2);
    }

    private void addToBucket(Node<T> node) {
        int index = node.hash & (buckets.length - 1);
        node.bucketNext = buckets[index];
        buckets[index] = node;
    }

    private void removeFromBucket(Node<T> node) {
        int index = node.hash & (buckets.length - 1);
        Node<T> previous = null;
        Node<T> current = buckets[index];
        while (current != node) {
            previous = current;
            current = current.bucketNext;
        }
        if (previous == null) {
            buckets[index] = node.bucketNext;
        } else {
            previous.bucketNext = node.bucketNext;
        }
        node.bucketNext = null;
    }

    private void linkBefore(Node<T> node, Node<T> successor) {
        if (successor == null) {
            node.previous = last;
            if (last == null) {
                first = node;
            } else {
                last.next = node;
            }
            last = node;
        } else {
            node.next = successor;
            node.previous = successor.previous;
            if (successor.previous == null) {
                first = node;
            } else {
                successor.previous.next = node;
            }
            successor.previous = node;
        }
        addToBucket(node);
        count++;
    }

    private T unlink(Node<T> node) {
        removeFromBucket(node);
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
        count--;
        node.previous = null;
        node.next = null;
        return node.item;
    }

    private void checkElementIndex(int index) {
        if (index < 0 || index >= count) {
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
        }
        Node<T> node = last;
        for (int i = count - 1; i > index; i--) {
            node = node.previous;
        }
        return node;
    }

    private boolean addAtEnd(T item, boolean atFront) {
        requireItem(item);
        beginWrite();
        try {
            int itemHash = hash(item);
            if (find(item, itemHash) != null) {
                return false;
            }
            if (count == Integer.MAX_VALUE) {
                throw new IllegalStateException("List is too large");
            }
            Node<T> node = new Node<T>(item, itemHash);
            growIfNeeded();
            linkBefore(node, atFront ? first : null);
            return true;
        } finally {
            endWrite();
        }
    }

    public boolean add(T item) {
        return addAtEnd(item, false);
    }

    public boolean addFirst(T item) {
        return addAtEnd(item, true);
    }

    public boolean insert(int index, T item) {
        requireItem(item);
        beginWrite();
        try {
            if (index < 0 || index > count) {
                throw new IndexOutOfBoundsException();
            }
            int itemHash = hash(item);
            if (find(item, itemHash) != null) {
                return false;
            }
            if (count == Integer.MAX_VALUE) {
                throw new IllegalStateException("List is too large");
            }
            Node<T> successor = index == count ? null : nodeAt(index);
            Node<T> node = new Node<T>(item, itemHash);
            growIfNeeded();
            linkBefore(node, successor);
            return true;
        } finally {
            endWrite();
        }
    }

    public T get(int index) {
        beginRead();
        try {
            checkElementIndex(index);
            return nodeAt(index).item;
        } finally {
            endRead();
        }
    }

    public T set(int index, T item) {
        requireItem(item);
        beginWrite();
        try {
            checkElementIndex(index);
            Node<T> node = nodeAt(index);
            int itemHash = hash(item);
            Node<T> existing = find(item, itemHash);
            if (existing != null && existing != node) {
                throw new IllegalArgumentException("Item already exists");
            }
            T previous = node.item;
            removeFromBucket(node);
            node.item = item;
            node.hash = itemHash;
            addToBucket(node);
            return previous;
        } finally {
            endWrite();
        }
    }

    public T removeAt(int index) {
        beginWrite();
        try {
            checkElementIndex(index);
            return unlink(nodeAt(index));
        } finally {
            endWrite();
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        beginWrite();
        try {
            Node<T> node = find(item, hash(item));
            if (node == null) {
                return false;
            }
            unlink(node);
            return true;
        } finally {
            endWrite();
        }
    }

    public T removeFirst() {
        beginWrite();
        try {
            if (first == null) {
                throw new IllegalStateException("List is empty");
            }
            return unlink(first);
        } finally {
            endWrite();
        }
    }

    public T removeLast() {
        beginWrite();
        try {
            if (last == null) {
                throw new IllegalStateException("List is empty");
            }
            return unlink(last);
        } finally {
            endWrite();
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        beginRead();
        try {
            return find(item, hash(item)) != null;
        } finally {
            endRead();
        }
    }

    public int size() {
        beginRead();
        try {
            return count;
        } finally {
            endRead();
        }
    }

    public Object[] snapshot() {
        beginRead();
        try {
            Object[] result = new Object[count];
            Node<T> node = first;
            for (int i = 0; i < result.length; i++) {
                result[i] = node.item;
                node = node.next;
            }
            return result;
        } finally {
            endRead();
        }
    }
}

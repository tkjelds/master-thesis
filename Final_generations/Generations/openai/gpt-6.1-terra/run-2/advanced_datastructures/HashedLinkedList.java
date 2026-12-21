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
        Node<E> hashNext;

        Node(E item, int hash) {
            this.item = item;
            this.hash = hash;
        }
    }

    /*
     * Readers may proceed concurrently. Writers have exclusive access, and
     * waiting writers take precedence over new readers.
     */
    private final Object gate = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writer;

    private Node<T> first;
    private Node<T> last;
    private int count;
    private Node<T>[] buckets = newBucketArray(INITIAL_CAPACITY);
    private int threshold = INITIAL_CAPACITY - INITIAL_CAPACITY / 4;

    @SuppressWarnings("unchecked")
    private static <E> Node<E>[] newBucketArray(int capacity) {
        return (Node<E>[]) new Node[capacity];
    }

    private void lockRead() {
        boolean interrupted = false;
        synchronized (gate) {
            while (writer || waitingWriters != 0) {
                try {
                    gate.wait();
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

    private void unlockRead() {
        synchronized (gate) {
            readers--;
            if (readers == 0) {
                gate.notifyAll();
            }
        }
    }

    private void lockWrite() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            try {
                while (writer || readers != 0) {
                    try {
                        gate.wait();
                    } catch (InterruptedException e) {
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

    private void unlockWrite() {
        synchronized (gate) {
            writer = false;
            gate.notifyAll();
        }
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }

    private static int hash(Object item) {
        int h = item.hashCode();
        return h ^ (h >>> 16);
    }

    private Node<T> find(Object item, int hash) {
        Node<T> node = buckets[hash & (buckets.length - 1)];
        while (node != null) {
            if (node.hash == hash && item.equals(node.item)) {
                return node;
            }
            node = node.hashNext;
        }
        return null;
    }

    private void ensureCapacityForInsert() {
        if (count < threshold || buckets.length == MAX_CAPACITY) {
            return;
        }

        Node<T>[] grown = newBucketArray(buckets.length << 1);
        for (int i = 0; i < buckets.length; i++) {
            Node<T> node = buckets[i];
            while (node != null) {
                Node<T> next = node.hashNext;
                int bucket = node.hash & (grown.length - 1);
                node.hashNext = grown[bucket];
                grown[bucket] = node;
                node = next;
            }
        }
        buckets = grown;
        threshold = grown.length == MAX_CAPACITY
                ? Integer.MAX_VALUE
                : grown.length - grown.length / 4;
    }

    private void addToHash(Node<T> node) {
        int bucket = node.hash & (buckets.length - 1);
        node.hashNext = buckets[bucket];
        buckets[bucket] = node;
    }

    private void removeFromHash(Node<T> node) {
        int bucket = node.hash & (buckets.length - 1);
        Node<T> current = buckets[bucket];
        Node<T> previous = null;
        while (current != node) {
            previous = current;
            current = current.hashNext;
        }
        if (previous == null) {
            buckets[bucket] = current.hashNext;
        } else {
            previous.hashNext = current.hashNext;
        }
        current.hashNext = null;
    }

    /* Inserts before the given node, or at the end if before is null. */
    private boolean insertBefore(T item, Node<T> before) {
        int itemHash = hash(item);
        if (find(item, itemHash) != null) {
            return false;
        }
        if (count == Integer.MAX_VALUE) {
            throw new IllegalStateException("list is too large");
        }

        Node<T> node = new Node<T>(item, itemHash);
        ensureCapacityForInsert();

        Node<T> previous = before == null ? last : before.previous;
        node.previous = previous;
        node.next = before;
        if (previous == null) {
            first = node;
        } else {
            previous.next = node;
        }
        if (before == null) {
            last = node;
        } else {
            before.previous = node;
        }
        addToHash(node);
        count++;
        return true;
    }

    private Node<T> nodeAt(int index) {
        if (index < (count >>> 1)) {
            Node<T> node = first;
            for (int i = 0; i < index; i++) {
                node = node.next;
            }
            return node;
        } else {
            Node<T> node = last;
            for (int i = count - 1; i > index; i--) {
                node = node.previous;
            }
            return node;
        }
    }

    private void checkElementIndex(int index) {
        if (index < 0 || index >= count) {
            throw new IndexOutOfBoundsException("index: " + index);
        }
    }

    private T unlink(Node<T> node) {
        removeFromHash(node);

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
        return node.item;
    }

    public boolean add(T item) {
        requireItem(item);
        lockWrite();
        try {
            return insertBefore(item, null);
        } finally {
            unlockWrite();
        }
    }

    public boolean addFirst(T item) {
        requireItem(item);
        lockWrite();
        try {
            return insertBefore(item, first);
        } finally {
            unlockWrite();
        }
    }

    public boolean insert(int index, T item) {
        requireItem(item);
        lockWrite();
        try {
            if (index < 0 || index > count) {
                throw new IndexOutOfBoundsException("index: " + index);
            }
            Node<T> before = index == count ? null : nodeAt(index);
            return insertBefore(item, before);
        } finally {
            unlockWrite();
        }
    }

    public T get(int index) {
        lockRead();
        try {
            checkElementIndex(index);
            return nodeAt(index).item;
        } finally {
            unlockRead();
        }
    }

    public T set(int index, T item) {
        requireItem(item);
        lockWrite();
        try {
            checkElementIndex(index);
            Node<T> node = nodeAt(index);
            int itemHash = hash(item);
            Node<T> existing = find(item, itemHash);
            if (existing != null && existing != node) {
                throw new IllegalArgumentException("duplicate item");
            }

            T previous = node.item;
            removeFromHash(node);
            node.item = item;
            node.hash = itemHash;
            addToHash(node);
            return previous;
        } finally {
            unlockWrite();
        }
    }

    public T removeAt(int index) {
        lockWrite();
        try {
            checkElementIndex(index);
            return unlink(nodeAt(index));
        } finally {
            unlockWrite();
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        lockWrite();
        try {
            Node<T> node = find(item, hash(item));
            if (node == null) {
                return false;
            }
            unlink(node);
            return true;
        } finally {
            unlockWrite();
        }
    }

    public T removeFirst() {
        lockWrite();
        try {
            if (first == null) {
                throw new IllegalStateException("list is empty");
            }
            return unlink(first);
        } finally {
            unlockWrite();
        }
    }

    public T removeLast() {
        lockWrite();
        try {
            if (last == null) {
                throw new IllegalStateException("list is empty");
            }
            return unlink(last);
        } finally {
            unlockWrite();
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        lockRead();
        try {
            return find(item, hash(item)) != null;
        } finally {
            unlockRead();
        }
    }

    public int size() {
        lockRead();
        try {
            return count;
        } finally {
            unlockRead();
        }
    }

    public Object[] snapshot() {
        lockRead();
        try {
            Object[] result = new Object[count];
            Node<T> node = first;
            for (int i = 0; i < result.length; i++) {
                result[i] = node.item;
                node = node.next;
            }
            return result;
        } finally {
            unlockRead();
        }
    }
}

@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;
    private static final int INITIAL_CAPACITY = 32;

    private static final class Node<E> {
        E item;
        final int hash;
        Node<E> previous;
        Node<E> next;
        Node<E> bucketNext;

        Node(E item, int hash) {
            this.item = item;
            this.hash = hash;
        }
    }

    private final Object orderLock = new Object();
    private final Object[] stripeLocks = new Object[STRIPE_COUNT];

    private Node<T> first;
    private Node<T> last;
    private int size;

    private volatile Node<T>[] buckets;

    @SuppressWarnings("unchecked")
    public HashedLinkedList() {
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripeLocks[i] = new Object();
        }
        buckets = (Node<T>[]) new Node[INITIAL_CAPACITY];
    }

    public boolean add(T item) {
        requireNonNull(item);
        int hash = hash(item);

        synchronized (orderLock) {
            if (!prepareInsertion(item, hash)) {
                return false;
            }
            Node<T> node = new Node<T>(item, hash);
            synchronized (stripeLocks[stripeFor(hash)]) {
                linkLast(node);
                size++;
                addToBucket(node);
            }
            return true;
        }
    }

    public boolean addFirst(T item) {
        requireNonNull(item);
        int hash = hash(item);

        synchronized (orderLock) {
            if (!prepareInsertion(item, hash)) {
                return false;
            }
            Node<T> node = new Node<T>(item, hash);
            synchronized (stripeLocks[stripeFor(hash)]) {
                linkFirst(node);
                size++;
                addToBucket(node);
            }
            return true;
        }
    }

    public boolean insert(int index, T item) {
        requireNonNull(item);
        int hash = hash(item);

        synchronized (orderLock) {
            checkPositionIndex(index);
            if (!prepareInsertion(item, hash)) {
                return false;
            }

            Node<T> node = new Node<T>(item, hash);
            synchronized (stripeLocks[stripeFor(hash)]) {
                if (index == size) {
                    linkLast(node);
                } else {
                    linkBefore(node, nodeAt(index));
                }
                size++;
                addToBucket(node);
            }
            return true;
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
        int newHash = hash(item);

        synchronized (orderLock) {
            checkElementIndex(index);
            Node<T> node = nodeAt(index);
            int oldStripe = stripeFor(node.hash);
            int newStripe = stripeFor(newHash);

            if (oldStripe == newStripe) {
                synchronized (stripeLocks[oldStripe]) {
                    return replaceNodeItem(node, item, newHash);
                }
            }

            int low = Math.min(oldStripe, newStripe);
            int high = Math.max(oldStripe, newStripe);
            synchronized (stripeLocks[low]) {
                synchronized (stripeLocks[high]) {
                    return replaceNodeItem(node, item, newHash);
                }
            }
        }
    }

    public T removeAt(int index) {
        synchronized (orderLock) {
            checkElementIndex(index);
            Node<T> node = nodeAt(index);
            T item = node.item;

            synchronized (stripeLocks[stripeFor(node.hash)]) {
                unlinkNode(node);
                size--;
                removeFromBucket(node);
            }
            return item;
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);
        int hash = hash(item);

        synchronized (orderLock) {
            synchronized (stripeLocks[stripeFor(hash)]) {
                Node<T> node = findNode(item, hash);
                if (node == null) {
                    return false;
                }
                unlinkNode(node);
                size--;
                removeFromBucket(node);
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
            T item = node.item;

            synchronized (stripeLocks[stripeFor(node.hash)]) {
                unlinkNode(node);
                size--;
                removeFromBucket(node);
            }
            return item;
        }
    }

    public T removeLast() {
        synchronized (orderLock) {
            if (last == null) {
                throw new IllegalStateException("List is empty");
            }
            Node<T> node = last;
            T item = node.item;

            synchronized (stripeLocks[stripeFor(node.hash)]) {
                unlinkNode(node);
                size--;
                removeFromBucket(node);
            }
            return item;
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        int hash = hash(item);
        synchronized (stripeLocks[stripeFor(hash)]) {
            return findNode(item, hash) != null;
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

    private boolean prepareInsertion(T item, int hash) {
        synchronized (stripeLocks[stripeFor(hash)]) {
            if (findNode(item, hash) != null) {
                return false;
            }
        }

        Node<T>[] current = buckets;
        if (size + 1 > current.length - current.length / 4
                && current.length <= Integer.MAX_VALUE / 2) {
            resizeWithAllStripes(0);
        }
        return true;
    }

    private void resizeWithAllStripes(int stripe) {
        if (stripe == STRIPE_COUNT) {
            @SuppressWarnings("unchecked")
            Node<T>[] expanded = (Node<T>[]) new Node[buckets.length << 1];

            for (Node<T> node = first; node != null; node = node.next) {
                int index = node.hash & (expanded.length - 1);
                node.bucketNext = expanded[index];
                expanded[index] = node;
            }
            buckets = expanded;
            return;
        }

        synchronized (stripeLocks[stripe]) {
            resizeWithAllStripes(stripe + 1);
        }
    }

    private T replaceNodeItem(Node<T> node, T item, int newHash) {
        Node<T> equalNode = findNode(item, newHash);
        if (equalNode != null && equalNode != node) {
            throw new IllegalArgumentException("An equal item already exists");
        }

        T previous = node.item;
        if (node.hash == newHash) {
            node.item = item;
            return previous;
        }

        removeFromBucket(node);
        node.item = item;
        addToBucket(node);
        return previous;
    }

    private Node<T> findNode(T item, int hash) {
        Node<T>[] table = buckets;
        for (Node<T> node = table[hash & (table.length - 1)];
             node != null;
             node = node.bucketNext) {
            if (node.hash == hash && item.equals(node.item)) {
                return node;
            }
        }
        return null;
    }

    private void addToBucket(Node<T> node) {
        Node<T>[] table = buckets;
        int index = node.hash & (table.length - 1);
        node.bucketNext = table[index];
        table[index] = node;
    }

    private void removeFromBucket(Node<T> target) {
        Node<T>[] table = buckets;
        int index = target.hash & (table.length - 1);
        Node<T> previous = null;
        Node<T> node = table[index];

        while (node != null) {
            if (node == target) {
                if (previous == null) {
                    table[index] = node.bucketNext;
                } else {
                    previous.bucketNext = node.bucketNext;
                }
                node.bucketNext = null;
                return;
            }
            previous = node;
            node = node.bucketNext;
        }
    }

    private void linkFirst(Node<T> node) {
        Node<T> oldFirst = first;
        node.next = oldFirst;
        if (oldFirst == null) {
            last = node;
        } else {
            oldFirst.previous = node;
        }
        first = node;
    }

    private void linkLast(Node<T> node) {
        Node<T> oldLast = last;
        node.previous = oldLast;
        if (oldLast == null) {
            first = node;
        } else {
            oldLast.next = node;
        }
        last = node;
    }

    private void linkBefore(Node<T> node, Node<T> successor) {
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

    private static int hash(Object item) {
        int value = item.hashCode();
        value ^= value >>> 16;
        return value;
    }

    private static int stripeFor(int hash) {
        return hash & (STRIPE_COUNT - 1);
    }

    private static void requireNonNull(Object item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }
}

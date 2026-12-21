@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}

    private static final int SHARD_COUNT = 32;
    private static final int INITIAL_BUCKETS = 8;
    private static final int MAX_BUCKETS = 1 << 30;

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

    private static final class Shard<E> {
        Node<E>[] buckets;
        int count;

        @SuppressWarnings("unchecked")
        Shard() {
            buckets = (Node<E>[]) new Node<?>[INITIAL_BUCKETS];
        }
    }

    /*
     * Sequence operations hold orderLock. Hash operations hold the relevant
     * shard monitor. A mutation holds orderLock before acquiring its shard
     * monitors; contains needs only one shard monitor.
     */
    private final Object orderLock = new Object();
    private final Shard<T>[] shards;
    private Node<T> first;
    private Node<T> last;
    private int size;

    @SuppressWarnings("unchecked")
    public HashedLinkedList() {
        shards = (Shard<T>[]) new Shard<?>[SHARD_COUNT];
        for (int i = 0; i < shards.length; i++) {
            shards[i] = new Shard<T>();
        }
    }

    private static int hash(Object item) {
        int h = item.hashCode();
        return h ^ (h >>> 16);
    }

    private Shard<T> shardFor(int hash) {
        return shards[hash & (SHARD_COUNT - 1)];
    }

    private static int bucketFor(int hash, int length) {
        return (hash >>> 5) & (length - 1);
    }

    private Node<T> find(Shard<T> shard, int hash, T item) {
        Node<T> node = shard.buckets[bucketFor(hash, shard.buckets.length)];
        while (node != null) {
            if (node.hash == hash && node.item.equals(item)) {
                return node;
            }
            node = node.hashNext;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private void growIfNeeded(Shard<T> shard) {
        int oldLength = shard.buckets.length;
        if (oldLength == MAX_BUCKETS ||
                shard.count < oldLength - oldLength / 4) {
            return;
        }

        Node<T>[] newBuckets = (Node<T>[]) new Node<?>[oldLength * 2];
        for (int i = 0; i < oldLength; i++) {
            Node<T> node = shard.buckets[i];
            while (node != null) {
                Node<T> next = node.hashNext;
                int bucket = bucketFor(node.hash, newBuckets.length);
                node.hashNext = newBuckets[bucket];
                newBuckets[bucket] = node;
                node = next;
            }
        }
        shard.buckets = newBuckets;
    }

    private void indexNode(Shard<T> shard, Node<T> node) {
        int bucket = bucketFor(node.hash, shard.buckets.length);
        node.hashNext = shard.buckets[bucket];
        shard.buckets[bucket] = node;
        shard.count++;
    }

    private void unindexNode(Shard<T> shard, Node<T> node) {
        int bucket = bucketFor(node.hash, shard.buckets.length);
        Node<T> current = shard.buckets[bucket];
        Node<T> previous = null;
        while (current != node) {
            previous = current;
            current = current.hashNext;
        }
        if (previous == null) {
            shard.buckets[bucket] = node.hashNext;
        } else {
            previous.hashNext = node.hashNext;
        }
        node.hashNext = null;
        shard.count--;
    }

    private void checkElementIndex(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException();
        }
    }

    private void checkInsertIndex(int index) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException();
        }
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

    /* Called with orderLock held. */
    private boolean insertAt(int index, T item) {
        int itemHash = hash(item);
        Shard<T> shard = shardFor(itemHash);
        synchronized (shard) {
            if (find(shard, itemHash, item) != null) {
                return false;
            }
            if (size == 2147483647) {
                throw new IllegalStateException("List is too large");
            }

            Node<T> successor = index == size ? null : nodeAt(index);
            Node<T> node = new Node<T>(item, itemHash);
            growIfNeeded(shard);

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
            indexNode(shard, node);
            size++;
            return true;
        }
    }

    /* Called with orderLock and the node's shard monitor held. */
    private T unlink(Node<T> node, Shard<T> shard) {
        unindexNode(shard, node);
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
        size--;
        node.previous = null;
        node.next = null;
        return node.item;
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        synchronized (orderLock) {
            return insertAt(size, item);
        }
    }

    public boolean addFirst(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        synchronized (orderLock) {
            return insertAt(0, item);
        }
    }

    public boolean insert(int index, T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        synchronized (orderLock) {
            checkInsertIndex(index);
            return insertAt(index, item);
        }
    }

    public T get(int index) {
        synchronized (orderLock) {
            checkElementIndex(index);
            return nodeAt(index).item;
        }
    }

    public T set(int index, T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        synchronized (orderLock) {
            checkElementIndex(index);
            Node<T> node = nodeAt(index);
            int newHash = hash(item);
            Shard<T> oldShard = shardFor(node.hash);
            Shard<T> newShard = shardFor(newHash);

            synchronized (oldShard) {
                synchronized (newShard) {
                    Node<T> existing = find(newShard, newHash, item);
                    if (existing != null && existing != node) {
                        throw new IllegalArgumentException("Duplicate item");
                    }
                    if (oldShard != newShard) {
                        growIfNeeded(newShard);
                    }

                    T previous = node.item;
                    unindexNode(oldShard, node);
                    node.item = item;
                    node.hash = newHash;
                    indexNode(newShard, node);
                    return previous;
                }
            }
        }
    }

    public T removeAt(int index) {
        synchronized (orderLock) {
            checkElementIndex(index);
            Node<T> node = nodeAt(index);
            Shard<T> shard = shardFor(node.hash);
            synchronized (shard) {
                return unlink(node, shard);
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        synchronized (orderLock) {
            int itemHash = hash(item);
            Shard<T> shard = shardFor(itemHash);
            synchronized (shard) {
                Node<T> node = find(shard, itemHash, item);
                if (node == null) {
                    return false;
                }
                unlink(node, shard);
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
            Shard<T> shard = shardFor(node.hash);
            synchronized (shard) {
                return unlink(node, shard);
            }
        }
    }

    public T removeLast() {
        synchronized (orderLock) {
            if (last == null) {
                throw new IllegalStateException("List is empty");
            }
            Node<T> node = last;
            Shard<T> shard = shardFor(node.hash);
            synchronized (shard) {
                return unlink(node, shard);
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        int itemHash = hash(item);
        Shard<T> shard = shardFor(itemHash);
        synchronized (shard) {
            return find(shard, itemHash, item) != null;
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
}

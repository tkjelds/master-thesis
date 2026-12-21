@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}

    private static final int INITIAL_CAPACITY = 16;
    private Node<T>[] table;
    private Node<T> first;
    private Node<T> last;
    private int size;
    private int capacity;

    @SuppressWarnings("unchecked")
    public HashedLinkedList() {
        this.capacity = INITIAL_CAPACITY;
        this.table = (Node<T>[]) new Node[capacity];
    }

    synchronized boolean add(T item) {
        return addLast(item);
    }

    synchronized boolean addFirst(T item) {
        if (item == null) throw new NullPointerException();
        Node<T> newNode = new Node<>(item, null, first);
        if (first == null) {
            last = newNode;
        } else {
            first.prev = newNode;
        }
        first = newNode;
        int hash = item.hashCode();
        Node<T> bucket = table[hash & (capacity - 1)];
        newNode.nextBucket = bucket;
        if (bucket != null) {
            bucket.prevBucket = newNode;
        }
        table[hash & (capacity - 1)] = newNode;
        size++;
        return true;
    }

    synchronized boolean add(int index, T item) {
        if (item == null || index < 0 || index > size) throw new IndexOutOfBoundsException();
        if (index == size) return add(item);
        Node<T> current = getNth(index);
        Node<T> newNode = new Node<>(item, getNth(index - 1), current);
        if (index == 0) {
            first = newNode;
        }
        Node<T> next = current.prev;
        next.next = newNode;
        newNode.prev = next;

        int hash = item.hashCode();
        Node<T> bucket = table[hash & (capacity - 1)];
        newNode.nextBucket = bucket;
        if (bucket != null) {
            bucket.prevBucket = newNode;
        }
        table[hash & (capacity - 1)] = newNode;
        size++;
        return true;
    }

    private Node<T> getNth(int index) {
        Node<T> current = first;
        for (int i = 0; i < index; i++) {
            current = current.next;
        }
        return current;
    }

    public T get(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
        return getNth(index).item;
    }

    public T set(int index, T item) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
        Node<T> current = getNth(index);
        if (item.equals(current.item)) return item;
        T oldItem = current.item;
        remove(oldItem);
        add(index, item);
        return oldItem;
    }

    public T removeAt(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
        Node<T> current = getNth(index);
        remove(current.item);
        return current.item;
    }

    public boolean contains(T item) {
        return table[item.hashCode() & (capacity - 1)] != null;
    }

    public boolean remove(T item) {
        int hash = item.hashCode();
        Node<T> bucket = table[hash & (capacity - 1)];
        while (bucket != null) {
            if (item.equals(bucket.item)) {
                unlink(bucket);
                return true;
            }
            bucket = bucket.nextBucket;
        }
        return false;
    }

    private void unlink(Node<T> node) {
        Node<T> next = node.next;
        Node<T> prev = node.prev;
        if (first == node) {
            first = next;
        } else {
            prev.next = next;
        }
        if (last == node) {
            last = prev;
        } else {
            next.prev = prev;
        }
        int hash = node.item.hashCode();
        Node<T> bucket = table[hash & (capacity - 1)];
        if (bucket == node) {
            table[hash & (capacity - 1)] = node.nextBucket;
        } else {
            while (bucket.nextBucket != node) {
                bucket = bucket.nextBucket;
            }
            bucket.nextBucket = node.nextBucket;
        }
        size--;
    }

    public T removeFirst() {
        if (first == null) throw new IllegalStateException();
        Node<T> oldFirst = first;
        remove(oldFirst.item);
        return oldFirst.item;
    }

    public T removeLast() {
        if (last == null) throw new IllegalStateException();
        Node<T> oldLast = last;
        remove(oldLast.item);
        return oldLast.item;
    }

    public int size() {
        return size;
    }

    @SuppressWarnings("unchecked")
    public Object[] snapshot() {
        Node<T> current = first;
        Object[] snapshot = new Object[size];
        for (int i = 0; i < size; i++) {
            snapshot[i] = current.item;
            current = current.next;
        }
        return snapshot;
    }

    private static class Node<T> {
        T item;
        Node<T> prev, next, nextBucket;

        Node(T item, Node<T> prev, Node<T> next) {
            this.item = item;
            this.prev = prev;
            this.next = next;
        }
    }
}

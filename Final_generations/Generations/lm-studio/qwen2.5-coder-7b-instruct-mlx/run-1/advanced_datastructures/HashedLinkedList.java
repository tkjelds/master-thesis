@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}

    private static final int DEFAULT_CAPACITY = 16;
    private Node head;
    private Node tail;
    private Node[] table;
    private int size;
    private int capacity;

    public HashedLinkedList() {
        this.capacity = DEFAULT_CAPACITY;
        this.table = new Node[capacity];
    }

    private static class Node {
        T item;
        Node next;
        Node prev;

        Node(T item, Node next, Node prev) {
            this.item = item;
            this.next = next;
            this.prev = prev;
        }
    }

    private int hash(T item) {
        return Math.abs(item.hashCode()) % capacity;
    }

    public synchronized boolean add(T item) {
        if (item == null) throw new NullPointerException();
        return insert(size, item);
    }

    public synchronized boolean addFirst(T item) {
        if (item == null) throw new NullPointerException();
        return insert(0, item);
    }

    public synchronized boolean insert(int index, T item) {
        if (index < 0 || index > size) throw new IndexOutOfBoundsException();
        if (contains(item)) return false;

        int hashValue = hash(item);
        Node newNode = new Node(item, null, null);

        if (index == size) {
            if (size == 0 || tail == null) {
                head = newNode;
                tail = newNode;
            } else {
                newNode.prev = tail;
                tail.next = newNode;
                tail = newNode;
            }
        } else {
            Node nodeAtIndex = getNode(index);
            if (nodeAtIndex == null) throw new IndexOutOfBoundsException();

            newNode.prev = nodeAtIndex.prev;
            newNode.next = nodeAtIndex;
            if (nodeAtIndex.prev != null) {
                nodeAtIndex.prev.next = newNode;
            } else {
                head = newNode;
            }
            nodeAtIndex.prev = newNode;
        }

        table[hashValue] = newNode;
        size++;
        return true;
    }

    public synchronized T get(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
        return getNode(index).item;
    }

    public synchronized T set(int index, T item) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
        Node nodeAtIndex = getNode(index);
        if (nodeAtIndex.item.equals(item)) return item;

        int hashValue = hash(item);
        Node newNode = new Node(item, null, null);

        if (nodeAtIndex.prev != null) {
            nodeAtIndex.prev.next = newNode;
        } else {
            head = newNode;
        }

        if (nodeAtIndex.next != null) {
            nodeAtIndex.next.prev = newNode;
        } else {
            tail = newNode;
        }

        newNode.prev = nodeAtIndex.prev;
        newNode.next = nodeAtIndex.next;

        table[hashValue] = newNode;
        return nodeAtIndex.item;
    }

    public synchronized T removeAt(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
        Node nodeAtIndex = getNode(index);
        return removeNode(nodeAtIndex);
    }

    public synchronized boolean remove(T item) {
        if (item == null) throw new NullPointerException();
        int hashValue = hash(item);
        Node node = table[hashValue];
        while (node != null) {
            if (node.item.equals(item)) {
                removeNode(node);
                return true;
            }
            node = node.next;
        }
        return false;
    }

    public synchronized T removeFirst() {
        if (size == 0) throw new IllegalStateException("List is empty");
        Node firstNode = head;
        return removeNode(firstNode);
    }

    public synchronized T removeLast() {
        if (size == 0) throw new IllegalStateException("List is empty");
        Node lastNode = tail;
        return removeNode(lastNode);
    }

    public synchronized boolean contains(T item) {
        if (item == null) throw new NullPointerException();
        int hashValue = hash(item);
        Node node = table[hashValue];
        while (node != null) {
            if (node.item.equals(item)) return true;
            node = node.next;
        }
        return false;
    }

    public synchronized int size() {
        return size;
    }

    public synchronized Object[] snapshot() {
        return elements();
    }

    private Node getNode(int index) {
        int i = 0;
        Node node = head;
        while (node != null) {
            if (i == index) return node;
            i++;
            node = node.next;
        }
        return null;
    }

    private T removeNode(Node node) {
        if (node.prev != null) {
            node.prev.next = node.next;
        } else {
            head = node.next;
        }

        if (node.next != null) {
            node.next.prev = node.prev;
        } else {
            tail = node.prev;
        }

        int hashValue = hash(node.item);
        if (table[hashValue] == node) {
            table[hashValue] = null;
        }

        size--;
        return node.item;
    }

    private Object[] elements() {
        Object[] snapshot = new Object[size];
        Node node = head;
        int i = 0;
        while (node != null) {
            snapshot[i++] = node.item;
            node = node.next;
        }
        return snapshot;
    }
}

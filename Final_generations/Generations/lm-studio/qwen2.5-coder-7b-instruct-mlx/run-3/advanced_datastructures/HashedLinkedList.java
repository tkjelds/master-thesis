@HashedLinkedList.ThreadSafe
public class HashedLinkedList<T> {
    @interface ThreadSafe {}

    private static final int INITIAL_CAPACITY = 16;
    private Node head;
    private Node tail;
    private HashTable<T> hashTable;
    private int size;

    public HashedLinkedList() {
        head = null;
        tail = null;
        hashTable = new HashTable<>(INITIAL_CAPACITY);
        size = 0;
    }

    public synchronized boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("Item cannot be null");
        }
        Node existingNode = hashTable.get(item);
        if (existingNode != null) {
            return false;
        }
        Node newNode = new Node(item);
        newNode.next = null;
        newNode.prev = tail;
        if (tail != null) {
            tail.next = newNode;
        } else {
            head = newNode;
        }
        tail = newNode;
        hashTable.put(item, newNode);
        size++;
        return true;
    }

    public synchronized boolean addFirst(T item) {
        if (item == null) {
            throw new NullPointerException("Item cannot be null");
        }
        Node existingNode = hashTable.get(item);
        if (existingNode != null) {
            return false;
        }
        Node newNode = new Node(item);
        newNode.next = head;
        newNode.prev = null;
        if (head != null) {
            head.prev = newNode;
        } else {
            tail = newNode;
        }
        head = newNode;
        hashTable.put(item, newNode);
        size++;
        return true;
    }

    public synchronized boolean insert(int index, T item) {
        if (item == null) {
            throw new NullPointerException("Item cannot be null");
        }
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("Index out of bounds");
        }
        Node existingNode = hashTable.get(item);
        if (existingNode != null) {
            return false;
        }
        Node newNode = new Node(item);
        if (index == 0) {
            addFirst(item);
        } else if (index == size) {
            add(item);
        } else {
            Node currentNode = getNode(index);
            newNode.next = currentNode;
            newNode.prev = currentNode.prev;
            currentNode.prev.next = newNode;
            currentNode.prev = newNode;
            hashTable.put(item, newNode);
            size++;
        }
        return true;
    }

    public synchronized T get(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index out of bounds");
        }
        return getNode(index).item;
    }

    public synchronized T set(int index, T item) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index out of bounds");
        }
        if (item == null) {
            throw new NullPointerException("Item cannot be null");
        }
        Node existingNode = hashTable.get(item);
        if (existingNode != null && existingNode != getNode(index)) {
            throw new IllegalArgumentException("Item already exists at another position");
        }
        Node currentNode = getNode(index);
        T oldItem = currentNode.item;
        hashTable.remove(oldItem);
        currentNode.item = item;
        hashTable.put(item, currentNode);
        return oldItem;
    }

    public synchronized T removeAt(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Index out of bounds");
        }
        Node removedNode = getNode(index);
        hashTable.remove(removedNode.item);
        unlink(removedNode);
        size--;
        return removedNode.item;
    }

    public synchronized boolean remove(T item) {
        Node node = hashTable.get(item);
        if (node == null) {
            return false;
        }
        unlink(node);
        hashTable.remove(item);
        size--;
        return true;
    }

    public synchronized T removeFirst() {
        if (head == null) {
            throw new IllegalStateException("List is empty");
        }
        T item = head.item;
        unlink(head);
        hashTable.remove(item);
        size--;
        return item;
    }

    public synchronized T removeLast() {
        if (tail == null) {
            throw new IllegalStateException("List is empty");
        }
        T item = tail.item;
        unlink(tail);
        hashTable.remove(item);
        size--;
        return item;
    }

    public synchronized boolean contains(T item) {
        return hashTable.contains(item);
    }

    public synchronized int size() {
        return size;
    }

    public synchronized Object[] snapshot() {
        Node currentNode = head;
        Object[] result = new Object[size];
        for (int i = 0; i < size; i++) {
            result[i] = currentNode.item;
            currentNode = currentNode.next;
        }
        return result;
    }

    private Node getNode(int index) {
        if (index < size / 2) {
            Node node = head;
            for (int i = 0; i < index; i++) {
                node = node.next;
            }
            return node;
        } else {
            Node node = tail;
            for (int i = size - 1; i > index; i--) {
                node = node.prev;
            }
            return node;
        }
    }

    private void unlink(Node node) {
        Node next = node.next;
        Node prev = node.prev;
        if (prev == null) {
            head = next;
        } else {
            prev.next = next;
        }
        if (next == null) {
            tail = prev;
        } else {
            next.prev = prev;
        }
    }

    private static class Node<T> {
        T item;
        Node<T> next;
        Node<T> prev;

        Node(T item) {
            this.item = item;
        }
    }

    private static class HashTable<T> {
        private Node<T>[] table;
        private int size;

        @SuppressWarnings("unchecked")
        HashTable(int capacity) {
            table = (Node<T>[]) new Node[capacity];
            size = 0;
        }

        T get(T item) {
            int index = hash(item);
            for (Node<T> node = table[index]; node != null; node = node.next) {
                if (item.equals(node.item)) {
                    return item;
                }
            }
            return null;
        }

        boolean put(T item, Node<T> node) {
            int index = hash(item);
            for (Node<T> existingNode = table[index]; existingNode != null; existingNode = existingNode.next) {
                if (item.equals(existingNode.item)) {
                    return false;
                }
            }
            node.next = table[index];
            table[index] = node;
            size++;
            return true;
        }

        boolean remove(T item) {
            int index = hash(item);
            for (Node<T> node = table[index], prev = null; node != null; prev = node, node = node.next) {
                if (item.equals(node.item)) {
                    unlink(prev, node);
                    size--;
                    return true;
                }
            }
            return false;
        }

        boolean contains(T item) {
            int index = hash(item);
            for (Node<T> node = table[index]; node != null; node = node.next) {
                if (item.equals(node.item)) {
                    return true;
                }
            }
            return false;
        }

        private void unlink(Node<T> prev, Node<T> node) {
            if (prev == null) {
                table[hash(node.item)] = node.next;
            } else {
                prev.next = node.next;
            }
        }

        private int hash(T item) {
            return Math.abs(item.hashCode()) % table.length;
        }
    }
}

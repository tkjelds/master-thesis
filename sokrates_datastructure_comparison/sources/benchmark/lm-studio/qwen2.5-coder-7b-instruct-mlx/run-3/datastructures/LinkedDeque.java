@LinkedDeque.ThreadSafe
public class LinkedDeque {
    @interface ThreadSafe {}

    private static class Node {
        int item;
        Node next;
        Node prev;

        Node(int item) {
            this.item = item;
            this.next = null;
            this.prev = null;
        }
    }

    private Node head;
    private Node tail;

    public synchronized void addFirst(int item) {
        Node newNode = new Node(item);
        if (head == null) {
            head = tail = newNode;
        } else {
            newNode.next = head;
            head.prev = newNode;
            head = newNode;
        }
    }

    public synchronized void addLast(int item) {
        Node newNode = new Node(item);
        if (head == null) {
            head = tail = newNode;
        } else {
            newNode.prev = tail;
            tail.next = newNode;
            tail = newNode;
        }
    }

    public synchronized Integer removeFirst() {
        if (head == null) {
            return null;
        }
        Node first = head;
        int item = first.item;
        head = first.next;
        if (head == null) {
            tail = null;
        } else {
            head.prev = null;
        }
        return item;
    }

    public synchronized Integer removeLast() {
        if (tail == null) {
            return null;
        }
        Node last = tail;
        int item = last.item;
        tail = last.prev;
        if (tail == null) {
            head = null;
        } else {
            tail.next = null;
        }
        return item;
    }

    public synchronized boolean contains(int item) {
        if (head == null) {
            return false;
        }
        Node current = head;
        while (current != null) {
            if (current.item == item) {
                return true;
            }
            current = current.next;
        }
        return false;
    }

    public synchronized int size() {
        if (head == null) {
            return 0;
        }
        Node current = head;
        int count = 0;
        while (current != null) {
            count++;
            current = current.next;
        }
        return count;
    }

    public synchronized void clear() {
        head = tail = null;
    }
}

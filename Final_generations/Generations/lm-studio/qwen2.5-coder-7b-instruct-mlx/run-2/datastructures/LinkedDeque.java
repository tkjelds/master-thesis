@LinkedDeque.ThreadSafe
public class LinkedDeque {
    @interface ThreadSafe {}

    private static class Node {
        int value;
        Node next, prev;

        Node(int value) {
            this.value = value;
            next = null;
            prev = null;
        }
    }

    private Node head, tail;
    private volatile int size;

    public LinkedDeque() {
        head = new Node(0);
        tail = new Node(0);
        head.next = tail;
        tail.prev = head;
        size = 0;
    }

    public synchronized void addFirst(int value) {
        Node newNode = new Node(value);
        newNode.next = head.next;
        newNode.prev = head;
        head.next.prev = newNode;
        head.next = newNode;
        size++;
    }

    public synchronized int removeFirst() throws InterruptedException {
        while (size == 0) {
            wait();
        }
        Node firstNode = head.next;
        int value = firstNode.value;
        firstNode.next.prev = head;
        head.next = firstNode.next;
        size--;
        notifyAll();
        return value;
    }

    public synchronized void addLast(int value) {
        Node newNode = new Node(value);
        newNode.next = tail;
        newNode.prev = tail.prev;
        tail.prev.next = newNode;
        tail.prev = newNode;
        size++;
    }

    public synchronized int removeLast() throws InterruptedException {
        while (size == 0) {
            wait();
        }
        Node lastNode = tail.prev;
        int value = lastNode.value;
        lastNode.prev.next = tail;
        tail.prev = lastNode.prev;
        size--;
        notifyAll();
        return value;
    }

    public synchronized int size() {
        return size;
    }
}

@ConcurrentLinkedList.ThreadSafe
public class ConcurrentLinkedList {
    @interface ThreadSafe {}

    private Node head;
    private Node tail;

    public synchronized void addFirst(int value) {
        Node newNode = new Node(value);
        if (head == null) {
            head = tail = newNode;
        } else {
            newNode.next = head;
            head.prev = newNode;
            head = newNode;
        }
    }

    public synchronized void addLast(int value) {
        Node newNode = new Node(value);
        if (head == null) {
            head = tail = newNode;
        } else {
            tail.next = newNode;
            newNode.prev = tail;
            tail = newNode;
        }
    }

    public synchronized Integer removeFirst() {
        if (head == null) {
            return null;
        }
        Node node = head;
        head = head.next;
        if (head != null) {
            head.prev = null;
        } else {
            tail = null;
        }
        return node.value;
    }

    public synchronized Integer removeLast() {
        if (tail == null) {
            return null;
        }
        Node node = tail;
        tail = tail.prev;
        if (tail != null) {
            tail.next = null;
        } else {
            head = null;
        }
        return node.value;
    }

    public synchronized boolean contains(int value) {
        Node current = head;
        while (current != null) {
            if (current.value == value) {
                return true;
            }
            current = current.next;
        }
        return false;
    }

    private class Node {
        int value;
        Node prev;
        Node next;

        public Node(int value) {
            this.value = value;
            this.prev = null;
            this.next = null;
        }
    }

    public static void main(String[] args) {
        ConcurrentLinkedList list = new ConcurrentLinkedList();
        list.addFirst(1);
        list.addLast(2);
        System.out.println(list.removeFirst()); // Output: 1
        System.out.println(list.removeLast()); // Output: 2
    }
}

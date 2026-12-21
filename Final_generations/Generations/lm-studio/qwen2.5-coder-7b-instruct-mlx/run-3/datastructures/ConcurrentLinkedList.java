@Node.ThreadSafe
class Node {
    @interface ThreadSafe {}

    int value;
    Node next;

    Node(int value) {
        this.value = value;
        this.next = null;
    }
}

@ConcurrentLinkedList.ThreadSafe
public class ConcurrentLinkedList {
    @interface ThreadSafe {}

    private Node head;

    public void add(int value) {
        synchronized (this) {
            if (head == null) {
                head = new Node(value);
                return;
            }
            Node current = head;
            while (current.next != null) {
                current = current.next;
            }
            current.next = new Node(value);
        }
    }

    public boolean remove(int value) {
        synchronized (this) {
            if (head == null) {
                return false;
            }
            if (head.value == value) {
                head = head.next;
                return true;
            }
            Node current = head;
            while (current.next != null) {
                if (current.next.value == value) {
                    current.next = current.next.next;
                    return true;
                }
                current = current.next;
            }
            return false;
        }
    }

    public boolean contains(int value) {
        synchronized (this) {
            Node current = head;
            while (current != null) {
                if (current.value == value) {
                    return true;
                }
                current = current.next;
            }
            return false;
        }
    }

    public void clear() {
        synchronized (this) {
            head = null;
        }
    }

    public boolean isEmpty() {
        synchronized (this) {
            return head == null;
        }
    }

    public int size() {
        synchronized (this) {
            int count = 0;
            Node current = head;
            while (current != null) {
                count++;
                current = current.next;
            }
            return count;
        }
    }

    public int get(int index) {
        synchronized (this) {
            if (index < 0 || head == null) {
                throw new IndexOutOfBoundsException("Invalid index");
            }
            Node current = head;
            for (int i = 0; i < index; i++) {
                if (current.next == null) {
                    throw new IndexOutOfBoundsException("Invalid index");
                }
                current = current.next;
            }
            return current.value;
        }
    }

    public void set(int index, int value) {
        synchronized (this) {
            if (index < 0 || head == null) {
                throw new IndexOutOfBoundsException("Invalid index");
            }
            Node current = head;
            for (int i = 0; i < index; i++) {
                if (current.next == null) {
                    throw new IndexOutOfBoundsException("Invalid index");
                }
                current = current.next;
            }
            current.value = value;
        }
    }
}

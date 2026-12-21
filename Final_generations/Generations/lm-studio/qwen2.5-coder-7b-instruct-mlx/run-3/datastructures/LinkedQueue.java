@LinkedQueue.ThreadSafe
public class LinkedQueue<T> {
    @interface ThreadSafe {}

    private static class Node<T> {
        T item;
        Node<T> next;

        Node(T item) {
            this.item = item;
            this.next = null;
        }
    }

    private Node<T> head;
    private Node<T> tail;

    public LinkedQueue() {
        this.head = new Node<>(null);
        this.tail = head;
    }

    public void enqueue(T item) {
        synchronized (head) {
            Node<T> newNode = new Node<>(item);
            tail.next = newNode;
            tail = newNode;
        }
    }

    public T dequeue() {
        synchronized (head) {
            while (head.next == null) {
                try {
                    head.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
            Node<T> oldHead = head;
            head = head.next;
            oldHead.item = null;
            head.notifyAll();
            return oldHead.item;
        }
    }

    public boolean isEmpty() {
        synchronized (head) {
            return head.next == null;
        }
    }

    public int size() {
        synchronized (head) {
            int count = 0;
            Node<T> current = head.next;
            while (current != null) {
                count++;
                current = current.next;
            }
            return count;
        }
    }
}

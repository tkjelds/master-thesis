@LinkedQueue.ThreadSafe
public class LinkedQueue<E> {
    @interface ThreadSafe {}

    private static class Node<E> {
        E item;
        Node<E> next;

        Node(E item) {
            this.item = item;
        }
    }

    private transient Node<E> head;
    private transient Node<E> tail;

    public synchronized void enqueue(E item) {
        Node<E> newNode = new Node<>(item);
        if (tail == null) {
            head = tail = newNode;
        } else {
            tail.next = newNode;
            tail = newNode;
        }
        notifyAll();
    }

    public synchronized E dequeue() throws InterruptedException {
        while (head == null) {
            wait();
        }
        Node<E> node = head;
        head = node.next;
        if (head == null) {
            tail = null;
        }
        return node.item;
    }

    public synchronized boolean isEmpty() {
        return head == null;
    }

    public synchronized int size() {
        int count = 0;
        for (Node<E> n = head; n != null; n = n.next) {
            count++;
        }
        return count;
    }
}

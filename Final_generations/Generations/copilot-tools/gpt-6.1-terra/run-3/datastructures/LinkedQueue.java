@LinkedQueue.ThreadSafe
public final class LinkedQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        E item;
        volatile Node<E> next;

        Node(E item) {
            this.item = item;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private Node<E> head;
    private Node<E> tail;
    private volatile int waitingConsumers;

    public LinkedQueue() {
        head = new Node<E>(null);
        tail = head;
    }

    public void enqueue(E item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        Node<E> node = new Node<E>(item);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }

        if (waitingConsumers != 0) {
            synchronized (headLock) {
                headLock.notifyAll();
            }
        }
    }

    // Returns null when the queue is empty.
    public E dequeue() {
        synchronized (headLock) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }
            E item = first.item;
            first.item = null;
            head = first;
            return item;
        }
    }

    // Waits until an element is available or the thread is interrupted.
    public E take() throws InterruptedException {
        synchronized (headLock) {
            while (head.next == null) {
                waitingConsumers++;
                try {
                    // Recheck after registering to avoid a missed notification.
                    if (head.next == null) {
                        headLock.wait();
                    }
                } finally {
                    waitingConsumers--;
                }
            }

            Node<E> first = head.next;
            E item = first.item;
            first.item = null;
            head = first;
            return item;
        }
    }

    // Returns null when the queue is empty.
    public E peek() {
        synchronized (headLock) {
            Node<E> first = head.next;
            return first == null ? null : first.item;
        }
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }

    // Runs in O(n) time and saturates at Integer.MAX_VALUE.
    public int size() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                for (Node<E> node = head.next; node != null; node = node.next) {
                    if (count == Integer.MAX_VALUE) {
                        return count;
                    }
                    count++;
                }
                return count;
            }
        }
    }

    // Returns a snapshot in FIFO order.
    public Object[] toArray() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                for (Node<E> node = head.next; node != null; node = node.next) {
                    if (count == Integer.MAX_VALUE) {
                        throw new OutOfMemoryError("queue too large for an array");
                    }
                    count++;
                }

                Object[] result = new Object[count];
                int index = 0;
                for (Node<E> node = head.next; node != null; node = node.next) {
                    result[index++] = node.item;
                }
                return result;
            }
        }
    }
}

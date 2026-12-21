@ConcurrentCollection.ThreadSafe
public final class ConcurrentCollection<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        T value;
        Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private final int capacity;
    private final Object putLock = new Object();
    private final Object takeLock = new Object();
    private final Object countLock = new Object();

    // count is guarded by countLock. Head and tail are guarded by their
    // respective locks; countLock publishes links between the two sides.
    private int count;
    private Node<E> head;
    private Node<E> tail;

    public ConcurrentCollection(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = capacity;
        head = new Node<E>(null);
        tail = head;
    }

    public int capacity() {
        return capacity;
    }

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        synchronized (countLock) {
            return count == 0;
        }
    }

    public boolean isFull() {
        synchronized (countLock) {
            return count == capacity;
        }
    }

    // Waits for space. Null elements are not permitted.
    public void put(E element) throws InterruptedException {
        requireElement(element);
        Node<E> node = new Node<E>(element);

        synchronized (putLock) {
            while (isFull()) {
                putLock.wait();
            }
            enqueue(node);
        }
        signalConsumers();
    }

    // Returns false immediately if the collection is full.
    public boolean offer(E element) {
        requireElement(element);
        Node<E> node = new Node<E>(element);

        synchronized (putLock) {
            if (isFull()) {
                return false;
            }
            enqueue(node);
        }
        signalConsumers();
        return true;
    }

    // Waits for an element.
    public E take() throws InterruptedException {
        E result;
        synchronized (takeLock) {
            while (isEmpty()) {
                takeLock.wait();
            }
            result = dequeue();
        }
        signalProducers();
        return result;
    }

    // Returns null if the collection is empty.
    public E poll() {
        E result;
        synchronized (takeLock) {
            if (isEmpty()) {
                return null;
            }
            result = dequeue();
        }
        signalProducers();
        return result;
    }

    private void requireElement(E element) {
        if (element == null) {
            throw new NullPointerException("Null elements are not permitted");
        }
    }

    // Called with putLock held, after confirming there is space.
    private void enqueue(Node<E> node) {
        tail.next = node;
        tail = node;
        synchronized (countLock) {
            count++;
        }
    }

    // Called with takeLock held, after confirming there is an element.
    private E dequeue() {
        Node<E> oldHead = head;
        Node<E> next = oldHead.next;
        E result = next.value;
        next.value = null;
        head = next;
        oldHead.next = null;
        synchronized (countLock) {
            count--;
        }
        return result;
    }

    private void signalConsumers() {
        synchronized (takeLock) {
            takeLock.notifyAll();
        }
    }

    private void signalProducers() {
        synchronized (putLock) {
            putLock.notifyAll();
        }
    }
}

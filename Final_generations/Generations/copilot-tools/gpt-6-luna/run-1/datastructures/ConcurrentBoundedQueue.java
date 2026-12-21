@ConcurrentBoundedQueue.ThreadSafe
public final class ConcurrentBoundedQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T item;
        volatile Node<T> next;

        Node(T item) {
            this.item = item;
        }
    }

    private final int capacity;
    private final Object enqueueLock = new Object();
    private final Object dequeueLock = new Object();
    private final Object countLock = new Object();

    private Node<E> head;
    private Node<E> tail;
    private int count;

    public ConcurrentBoundedQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.head = new Node<>(null);
        this.tail = head;
    }

    public void put(E item) throws InterruptedException {
        requireItem(item);
        synchronized (enqueueLock) {
            synchronized (countLock) {
                while (count == capacity) {
                    countLock.wait();
                }
            }
            enqueue(item);
            synchronized (countLock) {
                count++;
                countLock.notifyAll();
            }
        }
    }

    public boolean offer(E item) {
        requireItem(item);
        synchronized (enqueueLock) {
            synchronized (countLock) {
                if (count == capacity) {
                    return false;
                }
            }
            enqueue(item);
            synchronized (countLock) {
                count++;
                countLock.notifyAll();
            }
            return true;
        }
    }

    public E take() throws InterruptedException {
        synchronized (dequeueLock) {
            synchronized (countLock) {
                while (count == 0) {
                    countLock.wait();
                }
            }
            E item = dequeue();
            synchronized (countLock) {
                count--;
                countLock.notifyAll();
            }
            return item;
        }
    }

    public E poll() {
        synchronized (dequeueLock) {
            synchronized (countLock) {
                if (count == 0) {
                    return null;
                }
            }
            E item = dequeue();
            synchronized (countLock) {
                count--;
                countLock.notifyAll();
            }
            return item;
        }
    }

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public Object[] snapshot() {
        synchronized (enqueueLock) {
            synchronized (dequeueLock) {
                Object[] result = new Object[count];
                Node<E> node = head.next;
                for (int i = 0; i < result.length; i++) {
                    result[i] = node.item;
                    node = node.next;
                }
                return result;
            }
        }
    }

    private void enqueue(E item) {
        Node<E> node = new Node<>(item);
        tail.next = node;
        tail = node;
    }

    private E dequeue() {
        Node<E> first = head.next;
        head = first;
        return first.item;
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException("null elements are not supported");
        }
    }
}

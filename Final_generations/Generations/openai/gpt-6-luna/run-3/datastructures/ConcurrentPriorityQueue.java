@ConcurrentPriorityQueue.ThreadSafe
public final class ConcurrentPriorityQueue<E extends Comparable<? super E>> {
    @interface ThreadSafe {}

    private static final class NodeLock {
        private boolean held;

        void lock() {
            boolean interrupted = false;

            synchronized (this) {
                while (held) {
                    try {
                        wait();
                    } catch (InterruptedException exception) {
                        interrupted = true;
                    }
                }
                held = true;
            }

            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void unlock() {
            synchronized (this) {
                held = false;
                notifyAll();
            }
        }
    }

    private static final class Node<T> {
        final T value;
        final NodeLock lock = new NodeLock();
        Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private final Node<E> head = new Node<E>(null);
    private final Object countLock = new Object();
    private int count;

    /**
     * Inserts a value. The smallest value, according to natural ordering, has
     * highest priority.
     *
     * @return true
     * @throws NullPointerException if value is null
     */
    public boolean offer(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        Node<E> previous = head;
        previous.lock.lock();
        Node<E> current = null;

        try {
            while (true) {
                current = previous.next;

                if (current == null) {
                    Node<E> inserted = new Node<E>(value);
                    synchronized (countLock) {
                        previous.next = inserted;
                        count++;
                    }
                    return true;
                }

                current.lock.lock();

                if (value.compareTo(current.value) <= 0) {
                    Node<E> inserted = new Node<E>(value);
                    synchronized (countLock) {
                        inserted.next = current;
                        previous.next = inserted;
                        count++;
                    }
                    return true;
                }

                previous.lock.unlock();
                previous = current;
                current = null;
            }
        } finally {
            if (current != null) {
                current.lock.unlock();
            }
            previous.lock.unlock();
        }
    }

    /**
     * Inserts a value. Equivalent to {@link #offer(Comparable)}.
     */
    public boolean add(E value) {
        return offer(value);
    }

    /**
     * Removes and returns the smallest value, or null if the queue is empty.
     */
    public E poll() {
        head.lock.lock();
        try {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            first.lock.lock();
            try {
                synchronized (countLock) {
                    head.next = first.next;
                    count--;
                }
                return first.value;
            } finally {
                first.lock.unlock();
            }
        } finally {
            head.lock.unlock();
        }
    }

    /**
     * Returns the smallest value without removing it, or null if the queue is
     * empty.
     */
    public E peek() {
        head.lock.lock();
        try {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            first.lock.lock();
            try {
                return first.value;
            } finally {
                first.lock.unlock();
            }
        } finally {
            head.lock.unlock();
        }
    }

    /**
     * Returns the number of values currently in the queue.
     */
    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    /**
     * Returns whether the queue is currently empty.
     */
    public boolean isEmpty() {
        return size() == 0;
    }
}

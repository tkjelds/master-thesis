@DelayQueue.ThreadSafe
public final class DelayQueue<E> {
    @interface ThreadSafe {}

    /*
     * Delays are measured in nanoseconds from the start of offer or put.
     * The queue is unbounded and rejects null elements and negative delays.
     *
     * As with System.nanoTime(), deadline comparisons assume that relevant
     * time differences remain below 2^63 nanoseconds.
     */
    private static final long MAX_DELAY_NANOS = Long.MAX_VALUE / 4;

    private static final class Node<T> {
        final T value;
        final long deadline;
        Node<T> next;

        private boolean locked;

        Node(T value, long deadline) {
            this.value = value;
            this.deadline = deadline;
        }

        /*
         * Acquire uninterruptibly, restoring the interrupt status afterward.
         * Separate logical locks allow hand-over-hand traversal without
         * retaining every preceding intrinsic monitor.
         */
        void lock() {
            boolean interrupted = false;
            synchronized (this) {
                while (locked) {
                    try {
                        wait();
                    } catch (InterruptedException ex) {
                        interrupted = true;
                    }
                }
                locked = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void unlock() {
            synchronized (this) {
                locked = false;
                notifyAll();
            }
        }
    }

    private final Node<E> head = new Node<E>(null, 0);
    private final Object countMonitor = new Object();
    private final Object available = new Object();
    private long count;

    public DelayQueue() {
    }

    /**
     * Inserts an element. The delay must be between zero and
     * Long.MAX_VALUE / 4 nanoseconds, inclusive.
     */
    public boolean offer(E value, long delayNanos) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        if (delayNanos < 0 || delayNanos > MAX_DELAY_NANOS) {
            throw new IllegalArgumentException("delay out of range");
        }

        Node<E> newNode = new Node<E>(value, System.nanoTime() + delayNanos);
        Node<E> previous = head;
        Node<E> current = null;

        previous.lock();
        try {
            while (previous.next != null) {
                current = previous.next;
                current.lock();

                if (newNode.deadline - current.deadline < 0) {
                    break;
                }

                previous.unlock();
                previous = current;
                current = null;
            }

            newNode.next = current;
            synchronized (countMonitor) {
                previous.next = newNode;
                count++;
            }
        } finally {
            if (current != null) {
                current.unlock();
            }
            previous.unlock();
        }

        /*
         * Signal after releasing node locks. A taker holds available while
         * checking the head and entering wait, preventing lost notifications.
         */
        synchronized (available) {
            available.notifyAll();
        }
        return true;
    }

    public boolean add(E value, long delayNanos) {
        return offer(value, delayNanos);
    }

    public void put(E value, long delayNanos) {
        offer(value, delayNanos);
    }

    /**
     * Removes the earliest element if its delay has expired; otherwise
     * returns null.
     */
    public E poll() {
        Node<E> first = null;
        head.lock();
        try {
            first = head.next;
            if (first == null) {
                return null;
            }

            first.lock();
            try {
                if (first.deadline - System.nanoTime() > 0) {
                    return null;
                }
                synchronized (countMonitor) {
                    head.next = first.next;
                    count--;
                }
                return first.value;
            } finally {
                first.unlock();
            }
        } finally {
            head.unlock();
        }
    }

    /**
     * Waits until an element expires, then removes and returns it.
     */
    public E take() throws InterruptedException {
        synchronized (available) {
            for (;;) {
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }

                boolean empty;
                long remaining = 0;

                head.lock();
                try {
                    if (Thread.interrupted()) {
                        throw new InterruptedException();
                    }

                    Node<E> first = head.next;
                    empty = first == null;
                    if (!empty) {
                        first.lock();
                        try {
                            if (Thread.interrupted()) {
                                throw new InterruptedException();
                            }

                            remaining = first.deadline - System.nanoTime();
                            if (remaining <= 0) {
                                synchronized (countMonitor) {
                                    head.next = first.next;
                                    count--;
                                }
                                return first.value;
                            }
                        } finally {
                            first.unlock();
                        }
                    }
                } finally {
                    head.unlock();
                }

                if (empty) {
                    available.wait();
                } else {
                    long millis = remaining / 1000000L;
                    int nanos = (int) (remaining % 1000000L);
                    available.wait(millis, nanos);
                }
            }
        }
    }

    /**
     * Returns the earliest element, whether or not it has expired.
     */
    public E peek() {
        head.lock();
        try {
            Node<E> first = head.next;
            return first == null ? null : first.value;
        } finally {
            head.unlock();
        }
    }

    public boolean isEmpty() {
        head.lock();
        try {
            return head.next == null;
        } finally {
            head.unlock();
        }
    }

    /**
     * Returns the number of elements, capped at Integer.MAX_VALUE.
     */
    public int size() {
        synchronized (countMonitor) {
            return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
        }
    }

    /**
     * Atomically removes all elements.
     */
    public void clear() {
        head.lock();
        Node<E> first = null;
        Node<E> lockedThrough = null;
        try {
            first = head.next;
            Node<E> node = first;
            while (node != null) {
                node.lock();
                lockedThrough = node;
                node = node.next;
            }

            synchronized (countMonitor) {
                head.next = null;
                count = 0;
            }
        } finally {
            Node<E> node = first;
            while (node != null && lockedThrough != null) {
                Node<E> next = node.next;
                boolean last = node == lockedThrough;
                node.unlock();
                if (last) {
                    break;
                }
                node = next;
            }
            head.unlock();
        }
    }
}

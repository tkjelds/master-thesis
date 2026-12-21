@ConcurrentDelayQueue.ThreadSafe
public final class ConcurrentDelayQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T item;
        final long deadlineNanos;
        volatile Node<T> next;
        volatile boolean removed;

        Node(T item, long deadlineNanos) {
            this.item = item;
            this.deadlineNanos = deadlineNanos;
        }
    }

    private final Node<E> head = new Node<E>(null, Long.MIN_VALUE);
    private final Object waitMonitor = new Object();

    /**
     * Inserts an element that is available immediately.
     */
    public boolean offer(E element) {
        return offer(element, 0L);
    }

    /**
     * Inserts an element that becomes available after delayMillis.
     * Negative delays are treated as zero.
     */
    public boolean offer(E element, long delayMillis) {
        if (element == null) {
            throw new NullPointerException("element");
        }

        long delayNanos;
        if (delayMillis <= 0L) {
            delayNanos = 0L;
        } else if (delayMillis > Long.MAX_VALUE / 1000000L) {
            delayNanos = Long.MAX_VALUE;
        } else {
            delayNanos = delayMillis * 1000000L;
        }

        long now = System.nanoTime();
        long deadline = now + delayNanos;
        Node<E> added = new Node<E>(element, deadline);

        while (true) {
            Node<E> predecessor = head;
            Node<E> current = predecessor.next;

            while (current != null && current.deadlineNanos <= deadline) {
                predecessor = current;
                current = current.next;
            }

            boolean inserted = false;
            synchronized (predecessor) {
                if (!predecessor.removed && predecessor.next == current) {
                    if (current == null) {
                        added.next = null;
                        predecessor.next = added;
                        inserted = true;
                    } else {
                        synchronized (current) {
                            if (!predecessor.removed
                                    && !current.removed
                                    && predecessor.next == current) {
                                added.next = current;
                                predecessor.next = added;
                                inserted = true;
                            }
                        }
                    }
                }
            }

            if (inserted) {
                signalWaiters();
                return true;
            }
        }
    }

    /**
     * Removes and returns the earliest available element, or null if none is
     * currently available. Delayed elements remain in the queue.
     */
    public E poll() {
        while (true) {
            Node<E> first = head.next;
            if (first == null || first.deadlineNanos - System.nanoTime() > 0L) {
                return null;
            }

            if (removeHead(first)) {
                signalWaiters();
                return first.item;
            }
        }
    }

    /**
     * Waits until an element is available, then removes and returns the
     * earliest available element.
     */
    public E take() throws InterruptedException {
        synchronized (waitMonitor) {
            while (true) {
                Node<E> first = head.next;
                if (first == null) {
                    waitMonitor.wait();
                    continue;
                }

                long remaining = first.deadlineNanos - System.nanoTime();
                if (remaining <= 0L) {
                    if (removeHead(first)) {
                        waitMonitor.notifyAll();
                        return first.item;
                    }
                    continue;
                }

                long millis = remaining / 1000000L;
                int nanos = (int) (remaining % 1000000L);
                waitMonitor.wait(millis, nanos);
            }
        }
    }

    /**
     * Returns the earliest element regardless of whether its delay has
     * expired, or null if the queue is empty.
     */
    public E peek() {
        Node<E> first = head.next;
        return first == null ? null : first.item;
    }

    public boolean isEmpty() {
        return head.next == null;
    }

    private boolean removeHead(Node<E> expected) {
        synchronized (head) {
            Node<E> first = head.next;
            if (first != expected || first == null) {
                return false;
            }

            synchronized (first) {
                if (head.next != first || first.removed) {
                    return false;
                }
                head.next = first.next;
                first.removed = true;
                return true;
            }
        }
    }

    private void signalWaiters() {
        synchronized (waitMonitor) {
            waitMonitor.notifyAll();
        }
    }
}

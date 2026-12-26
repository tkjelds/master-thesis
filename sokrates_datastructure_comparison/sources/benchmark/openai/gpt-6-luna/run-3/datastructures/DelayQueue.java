@DelayQueue.ThreadSafe
public final class DelayQueue<T extends DelayQueue.Delayed> {
    @interface ThreadSafe {}

    public interface Delayed {
        /**
         * Returns the remaining delay in nanoseconds when the element is
         * inserted into the queue.
         */
        long getDelayNanos();
    }

    private static final class Node<E> {
        final E item;
        final long deadline;
        volatile Node<E> next;

        Node(E item, long deadline) {
            this.item = item;
            this.deadline = deadline;
        }
    }

    private final Node<T> head = new Node<T>(null, 0L);
    private final Object waitMonitor = new Object();
    private volatile int waiterCount;

    /**
     * Inserts an element. Its deadline is calculated from the delay returned
     * by getDelayNanos() at the time of insertion.
     */
    public void offer(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        long delay = item.getDelayNanos();
        if (delay < 0L) {
            delay = 0L;
        }
        long deadline = System.nanoTime() + delay;
        Node<T> added = new Node<T>(item, deadline);

        for (;;) {
            Node<T> predecessor = head;
            Node<T> current = predecessor.next;

            while (current != null && !isBefore(deadline, current.deadline)) {
                predecessor = current;
                current = current.next;
            }

            synchronized (predecessor) {
                if (!isReachable(predecessor) || predecessor.next != current) {
                    continue;
                }

                added.next = current;
                predecessor.next = added;
                break;
            }
        }

        signalWaiters();
    }

    /**
     * Returns and removes the earliest element if its delay has expired;
     * otherwise returns null.
     */
    public T poll() {
        Node<T> first = firstNode();
        if (first == null || !isExpired(first.deadline, System.nanoTime())) {
            return null;
        }

        Node<T> removed = removeHead();
        if (removed == null) {
            return null;
        }

        signalWaiters();
        return removed.item;
    }

    /**
     * Returns the earliest element, whether or not its delay has expired.
     */
    public T peek() {
        Node<T> first = firstNode();
        return first == null ? null : first.item;
    }

    /**
     * Waits until an element's delay expires, then removes and returns the
     * earliest such element.
     */
    public T take() throws InterruptedException {
        synchronized (waitMonitor) {
            waiterCount++;
            try {
                for (;;) {
                    Node<T> first = firstNode();
                    if (first != null) {
                        long remaining = first.deadline - System.nanoTime();
                        if (remaining <= 0L) {
                            Node<T> removed = removeHead();
                            if (removed != null) {
                                waitMonitor.notifyAll();
                                return removed.item;
                            }
                            continue;
                        }

                        waitForNanos(remaining);
                    } else {
                        waitMonitor.wait();
                    }
                }
            } finally {
                waiterCount--;
            }
        }
    }

    /**
     * Waits up to timeoutNanos for an element whose delay has expired.
     * Returns null if no such element becomes available in that time.
     */
    public T poll(long timeoutNanos) throws InterruptedException {
        if (timeoutNanos <= 0L) {
            return poll();
        }

        long start = System.nanoTime();

        synchronized (waitMonitor) {
            waiterCount++;
            try {
                for (;;) {
                    Node<T> first = firstNode();
                    if (first != null) {
                        long remainingDelay = first.deadline - System.nanoTime();
                        if (remainingDelay <= 0L) {
                            Node<T> removed = removeHead();
                            if (removed != null) {
                                waitMonitor.notifyAll();
                                return removed.item;
                            }
                            continue;
                        }

                        long elapsed = System.nanoTime() - start;
                        long remainingTimeout = timeoutNanos - elapsed;
                        if (remainingTimeout <= 0L) {
                            return null;
                        }

                        waitForNanos(remainingDelay < remainingTimeout
                                ? remainingDelay : remainingTimeout);
                    } else {
                        long elapsed = System.nanoTime() - start;
                        long remainingTimeout = timeoutNanos - elapsed;
                        if (remainingTimeout <= 0L) {
                            return null;
                        }
                        waitForNanos(remainingTimeout);
                    }
                }
            } finally {
                waiterCount--;
            }
        }
    }

    /**
     * Returns whether the queue currently appears empty.
     */
    public boolean isEmpty() {
        return firstNode() == null;
    }

    private Node<T> firstNode() {
        synchronized (head) {
            return head.next;
        }
    }

    private Node<T> removeHead() {
        synchronized (head) {
            Node<T> first = head.next;
            if (first == null) {
                return null;
            }

            synchronized (first) {
                head.next = first.next;
                first.next = null;
                return first;
            }
        }
    }

    private boolean isReachable(Node<T> target) {
        Node<T> current = head;
        while (current != null) {
            if (current == target) {
                return true;
            }
            current = current.next;
        }
        return false;
    }

    private void signalWaiters() {
        if (waiterCount != 0) {
            synchronized (waitMonitor) {
                waitMonitor.notifyAll();
            }
        }
    }

    private void waitForNanos(long nanos) throws InterruptedException {
        if (nanos <= 0L) {
            return;
        }
        long millis = nanos / 1_000_000L;
        int extraNanos = (int) (nanos % 1_000_000L);
        waitMonitor.wait(millis, extraNanos);
    }

    private static boolean isBefore(long first, long second) {
        return first - second < 0L;
    }

    private static boolean isExpired(long deadline, long now) {
        return deadline - now <= 0L;
    }
}

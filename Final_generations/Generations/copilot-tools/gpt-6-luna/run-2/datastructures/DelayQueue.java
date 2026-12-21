@DelayQueue.ThreadSafe
public final class DelayQueue<E> {
    @interface ThreadSafe {}

    private static final long NANOS_PER_MILLI = 1_000_000L;

    private static final class Node<T> {
        final T value;
        final long deadline;
        volatile Node<T> next;
        volatile boolean linked = true;

        Node(T value, long deadline) {
            this.value = value;
            this.deadline = deadline;
        }
    }

    private final Node<E> head = new Node<E>(null, 0L);
    private final Object waitMonitor = new Object();

    public DelayQueue() {
    }

    public boolean offer(E element, long delayMillis) {
        if (element == null) {
            throw new NullPointerException("element");
        }
        if (delayMillis < 0 || delayMillis > Long.MAX_VALUE / NANOS_PER_MILLI) {
            throw new IllegalArgumentException("delayMillis out of range");
        }

        long deadline = System.nanoTime() + delayMillis * NANOS_PER_MILLI;
        Node<E> added = new Node<E>(element, deadline);

        for (;;) {
            Node<E> predecessor = head;
            Node<E> current = predecessor.next;

            while (current != null && current.deadline - deadline <= 0) {
                predecessor = current;
                current = current.next;
            }

            synchronized (predecessor) {
                if (!predecessor.linked || predecessor.next != current) {
                    continue;
                }
                added.next = current;
                predecessor.next = added;
            }

            signalWaiters();
            return true;
        }
    }

    public E poll() {
        Node<E> removed = removeExpiredHead();
        if (removed == null) {
            return null;
        }
        signalWaiters();
        return removed.value;
    }

    public E take() throws InterruptedException {
        for (;;) {
            Node<E> removed = null;

            synchronized (waitMonitor) {
                Node<E> first = head.next;
                if (first == null) {
                    waitMonitor.wait();
                } else {
                    long remaining = first.deadline - System.nanoTime();
                    if (remaining > 0) {
                        waitMonitor.wait(
                            remaining / NANOS_PER_MILLI,
                            (int) (remaining % NANOS_PER_MILLI)
                        );
                    } else {
                        removed = removeExpiredHead();
                    }
                }
            }

            if (removed != null) {
                signalWaiters();
                return removed.value;
            }
        }
    }

    public E peek() {
        Node<E> first = head.next;
        return first == null ? null : first.value;
    }

    public boolean isEmpty() {
        return head.next == null;
    }

    private Node<E> removeExpiredHead() {
        synchronized (head) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            synchronized (first) {
                if (head.next != first || first.deadline - System.nanoTime() > 0) {
                    return null;
                }
                head.next = first.next;
                first.linked = false;
                return first;
            }
        }
    }

    private void signalWaiters() {
        synchronized (waitMonitor) {
            waitMonitor.notifyAll();
        }
    }
}

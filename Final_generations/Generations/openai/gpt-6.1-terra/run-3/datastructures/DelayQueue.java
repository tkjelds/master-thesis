/**
 * An unbounded, thread-safe delay queue.
 *
 * Delays are expressed in nanoseconds and measured from the call to offer.
 * A nonpositive delay makes an element immediately eligible for removal.
 * Null elements are not permitted.
 *
 * offer takes O(n) traversal time; peek, isEmpty, and an uncontended poll
 * take O(1). Concurrent changes can cause an offer to retry its traversal.
 * Equal deadlines are ordered by insertion order.
 */
@DelayQueue.ThreadSafe
public final class DelayQueue<E> {
    @interface ThreadSafe {}

    private static final class Stamp {
        final long era;
        final long ticks;

        Stamp(long era, long ticks) {
            this.era = era;
            this.ticks = ticks;
        }
    }

    /*
     * Extends the unsigned nanoTime counter across wraparound. Access to this
     * monitor is brief and is not held while accessing the queue.
     */
    private static final class Clock {
        private boolean initialized;
        private long lastTicks;
        private long era;

        Stamp now() {
            synchronized (this) {
                long ticks = System.nanoTime();
                if (initialized && unsignedLess(ticks, lastTicks)) {
                    era++;
                }
                initialized = true;
                lastTicks = ticks;
                return new Stamp(era, ticks);
            }
        }
    }

    private static final class Node<T> {
        final T value;
        final Stamp deadline;
        volatile Node<T> next;
        boolean removed; // Accessed while holding this node's monitor.

        Node(T value, Stamp deadline) {
            this.value = value;
            this.deadline = deadline;
        }
    }

    private final Clock clock = new Clock();
    private final Node<E> head = new Node<E>(null, null);

    private static boolean unsignedLess(long a, long b) {
        return (a ^ Long.MIN_VALUE) < (b ^ Long.MIN_VALUE);
    }

    private static int compare(Stamp a, Stamp b) {
        if (a.era < b.era) {
            return -1;
        }
        if (a.era > b.era) {
            return 1;
        }
        if (a.ticks == b.ticks) {
            return 0;
        }
        return unsignedLess(a.ticks, b.ticks) ? -1 : 1;
    }

    private static Stamp addDelay(Stamp now, long delayNanos) {
        long delay = delayNanos > 0 ? delayNanos : 0;
        long ticks = now.ticks + delay;
        long era = now.era;
        if (unsignedLess(ticks, now.ticks)) {
            era++;
        }
        return new Stamp(era, ticks);
    }

    /**
     * Adds an element. Because the queue is unbounded, this returns true
     * whenever it returns normally.
     *
     * @throws NullPointerException if value is null
     */
    public boolean offer(E value, long delayNanos) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        Stamp deadline = addDelay(clock.now(), delayNanos);
        Node<E> inserted = new Node<E>(value, deadline);

        for (;;) {
            Node<E> predecessor = head;
            Node<E> current = predecessor.next;

            while (current != null && compare(current.deadline, deadline) <= 0) {
                predecessor = current;
                current = current.next;
            }

            synchronized (predecessor) {
                if (!predecessor.removed && predecessor.next == current) {
                    inserted.next = current;
                    predecessor.next = inserted;
                    if (predecessor == head) {
                        head.notifyAll();
                    }
                    return true;
                }
            }
        }
    }

    /**
     * Returns and removes the earliest eligible element, or null if no
     * element is currently eligible.
     */
    public E poll() {
        synchronized (head) {
            Node<E> first = head.next;
            if (first == null || compare(first.deadline, clock.now()) > 0) {
                return null;
            }
            return removeFirst(first);
        }
    }

    /**
     * Waits until an element is eligible, then returns and removes it.
     *
     * @throws InterruptedException if interrupted while waiting
     */
    public E take() throws InterruptedException {
        synchronized (head) {
            for (;;) {
                Node<E> first = head.next;
                if (first == null) {
                    head.wait();
                    continue;
                }

                Stamp now = clock.now();
                if (compare(first.deadline, now) <= 0) {
                    return removeFirst(first);
                }

                /*
                 * Every deadline was created at most Long.MAX_VALUE
                 * nanoseconds into the future, so this difference is a
                 * positive signed long even if the tick counter wrapped.
                 */
                long remaining = first.deadline.ticks - now.ticks;
                long millis = remaining / 1000000L;
                int nanos = (int) (remaining % 1000000L);
                head.wait(millis, nanos);
            }
        }
    }

    /**
     * Returns the earliest element without removing it, even if its delay
     * has not expired, or null if the queue is empty.
     */
    public E peek() {
        Node<E> first = head.next;
        return first == null ? null : first.value;
    }

    public boolean isEmpty() {
        return head.next == null;
    }

    /* The caller holds head and first is head.next. */
    private E removeFirst(Node<E> first) {
        synchronized (first) {
            first.removed = true;
            head.next = first.next;
        }
        head.notifyAll();
        return first.value;
    }
}

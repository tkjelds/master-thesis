/**
 * An unbounded concurrent delay queue.
 *
 * offer(value, delayNanos) schedules a non-null value relative to the call.
 * poll() returns null unless an element has expired. peek() returns the
 * earliest scheduled element, whether or not it has expired. take() waits
 * interruptibly for an expired element.
 *
 * Equal deadlines are removed in insertion order. Insertion takes O(n) time;
 * inspecting or removing the earliest element takes O(1) time, excluding
 * contention. The queue uses per-node locks for insertion and a separate
 * monitor for waiting consumers.
 */
@ConcurrentDelayQueue.ThreadSafe
public final class ConcurrentDelayQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        final long era;
        final long tick;
        volatile Node<T> next;
        volatile boolean removed;

        Node(T value, long era, long tick) {
            this.value = value;
            this.era = era;
            this.tick = tick;
        }
    }

    private static final class TimePoint {
        final long era;
        final long tick;

        TimePoint(long era, long tick) {
            this.era = era;
            this.tick = tick;
        }
    }

    private final Node<E> head = new Node<E>(null, 0, 0);
    private final Object waitMonitor = new Object();
    private final Object clockMonitor = new Object();

    /*
     * Extend nanoTime's wrapping counter with an era. As with nanoTime-based
     * timeout calculations generally, the clock must be observed at least
     * once per full counter cycle.
     */
    private long clockEra;
    private long lastTick;

    public ConcurrentDelayQueue() {
        lastTick = System.nanoTime();
    }

    private static boolean unsignedLess(long a, long b) {
        return (a ^ Long.MIN_VALUE) < (b ^ Long.MIN_VALUE);
    }

    private TimePoint now() {
        synchronized (clockMonitor) {
            long tick = System.nanoTime();
            if (unsignedLess(tick, lastTick)) {
                clockEra++;
            }
            lastTick = tick;
            return new TimePoint(clockEra, tick);
        }
    }

    private static int compare(long eraA, long tickA, long eraB, long tickB) {
        if (eraA < eraB) {
            return -1;
        }
        if (eraA > eraB) {
            return 1;
        }
        if (tickA == tickB) {
            return 0;
        }
        return unsignedLess(tickA, tickB) ? -1 : 1;
    }

    /*
     * Return the positive time remaining, capped at Long.MAX_VALUE, or zero
     * if the deadline has passed.
     */
    private static long remaining(Node<?> node, TimePoint current) {
        if (compare(node.era, node.tick, current.era, current.tick) <= 0) {
            return 0;
        }

        if (node.era != current.era) {
            if (node.era != current.era + 1
                    || !unsignedLess(node.tick, current.tick)) {
                return Long.MAX_VALUE;
            }
        }

        long difference = node.tick - current.tick;
        return difference < 0 ? Long.MAX_VALUE : difference;
    }

    /**
     * Adds a value with the given nonnegative delay in nanoseconds.
     * The queue is unbounded, so this method returns true on success.
     */
    public boolean offer(E value, long delayNanos) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        if (delayNanos < 0) {
            throw new IllegalArgumentException("negative delay");
        }

        TimePoint start = now();
        long deadlineTick = start.tick + delayNanos;
        long deadlineEra = start.era;
        if (unsignedLess(deadlineTick, start.tick)) {
            deadlineEra++;
        }
        Node<E> added = new Node<E>(value, deadlineEra, deadlineTick);

        for (;;) {
            Node<E> previous = head;
            Node<E> current = previous.next;

            while (current != null
                    && compare(current.era, current.tick,
                               deadlineEra, deadlineTick) <= 0) {
                previous = current;
                current = current.next;
            }

            boolean inserted = false;
            synchronized (previous) {
                if (!previous.removed && previous.next == current) {
                    added.next = current;
                    previous.next = added;
                    inserted = true;
                }
            }

            if (inserted) {
                /*
                 * The insertion is complete before this monitor is acquired.
                 * A waiter checks the queue while holding the same monitor,
                 * preventing a missed notification.
                 */
                synchronized (waitMonitor) {
                    waitMonitor.notifyAll();
                }
                return true;
            }
        }
    }

    /**
     * Removes and returns the earliest element if it has expired, or null.
     */
    public E poll() {
        synchronized (head) {
            Node<E> first = head.next;
            if (first == null || remaining(first, now()) != 0) {
                return null;
            }

            /*
             * An insertion may be modifying first.next. Locking first ensures
             * that such an insertion is either retained or retries after the
             * node is marked removed.
             */
            synchronized (first) {
                first.removed = true;
                head.next = first.next;
            }
            return first.value;
        }
    }

    /**
     * Returns the earliest element without removing it, including an element
     * whose delay has not yet expired, or null if the queue is empty.
     */
    public E peek() {
        Node<E> first = head.next;
        return first == null ? null : first.value;
    }

    public boolean isEmpty() {
        return head.next == null;
    }

    /**
     * Waits until an element expires, then removes and returns it.
     */
    public E take() throws InterruptedException {
        synchronized (waitMonitor) {
            for (;;) {
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }

                E value = poll();
                if (value != null) {
                    return value;
                }

                Node<E> first = head.next;
                if (first == null) {
                    waitMonitor.wait();
                } else {
                    long nanos = remaining(first, now());
                    if (nanos > 0) {
                        long millis = nanos / 1000000L;
                        int extraNanos = (int) (nanos % 1000000L);
                        waitMonitor.wait(millis, extraNanos);
                    }
                }
            }
        }
    }
}

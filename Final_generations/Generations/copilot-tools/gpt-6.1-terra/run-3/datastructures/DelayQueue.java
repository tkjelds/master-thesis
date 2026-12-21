@DelayQueue.ThreadSafe
public final class DelayQueue<E> {
    @interface ThreadSafe {}

    private static final class Time {
        final long era;
        final long ticks;

        Time(long era, long ticks) {
            this.era = era;
            this.ticks = ticks;
        }
    }

    private static final class Node<E> {
        final E value;
        final Time deadline;
        volatile Node<E> next;
        boolean removed;

        Node(E value, Time deadline, Node<E> next) {
            this.value = value;
            this.deadline = deadline;
            this.next = next;
        }
    }

    private final Node<E> head = new Node<E>(null, null, null);
    private final Object clockLock = new Object();
    private final Object waitLock = new Object();
    private Object version = new Object();

    private boolean clockInitialized;
    private long lastTick;
    private long clockEra;

    private static boolean unsignedLess(long a, long b) {
        return (a ^ Long.MIN_VALUE) < (b ^ Long.MIN_VALUE);
    }

    private Time now() {
        synchronized (clockLock) {
            long tick = System.nanoTime();
            if (clockInitialized && unsignedLess(tick, lastTick)) {
                clockEra++;
            }
            clockInitialized = true;
            lastTick = tick;
            return new Time(clockEra, tick);
        }
    }

    private static Time plus(Time time, long nanos) {
        long ticks = time.ticks + nanos;
        long era = time.era;
        if (unsignedLess(ticks, time.ticks)) {
            era++;
        }
        return new Time(era, ticks);
    }

    private static int compare(Time a, Time b) {
        if (a.era != b.era) {
            return a.era < b.era ? -1 : 1;
        }
        if (a.ticks == b.ticks) {
            return 0;
        }
        return unsignedLess(a.ticks, b.ticks) ? -1 : 1;
    }

    private static long remaining(Time deadline, Time current) {
        if (compare(deadline, current) <= 0) {
            return 0;
        }
        long difference = deadline.ticks - current.ticks;
        return difference > 0 ? difference : Long.MAX_VALUE;
    }

    /**
     * Adds a non-null value. Its delay is measured in nanoseconds from this
     * call; a non-positive delay makes it immediately eligible.
     */
    public boolean offer(E value, long delayNanos) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        Time deadline = plus(now(), delayNanos > 0 ? delayNanos : 0);

        Node<E> predecessor = head;
        for (;;) {
            Node<E> current;
            synchronized (predecessor) {
                if (predecessor.removed) {
                    predecessor = head;
                    continue;
                }
                current = predecessor.next;
                if (current == null || compare(deadline, current.deadline) < 0) {
                    predecessor.next = new Node<E>(value, deadline, current);
                    break;
                }
            }
            predecessor = current;
        }

        synchronized (waitLock) {
            version = new Object();
            waitLock.notifyAll();
        }
        return true;
    }

    /**
     * Returns and removes the earliest eligible value, or null if none is
     * eligible.
     */
    public E poll() {
        synchronized (head) {
            Node<E> first = head.next;
            if (first == null || remaining(first.deadline, now()) != 0) {
                return null;
            }
            synchronized (first) {
                first.removed = true;
                head.next = first.next;
            }
            return first.value;
        }
    }

    /**
     * Waits for and removes the earliest eligible value.
     */
    public E take() throws InterruptedException {
        return await(false, null);
    }

    /**
     * Waits up to timeoutNanos for an eligible value, returning null on
     * timeout. A non-positive timeout performs an immediate poll.
     */
    public E poll(long timeoutNanos) throws InterruptedException {
        if (timeoutNanos <= 0) {
            return poll();
        }
        return await(true, plus(now(), timeoutNanos));
    }

    private E await(boolean timed, Time timeout) throws InterruptedException {
        for (;;) {
            Object observed;
            synchronized (waitLock) {
                observed = version;
            }

            E value = poll();
            if (value != null) {
                return value;
            }

            Node<E> first = head.next;
            synchronized (waitLock) {
                if (observed != version) {
                    continue;
                }

                Time current = now();
                long waitNanos = Long.MAX_VALUE;
                if (timed) {
                    waitNanos = remaining(timeout, current);
                    if (waitNanos == 0) {
                        return null;
                    }
                }
                if (first != null) {
                    long untilReady = remaining(first.deadline, current);
                    if (untilReady == 0) {
                        continue;
                    }
                    if (untilReady < waitNanos) {
                        waitNanos = untilReady;
                    }
                }

                if (!timed && first == null) {
                    waitLock.wait();
                } else {
                    long millis = waitNanos / 1000000L;
                    int nanos = (int) (waitNanos % 1000000L);
                    waitLock.wait(millis, nanos);
                }
            }
        }
    }

    /**
     * Returns the earliest value without removing it, even if its delay has
     * not expired, or null if the queue is empty.
     */
    public E peek() {
        Node<E> first = head.next;
        return first == null ? null : first.value;
    }

    public boolean isEmpty() {
        return head.next == null;
    }
}

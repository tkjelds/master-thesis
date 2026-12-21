@DelayQueue.ThreadSafe
public final class DelayQueue<E extends DelayQueue.Delayed> {
    @interface ThreadSafe {}

    /**
     * Items provide a delay relative to the time they are offered. Negative
     * delays are treated as zero.
     */
    public interface Delayed {
        long delayNanos();
    }

    private static final int SHARD_COUNT = 16;

    private static final class Entry<T> {
        final T item;
        final long deadline;
        Entry<T> next;

        Entry(T item, long deadline) {
            this.item = item;
            this.deadline = deadline;
        }
    }

    private abstract class Work {
        abstract Object run();
    }

    private final Object[] shardLocks = new Object[SHARD_COUNT];
    private final Entry<E>[] heads;
    private final Object signal = new Object();

    @SuppressWarnings("unchecked")
    public DelayQueue() {
        heads = (Entry<E>[]) new Entry[SHARD_COUNT];
        for (int i = 0; i < SHARD_COUNT; i++) {
            shardLocks[i] = new Object();
        }
    }

    /**
     * Inserts an item, ordered by its deadline. Returns true for compatibility
     * with queue-style APIs; this queue is unbounded.
     */
    public boolean offer(E item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        long delay = item.delayNanos();
        if (delay < 0) {
            delay = 0;
        }

        long deadline = System.nanoTime() + delay;
        int shard = (System.identityHashCode(item) & 0x7fffffff) % SHARD_COUNT;
        Entry<E> entry = new Entry<E>(item, deadline);

        synchronized (shardLocks[shard]) {
            Entry<E> previous = null;
            Entry<E> current = heads[shard];

            while (current != null && !comesBefore(deadline, current.deadline)) {
                previous = current;
                current = current.next;
            }

            entry.next = current;
            if (previous == null) {
                heads[shard] = entry;
            } else {
                previous.next = entry;
            }
        }

        synchronized (signal) {
            signal.notifyAll();
        }
        return true;
    }

    /**
     * Returns and removes the earliest item if it is expired, or null
     * otherwise.
     */
    public E poll() {
        Entry<E> entry = removeEarliestIfDue(System.nanoTime());
        return entry == null ? null : entry.item;
    }

    /**
     * Returns the earliest item, whether or not it has expired.
     */
    public E peek() {
        Entry<E> entry = earliest(false, 0L);
        return entry == null ? null : entry.item;
    }

    /**
     * Waits until an item expires, then removes and returns the earliest one.
     */
    public E take() throws InterruptedException {
        synchronized (signal) {
            for (;;) {
                Entry<E> ready = removeEarliestIfDue(System.nanoTime());
                if (ready != null) {
                    return ready.item;
                }

                Entry<E> first = earliest(false, 0L);
                if (first == null) {
                    signal.wait();
                    continue;
                }

                long remaining = first.deadline - System.nanoTime();
                if (remaining <= 0) {
                    continue;
                }
                waitNanos(remaining);
            }
        }
    }

    /**
     * Waits up to timeoutNanos for an expired item. Returns null on timeout.
     * A nonpositive timeout performs an immediate poll.
     */
    public E poll(long timeoutNanos) throws InterruptedException {
        if (timeoutNanos <= 0) {
            return poll();
        }

        long start = System.nanoTime();
        synchronized (signal) {
            for (;;) {
                Entry<E> ready = removeEarliestIfDue(System.nanoTime());
                if (ready != null) {
                    return ready.item;
                }

                long elapsed = System.nanoTime() - start;
                long remainingTimeout = timeoutNanos - elapsed;
                if (remainingTimeout <= 0) {
                    return null;
                }

                Entry<E> first = earliest(false, 0L);
                if (first == null) {
                    waitNanos(remainingTimeout);
                    continue;
                }

                long untilReady = first.deadline - System.nanoTime();
                if (untilReady <= 0) {
                    continue;
                }

                waitNanos(untilReady < remainingTimeout ? untilReady : remainingTimeout);
            }
        }
    }

    /**
     * Returns the current number of queued items.
     */
    public int size() {
        final int[] count = new int[1];
        lockAll(0, new Work() {
            Object run() {
                int total = 0;
                for (int i = 0; i < SHARD_COUNT; i++) {
                    for (Entry<E> entry = heads[i]; entry != null; entry = entry.next) {
                        total++;
                    }
                }
                count[0] = total;
                return null;
            }
        });
        return count[0];
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    private Entry<E> removeEarliestIfDue(long now) {
        return earliest(true, now);
    }

    /**
     * Examines all shards under their locks, optionally removing the earliest
     * entry if it is due. Shard locks are acquired in a fixed order.
     */
    @SuppressWarnings("unchecked")
    private Entry<E> earliest(final boolean removeIfDue, final long now) {
        final Object[] result = new Object[1];

        lockAll(0, new Work() {
            Object run() {
                Entry<E> best = null;
                Entry<E> bestPrevious = null;
                int bestShard = -1;

                for (int shard = 0; shard < SHARD_COUNT; shard++) {
                    Entry<E> candidate = heads[shard];
                    if (candidate != null
                            && (best == null || comesBefore(candidate.deadline, best.deadline))) {
                        best = candidate;
                        bestPrevious = null;
                        bestShard = shard;
                    }
                }

                if (best != null && removeIfDue && best.deadline - now <= 0) {
                    heads[bestShard] = best.next;
                    best.next = null;
                    result[0] = best;
                } else if (!removeIfDue) {
                    result[0] = best;
                }
                return null;
            }
        });

        return (Entry<E>) result[0];
    }

    private void lockAll(final int index, final Work work) {
        if (index == SHARD_COUNT) {
            work.run();
            return;
        }

        synchronized (shardLocks[index]) {
            lockAll(index + 1, work);
        }
    }

    private static boolean comesBefore(long firstDeadline, long secondDeadline) {
        return firstDeadline - secondDeadline < 0;
    }

    private void waitNanos(long nanos) throws InterruptedException {
        long millis = nanos / 1000000L;
        int extraNanos = (int) (nanos % 1000000L);
        signal.wait(millis, extraNanos);
    }
}

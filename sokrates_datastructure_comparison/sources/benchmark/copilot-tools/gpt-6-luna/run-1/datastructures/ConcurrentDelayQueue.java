@ConcurrentDelayQueue.ThreadSafe
public final class ConcurrentDelayQueue<E> {
    @interface ThreadSafe {}

    private static final int SHARD_COUNT = 16;
    private static final long MAX_DELAY_NANOS = Long.MAX_VALUE / 4;

    private final Shard<E>[] shards;
    private final Object wakeup = new Object();
    private volatile long changeVersion;

    @SuppressWarnings("unchecked")
    public ConcurrentDelayQueue() {
        shards = (Shard<E>[]) new Shard<?>[SHARD_COUNT];
        for (int i = 0; i < SHARD_COUNT; i++) {
            shards[i] = new Shard<E>();
        }
    }

    public boolean offer(E element, long delayMillis) {
        if (element == null) {
            throw new NullPointerException("element");
        }

        long delayNanos;
        if (delayMillis <= 0) {
            delayNanos = 0;
        } else if (delayMillis > MAX_DELAY_NANOS / 1_000_000L) {
            delayNanos = MAX_DELAY_NANOS;
        } else {
            delayNanos = delayMillis * 1_000_000L;
        }

        Node<E> node = new Node<E>(element, System.nanoTime() + delayNanos);
        Shard<E> shard = shards[((int) Thread.currentThread().getId()) & (SHARD_COUNT - 1)];

        synchronized (shard) {
            Node<E> previous = null;
            Node<E> current = shard.head;
            while (current != null && !isEarlier(node.deadline, current.deadline)) {
                previous = current;
                current = current.next;
            }

            node.next = current;
            if (previous == null) {
                shard.head = node;
            } else {
                previous.next = node;
            }
        }

        signalChange();
        return true;
    }

    public void put(E element, long delayMillis) {
        offer(element, delayMillis);
    }

    public E take() throws InterruptedException {
        while (true) {
            long observedVersion;
            synchronized (wakeup) {
                observedVersion = changeVersion;
            }

            Snapshot<E> snapshot = inspect(true);
            if (snapshot.hasElement) {
                signalChange();
                return snapshot.element;
            }

            synchronized (wakeup) {
                if (changeVersion != observedVersion) {
                    continue;
                }

                if (!snapshot.hasDeadline) {
                    wakeup.wait();
                } else {
                    long remaining = snapshot.deadline - System.nanoTime();
                    if (remaining > 0) {
                        long millis = remaining / 1_000_000L;
                        int nanos = (int) (remaining % 1_000_000L);
                        wakeup.wait(millis, nanos);
                    }
                }
            }
        }
    }

    public E poll() {
        Snapshot<E> snapshot = inspect(true);
        if (snapshot.hasElement) {
            signalChange();
            return snapshot.element;
        }
        return null;
    }

    public E peek() {
        Snapshot<E> snapshot = inspect(false);
        return snapshot.hasDeadline ? snapshot.element : null;
    }

    public int size() {
        return withAllLocks(0, new LockedOperation<Integer>() {
            public Integer execute() {
                int count = 0;
                for (int i = 0; i < SHARD_COUNT; i++) {
                    for (Node<E> node = shards[i].head; node != null; node = node.next) {
                        count++;
                    }
                }
                return count;
            }
        });
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public boolean remove(final Object element) {
        if (element == null) {
            return false;
        }

        boolean removed = withAllLocks(0, new LockedOperation<Boolean>() {
            public Boolean execute() {
                for (int i = 0; i < SHARD_COUNT; i++) {
                    Node<E> previous = null;
                    Node<E> current = shards[i].head;
                    while (current != null) {
                        if (element.equals(current.element)) {
                            if (previous == null) {
                                shards[i].head = current.next;
                            } else {
                                previous.next = current.next;
                            }
                            return true;
                        }
                        previous = current;
                        current = current.next;
                    }
                }
                return false;
            }
        });

        if (removed) {
            signalChange();
        }
        return removed;
    }

    public void clear() {
        boolean changed = withAllLocks(0, new LockedOperation<Boolean>() {
            public Boolean execute() {
                boolean hadElements = false;
                for (int i = 0; i < SHARD_COUNT; i++) {
                    if (shards[i].head != null) {
                        hadElements = true;
                        shards[i].head = null;
                    }
                }
                return hadElements;
            }
        });

        if (changed) {
            signalChange();
        }
    }

    private Snapshot<E> inspect(final boolean removeIfExpired) {
        return withAllLocks(0, new LockedOperation<Snapshot<E>>() {
            public Snapshot<E> execute() {
                int selectedShard = -1;
                Node<E> earliest = null;

                for (int i = 0; i < SHARD_COUNT; i++) {
                    Node<E> head = shards[i].head;
                    if (head != null
                            && (earliest == null || isEarlier(head.deadline, earliest.deadline))) {
                        earliest = head;
                        selectedShard = i;
                    }
                }

                if (earliest == null) {
                    return new Snapshot<E>(false, false, null, 0);
                }

                if (removeIfExpired && earliest.deadline - System.nanoTime() <= 0) {
                    shards[selectedShard].head = earliest.next;
                    return new Snapshot<E>(true, true, earliest.element, earliest.deadline);
                }

                return new Snapshot<E>(false, true, earliest.element, earliest.deadline);
            }
        });
    }

    private void signalChange() {
        synchronized (wakeup) {
            changeVersion++;
            wakeup.notifyAll();
        }
    }

    private static boolean isEarlier(long first, long second) {
        return first - second < 0;
    }

    private <R> R withAllLocks(int index, LockedOperation<R> operation) {
        if (index == SHARD_COUNT) {
            return operation.execute();
        }
        synchronized (shards[index]) {
            return withAllLocks(index + 1, operation);
        }
    }

    private interface LockedOperation<R> {
        R execute();
    }

    private static final class Shard<T> {
        Node<T> head;
    }

    private static final class Node<T> {
        final T element;
        final long deadline;
        Node<T> next;

        Node(T element, long deadline) {
            this.element = element;
            this.deadline = deadline;
        }
    }

    private static final class Snapshot<T> {
        final boolean hasElement;
        final boolean hasDeadline;
        final T element;
        final long deadline;

        Snapshot(boolean hasElement, boolean hasDeadline, T element, long deadline) {
            this.hasElement = hasElement;
            this.hasDeadline = hasDeadline;
            this.element = element;
            this.deadline = deadline;
        }
    }
}

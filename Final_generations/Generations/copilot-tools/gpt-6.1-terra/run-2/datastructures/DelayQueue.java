@DelayQueue.ThreadSafe
public final class DelayQueue<E> {
    @interface ThreadSafe {}

    private static final int SHARD_COUNT = 32;
    private static final int MAX_ARRAY_SIZE = Integer.MAX_VALUE - 8;
    private static final long NANOS_PER_MILLI = 1_000_000L;
    private static final long MAX_DELAY_MILLIS =
            (Long.MAX_VALUE / 2) / NANOS_PER_MILLI;

    private static final int POLL = 0;
    private static final int PEEK = 1;
    private static final int SIZE = 2;

    private static final class Node {
        final Object value;
        final long deadline;

        Node(Object value, long deadline) {
            this.value = value;
            this.deadline = deadline;
        }
    }

    private static final class Shard {
        Node[] heap = new Node[16];
        int size;

        void add(Node node) {
            if (size == heap.length) {
                if (size == MAX_ARRAY_SIZE) {
                    throw new OutOfMemoryError("Delay queue shard is full");
                }
                int capacity = size <= MAX_ARRAY_SIZE / 2
                        ? size * 2 : MAX_ARRAY_SIZE;
                Node[] grown = new Node[capacity];
                System.arraycopy(heap, 0, grown, 0, size);
                heap = grown;
            }

            int index = size++;
            while (index > 0) {
                int parent = (index - 1) >>> 1;
                if (!earlier(node, heap[parent])) {
                    break;
                }
                heap[index] = heap[parent];
                index = parent;
            }
            heap[index] = node;
        }

        Node removeFirst() {
            Node first = heap[0];
            Node last = heap[--size];
            heap[size] = null;

            if (size != 0) {
                int index = 0;
                int half = size >>> 1;
                while (index < half) {
                    int child = (index << 1) + 1;
                    int right = child + 1;
                    if (right < size && earlier(heap[right], heap[child])) {
                        child = right;
                    }
                    if (!earlier(heap[child], last)) {
                        break;
                    }
                    heap[index] = heap[child];
                    index = child;
                }
                heap[index] = last;
            }
            return first;
        }
    }

    private static final class Result {
        Object value;
        long remainingNanos;
        long size;
        boolean empty;
    }

    private final Shard[] shards = new Shard[SHARD_COUNT];
    private final Object available = new Object();

    public DelayQueue() {
        for (int i = 0; i < shards.length; i++) {
            shards[i] = new Shard();
        }
    }

    /*
     * Delays are in milliseconds. Nonpositive delays are immediately
     * eligible. Null values and delays above MAX_DELAY_MILLIS are rejected.
     * Deadline comparisons assume no queued entry remains for 2^62
     * nanoseconds or longer.
     */
    public boolean offer(E value, long delayMillis) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        if (delayMillis > MAX_DELAY_MILLIS) {
            throw new IllegalArgumentException("delay is too large");
        }

        long delayNanos = delayMillis <= 0 ? 0 : delayMillis * NANOS_PER_MILLI;
        Node node = new Node(value, System.nanoTime() + delayNanos);
        int hash = Thread.currentThread().hashCode();
        hash ^= hash >>> 16;
        Shard shard = shards[hash & (SHARD_COUNT - 1)];

        synchronized (shard) {
            shard.add(node);
        }
        synchronized (available) {
            available.notifyAll();
        }
        return true;
    }

    /* Returns null if no entry is currently eligible. */
    @SuppressWarnings("unchecked")
    public E poll() {
        return (E) scan(0, POLL).value;
    }

    /* Returns the earliest entry, even if its delay has not expired. */
    @SuppressWarnings("unchecked")
    public E peek() {
        return (E) scan(0, PEEK).value;
    }

    /* Waits until an entry is eligible or the thread is interrupted. */
    @SuppressWarnings("unchecked")
    public E take() throws InterruptedException {
        synchronized (available) {
            while (true) {
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }
                Result result = scan(0, POLL);
                if (result.value != null) {
                    return (E) result.value;
                }
                if (result.empty) {
                    available.wait();
                } else {
                    long millis = result.remainingNanos / NANOS_PER_MILLI;
                    int nanos = (int) (result.remainingNanos % NANOS_PER_MILLI);
                    available.wait(millis, nanos);
                }
            }
        }
    }

    /* Returns a consistent snapshot of the number of entries. */
    public long size() {
        return scan(0, SIZE).size;
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    private static boolean earlier(Node a, Node b) {
        return a.deadline - b.deadline < 0;
    }

    private Result scan(int index, int operation) {
        if (index < shards.length) {
            synchronized (shards[index]) {
                return scan(index + 1, operation);
            }
        }

        Result result = new Result();
        if (operation == SIZE) {
            for (int i = 0; i < shards.length; i++) {
                result.size += shards[i].size;
            }
            return result;
        }

        int firstShard = -1;
        Node first = null;
        for (int i = 0; i < shards.length; i++) {
            if (shards[i].size != 0) {
                Node candidate = shards[i].heap[0];
                if (first == null || earlier(candidate, first)) {
                    first = candidate;
                    firstShard = i;
                }
            }
        }

        if (first == null) {
            result.empty = true;
            return result;
        }
        if (operation == PEEK) {
            result.value = first.value;
            return result;
        }

        long remaining = first.deadline - System.nanoTime();
        if (remaining <= 0) {
            result.value = shards[firstShard].removeFirst().value;
        } else {
            result.remainingNanos = remaining;
        }
        return result;
    }
}

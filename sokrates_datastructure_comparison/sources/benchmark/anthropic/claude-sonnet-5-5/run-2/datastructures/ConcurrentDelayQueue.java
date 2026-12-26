@ConcurrentDelayQueue.ThreadSafe
public class ConcurrentDelayQueue<E> {
    @interface ThreadSafe {}


    private static final int DEFAULT_SHARDS = 8;

    private static final class Entry<E> {
        final E item;
        final long deadline; // System.nanoTime based
        final long seq;

        Entry(E item, long deadline, long seq) {
            this.item = item;
            this.deadline = deadline;
            this.seq = seq;
        }
    }

    private static final class Shard<E> {
        private Entry<E>[] heap;
        private int size;
        private long seqCounter;

        @SuppressWarnings("unchecked")
        Shard() {
            heap = (Entry<E>[]) new Entry[16];
        }

        private static boolean less(Entry<?> a, Entry<?> b) {
            long d = a.deadline - b.deadline;
            if (d != 0) return d < 0;
            return a.seq < b.seq;
        }

        void add(E item, long deadline) {
            synchronized (this) {
                if (size == heap.length) {
                    @SuppressWarnings("unchecked")
                    Entry<E>[] n = (Entry<E>[]) new Entry[heap.length * 2];
                    for (int i = 0; i < size; i++) n[i] = heap[i];
                    heap = n;
                }
                Entry<E> e = new Entry<E>(item, deadline, seqCounter++);
                int k = size++;
                while (k > 0) {
                    int p = (k - 1) >>> 1;
                    if (less(e, heap[p])) {
                        heap[k] = heap[p];
                        k = p;
                    } else {
                        break;
                    }
                }
                heap[k] = e;
            }
        }

        Entry<E> peekHead() {
            synchronized (this) {
                return size == 0 ? null : heap[0];
            }
        }

        // Removes head if it is expired; otherwise returns null.
        Entry<E> removeIfExpired() {
            synchronized (this) {
                if (size == 0) return null;
                Entry<E> h = heap[0];
                if (h.deadline - System.nanoTime() > 0) return null;
                Entry<E> last = heap[--size];
                heap[size] = null;
                if (size > 0) {
                    int k = 0;
                    int half = size >>> 1;
                    while (k < half) {
                        int c = 2 * k + 1;
                        int r = c + 1;
                        if (r < size && less(heap[r], heap[c])) c = r;
                        if (less(heap[c], last)) {
                            heap[k] = heap[c];
                            k = c;
                        } else {
                            break;
                        }
                    }
                    heap[k] = last;
                }
                return h;
            }
        }

        int size() {
            synchronized (this) {
                return size;
            }
        }
    }

    private final Shard<E>[] shards;
    private final Object signal = new Object();
    private long version;           // guarded by signal
    private volatile int waiters;   // written under signal
    private volatile int rr;        // racy round-robin hint, only for distribution

    public ConcurrentDelayQueue() {
        this(DEFAULT_SHARDS);
    }

    @SuppressWarnings("unchecked")
    public ConcurrentDelayQueue(int shardCount) {
        if (shardCount < 1) throw new IllegalArgumentException("shardCount");
        shards = (Shard<E>[]) new Shard[shardCount];
        for (int i = 0; i < shardCount; i++) shards[i] = new Shard<E>();
    }

    /** Inserts an item that becomes available after delayNanos nanoseconds. Never blocks. */
    public void put(E item, long delayNanos) {
        if (item == null) throw new NullPointerException();
        if (delayNanos < 0) delayNanos = 0;
        if (delayNanos > Long.MAX_VALUE / 4) delayNanos = Long.MAX_VALUE / 4;
        long deadline = System.nanoTime() + delayNanos;
        int idx = (rr++ & Integer.MAX_VALUE) % shards.length;
        shards[idx].add(item, deadline);
        if (waiters > 0) {
            synchronized (signal) {
                version++;
                signal.notifyAll();
            }
        }
    }

    /** Same as put with a millisecond delay. */
    public void putMillis(E item, long delayMillis) {
        if (delayMillis < 0) delayMillis = 0;
        if (delayMillis > Long.MAX_VALUE / 4_000_000L) delayMillis = Long.MAX_VALUE / 4_000_000L;
        put(item, delayMillis * 1_000_000L);
    }

    /** Returns an expired item or null immediately if none is available. */
    public E poll() {
        while (true) {
            Shard<E> best = null;
            Entry<E> bestHead = null;
            for (int i = 0; i < shards.length; i++) {
                Entry<E> h = shards[i].peekHead();
                if (h != null && (bestHead == null || h.deadline - bestHead.deadline < 0
                        || (h.deadline == bestHead.deadline && h.seq < bestHead.seq))) {
                    bestHead = h;
                    best = shards[i];
                }
            }
            if (bestHead == null) return null;
            if (bestHead.deadline - System.nanoTime() > 0) return null;
            Entry<E> r = best.removeIfExpired();
            if (r != null) return r.item;
            // lost a race; rescan
        }
    }

    /** Blocks until an item's delay has expired and returns it. */
    public E take() throws InterruptedException {
        return await(false, 0L);
    }

    /** Waits up to timeoutNanos for an expired item; returns null on timeout. */
    public E poll(long timeoutNanos) throws InterruptedException {
        return await(true, timeoutNanos);
    }

    private E await(boolean timed, long timeoutNanos) throws InterruptedException {
        if (Thread.interrupted()) throw new InterruptedException();
        long end = 0;
        if (timed) {
            if (timeoutNanos < 0) timeoutNanos = 0;
            if (timeoutNanos > Long.MAX_VALUE / 4) timeoutNanos = Long.MAX_VALUE / 4;
            end = System.nanoTime() + timeoutNanos;
        }
        synchronized (signal) {
            waiters++;
        }
        try {
            while (true) {
                long v;
                synchronized (signal) {
                    v = version;
                }
                Shard<E> best = null;
                Entry<E> bestHead = null;
                for (int i = 0; i < shards.length; i++) {
                    Entry<E> h = shards[i].peekHead();
                    if (h != null && (bestHead == null || h.deadline - bestHead.deadline < 0
                            || (h.deadline == bestHead.deadline && h.seq < bestHead.seq))) {
                        bestHead = h;
                        best = shards[i];
                    }
                }
                long now = System.nanoTime();
                long wait = -1;
                if (bestHead != null) {
                    long rem = bestHead.deadline - now;
                    if (rem <= 0) {
                        Entry<E> r = best.removeIfExpired();
                        if (r != null) return r.item;
                        continue; // lost race; rescan
                    }
                    wait = rem;
                }
                if (timed) {
                    long remaining = end - now;
                    if (remaining <= 0) return null;
                    if (wait < 0 || remaining < wait) wait = remaining;
                }
                synchronized (signal) {
                    while (version == v) {
                        if (wait < 0) {
                            signal.wait();
                        } else {
                            if (wait <= 0) break;
                            long start = System.nanoTime();
                            signal.wait(wait / 1_000_000L, (int) (wait % 1_000_000L));
                            wait -= System.nanoTime() - start;
                        }
                    }
                }
            }
        } finally {
            synchronized (signal) {
                waiters--;
            }
        }
    }

    /** Total number of items (expired or not); weakly consistent under concurrent updates. */
    public int size() {
        int s = 0;
        for (int i = 0; i < shards.length; i++) s += shards[i].size();
        return s;
    }

    public boolean isEmpty() {
        return size() == 0;
    }
}

import java.lang.*;

@DelayQueueImpl.ThreadSafe
public class DelayQueueImpl {
    @interface ThreadSafe {}


    public static class DelayQueue<E> {

        private static final int SHARDS = 8;
        private static final long MAX_DELAY_NANOS = Long.MAX_VALUE / 4;

        private static final class Entry {
            final Object item;
            final long deadline;
            final long seq;

            Entry(Object item, long deadline, long seq) {
                this.item = item;
                this.deadline = deadline;
                this.seq = seq;
            }
        }

        private static final class Shard {
            final Object lock = new Object();
            Entry[] heap = new Entry[16];
            int n = 0;
            long seq = 0;
            volatile long minDeadline = 0;
            volatile int size = 0;

            private static boolean less(Entry a, Entry b) {
                long d = a.deadline - b.deadline;
                return d < 0 || (d == 0 && a.seq < b.seq);
            }

            // caller must hold lock
            void add(Entry e) {
                if (n == heap.length) {
                    Entry[] nh = new Entry[n * 2];
                    for (int i = 0; i < n; i++) nh[i] = heap[i];
                    heap = nh;
                }
                int k = n++;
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
                publish();
            }

            // caller must hold lock, n > 0
            Entry removeTop() {
                Entry top = heap[0];
                Entry last = heap[--n];
                heap[n] = null;
                if (n > 0) {
                    int k = 0;
                    int half = n >>> 1;
                    while (k < half) {
                        int c = 2 * k + 1;
                        int r = c + 1;
                        if (r < n && less(heap[r], heap[c])) c = r;
                        if (less(heap[c], last)) {
                            heap[k] = heap[c];
                            k = c;
                        } else {
                            break;
                        }
                    }
                    heap[k] = last;
                }
                publish();
                return top;
            }

            private void publish() {
                if (n > 0) minDeadline = heap[0].deadline;
                size = n;
            }
        }

        private final Shard[] shards = new Shard[SHARDS];

        // Wake-up coordination for blocked consumers.
        private final Object waitLock = new Object();
        private volatile int waiters = 0;     // modified under waitLock
        private volatile long version = 0;    // modified under waitLock

        public DelayQueue() {
            for (int i = 0; i < SHARDS; i++) shards[i] = new Shard();
        }

        /** Inserts an element that becomes available after delayMillis milliseconds. */
        public void put(E item, long delayMillis) {
            if (item == null) throw new NullPointerException();
            long delayNanos;
            if (delayMillis <= 0) {
                delayNanos = 0;
            } else if (delayMillis > MAX_DELAY_NANOS / 1000000L) {
                delayNanos = MAX_DELAY_NANOS;
            } else {
                delayNanos = delayMillis * 1000000L;
            }
            putNanos(item, delayNanos);
        }

        /** Inserts an element that becomes available after delayNanos nanoseconds. */
        public void putNanos(E item, long delayNanos) {
            if (item == null) throw new NullPointerException();
            if (delayNanos < 0) delayNanos = 0;
            if (delayNanos > MAX_DELAY_NANOS) delayNanos = MAX_DELAY_NANOS;
            long deadline = System.nanoTime() + delayNanos;
            int idx = (int) ((Thread.currentThread().getId() & 0x7fffffffL) % SHARDS);
            Shard s = shards[idx];
            synchronized (s.lock) {
                s.add(new Entry(item, deadline, s.seq++));
            }
            if (waiters > 0) {
                synchronized (waitLock) {
                    version++;
                    waitLock.notifyAll();
                }
            }
        }

        /** Retrieves and removes an expired element, or returns null if none is available now. */
        public E poll() {
            return scan(new long[2]);
        }

        /** Blocks until an element has expired and returns it. */
        public E take() throws InterruptedException {
            return await(false, 0);
        }

        /** Waits up to timeoutMillis for an expired element; returns null on timeout. */
        public E poll(long timeoutMillis) throws InterruptedException {
            long t;
            if (timeoutMillis <= 0) {
                if (Thread.interrupted()) throw new InterruptedException();
                return poll();
            }
            if (timeoutMillis > MAX_DELAY_NANOS / 1000000L) t = MAX_DELAY_NANOS;
            else t = timeoutMillis * 1000000L;
            return await(true, t);
        }

        /** Approximate number of elements (expired or not). */
        public int size() {
            int total = 0;
            for (int i = 0; i < SHARDS; i++) total += shards[i].size;
            return total;
        }

        public boolean isEmpty() {
            return size() == 0;
        }

        @SuppressWarnings("unchecked")
        private E scan(long[] next) {
            while (true) {
                int best = -1;
                long bestD = 0;
                for (int i = 0; i < SHARDS; i++) {
                    Shard s = shards[i];
                    if (s.size > 0) {
                        long d = s.minDeadline;
                        if (best == -1 || d - bestD < 0) {
                            best = i;
                            bestD = d;
                        }
                    }
                }
                if (best == -1) {
                    next[1] = 0;
                    return null;
                }
                if (bestD - System.nanoTime() <= 0) {
                    Shard s = shards[best];
                    synchronized (s.lock) {
                        if (s.n > 0 && s.heap[0].deadline - System.nanoTime() <= 0) {
                            return (E) s.removeTop().item;
                        }
                    }
                    continue; // state changed; rescan
                }
                next[0] = bestD;
                next[1] = 1;
                return null;
            }
        }

        private E await(boolean timed, long timeoutNanos) throws InterruptedException {
            if (Thread.interrupted()) throw new InterruptedException();
            long start = System.nanoTime();
            long[] next = new long[2];
            E r = scan(next);
            if (r != null) return r;

            synchronized (waitLock) {
                waiters++;
            }
            try {
                while (true) {
                    long v = version;
                    r = scan(next);
                    if (r != null) return r;
                    long now = System.nanoTime();
                    boolean infinite = true;
                    long wakeAt = 0;
                    if (next[1] == 1) {
                        infinite = false;
                        wakeAt = now + (next[0] - now);
                    }
                    if (timed) {
                        long remaining = timeoutNanos - (now - start);
                        if (remaining <= 0) return null;
                        long limit = now + remaining;
                        if (infinite || limit - wakeAt < 0) {
                            wakeAt = limit;
                            infinite = false;
                        }
                    }
                    synchronized (waitLock) {
                        while (version == v) {
                            if (infinite) {
                                waitLock.wait();
                            } else {
                                long rem = wakeAt - System.nanoTime();
                                if (rem <= 0) break;
                                waitLock.wait(rem / 1000000L, (int) (rem % 1000000L));
                            }
                        }
                    }
                }
            } finally {
                synchronized (waitLock) {
                    waiters--;
                }
            }
        }
    }

    public static void main(String[] args) throws Exception {
        final DelayQueue<String> q = new DelayQueue<String>();
        q.put("b", 200);
        q.put("a", 100);
        System.out.println(q.take());
        System.out.println(q.take());
    }
}

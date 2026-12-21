/**
 * An unbounded thread-safe delay queue. Delays are in nanoseconds from
 * the offer's clock reading; nonpositive delays are immediately eligible.
 * Null elements are prohibited. Equal deadlines have no guaranteed order.
 */
@DelayQueue.ThreadSafe
public final class DelayQueue<E> {
    @interface ThreadSafe {}

    private static final int STRIPES = 16;
    private static final int PEEK = 0;
    private static final int POLL = 1;
    private static final int SIZE = 2;
    private static final int CLEAR = 3;

    private static final class Node {
        final Object value;
        final long high;
        final long low;

        Node(Object value, long high, long low) {
            this.value = value;
            this.high = high;
            this.low = low;
        }
    }

    private static final class Stripe {
        Node[] heap = new Node[8];
        int size;

        void add(Node node) {
            if (size == heap.length) {
                int oldLength = heap.length;
                if (oldLength == 0x7fffffff) {
                    throw new OutOfMemoryError("delay queue stripe is too large");
                }
                int newLength = oldLength <= 0x7fffffff / 2
                        ? oldLength * 2 : 0x7fffffff;
                Node[] grown = new Node[newLength];
                for (int i = 0; i < size; i++) {
                    grown[i] = heap[i];
                }
                heap = grown;
            }
            int i = size++;
            while (i > 0) {
                int parent = (i - 1) >>> 1;
                if (compare(heap[parent], node) <= 0) {
                    break;
                }
                heap[i] = heap[parent];
                i = parent;
            }
            heap[i] = node;
        }

        Node removeFirst() {
            Node first = heap[0];
            Node last = heap[--size];
            heap[size] = null;
            if (size != 0) {
                int i = 0;
                int half = size >>> 1;
                while (i < half) {
                    int child = (i << 1) + 1;
                    int right = child + 1;
                    if (right < size && compare(heap[right], heap[child]) < 0) {
                        child = right;
                    }
                    if (compare(last, heap[child]) <= 0) {
                        break;
                    }
                    heap[i] = heap[child];
                    i = child;
                }
                heap[i] = last;
            }
            return first;
        }
    }

    private static final class Result {
        Node node;
        long count;
        // -1 means the queue is empty.
        long waitNanos = -1;
    }

    private final Stripe[] stripes = new Stripe[STRIPES];
    private final Object signal = new Object();
    private boolean clockInitialized;
    private long clockHigh;
    private long clockLow;

    public DelayQueue() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    private static int compareUnsigned(long a, long b) {
        long x = a ^ 0x8000000000000000L;
        long y = b ^ 0x8000000000000000L;
        return x < y ? -1 : (x == y ? 0 : 1);
    }

    private static int compare(long ah, long al, long bh, long bl) {
        if (ah != bh) {
            return ah < bh ? -1 : 1;
        }
        return compareUnsigned(al, bl);
    }

    private static int compare(Node a, Node b) {
        return compare(a.high, a.low, b.high, b.low);
    }

    // Called with signal held; extends nanoTime across unsigned wraparound.
    private void updateClock() {
        long now = System.nanoTime();
        if (clockInitialized && compareUnsigned(now, clockLow) < 0) {
            clockHigh++;
        }
        clockLow = now;
        clockInitialized = true;
    }

    public boolean offer(E element, long delayNanos) {
        if (element == null) {
            throw new NullPointerException("element");
        }
        long delay = delayNanos > 0 ? delayNanos : 0;
        Node node;
        synchronized (signal) {
            updateClock();
            long low = clockLow + delay;
            long high = clockHigh + (compareUnsigned(low, clockLow) < 0 ? 1 : 0);
            node = new Node(element, high, low);
        }

        int hash = Thread.currentThread().hashCode();
        hash ^= hash >>> 16;
        Stripe stripe = stripes[hash & (STRIPES - 1)];
        synchronized (stripe) {
            stripe.add(node);
        }
        synchronized (signal) {
            signal.notifyAll();
        }
        return true;
    }

    /** Returns the earliest element, whether or not its delay has elapsed. */
    public E peek() {
        Result result = new Result();
        accessAll(0, PEEK, result);
        return value(result.node);
    }

    /** Removes an eligible element, or returns null if none is eligible. */
    public E poll() {
        Result result = new Result();
        synchronized (signal) {
            accessAll(0, POLL, result);
        }
        return value(result.node);
    }

    /** Waits interruptibly for an eligible element and removes it. */
    public E take() throws InterruptedException {
        synchronized (signal) {
            while (true) {
                Result result = new Result();
                accessAll(0, POLL, result);
                if (result.node != null) {
                    return value(result.node);
                }
                if (result.waitNanos < 0) {
                    signal.wait();
                } else {
                    long millis = result.waitNanos / 1_000_000L;
                    int nanos = (int) (result.waitNanos % 1_000_000L);
                    signal.wait(millis, nanos);
                }
            }
        }
    }

    /** Returns the number of elements, saturated at the maximum int value. */
    public int size() {
        Result result = new Result();
        accessAll(0, SIZE, result);
        return result.count > 0x7fffffff ? 0x7fffffff : (int) result.count;
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        accessAll(0, CLEAR, new Result());
        synchronized (signal) {
            signal.notifyAll();
        }
    }

    @SuppressWarnings("unchecked")
    private E value(Node node) {
        return node == null ? null : (E) node.value;
    }

    private void accessAll(int index, int operation, Result result) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                accessAll(index + 1, operation, result);
            }
            return;
        }

        if (operation == SIZE || operation == CLEAR) {
            for (int i = 0; i < stripes.length; i++) {
                Stripe stripe = stripes[i];
                if (operation == SIZE) {
                    result.count += stripe.size;
                } else {
                    for (int j = 0; j < stripe.size; j++) {
                        stripe.heap[j] = null;
                    }
                    stripe.size = 0;
                }
            }
            return;
        }

        Stripe first = null;
        for (int i = 0; i < stripes.length; i++) {
            Stripe stripe = stripes[i];
            if (stripe.size != 0 &&
                    (first == null || compare(stripe.heap[0], first.heap[0]) < 0)) {
                first = stripe;
            }
        }
        if (first == null) {
            return;
        }
        Node node = first.heap[0];
        if (operation == PEEK) {
            result.node = node;
            return;
        }
        updateClock();
        if (compare(node.high, node.low, clockHigh, clockLow) <= 0) {
            result.node = first.removeFirst();
        } else {
            result.waitNanos = node.low - clockLow;
        }
    }
}

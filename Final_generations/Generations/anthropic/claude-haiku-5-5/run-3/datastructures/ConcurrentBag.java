@ConcurrentBag.ThreadSafe
public final class ConcurrentBag<T> {
    @interface ThreadSafe {}


    private static final int DEFAULT_SEGMENTS = 16;
    private static final int INITIAL_SEGMENT_CAPACITY = 8;

    /**
     * Storage stripe. Each segment is guarded by its own intrinsic monitor
     * (the segment object itself), so operations on different segments
     * proceed in parallel.
     */
    private static final class Segment {
        Object[] items = new Object[INITIAL_SEGMENT_CAPACITY];
        int size;
    }

    private final Segment[] segments;

    /**
     * Monitor used only for blocking removers when the whole bag is empty.
     * Lock ordering: waitMonitor may be held while acquiring segment monitors,
     * but a segment monitor is never held while acquiring waitMonitor.
     */
    private final Object waitMonitor = new Object();

    /** Number of threads currently inside remove(). Written only under waitMonitor. */
    private volatile int waiters;

    public ConcurrentBag() {
        this(DEFAULT_SEGMENTS);
    }

    public ConcurrentBag(int segmentCount) {
        if (segmentCount <= 0) {
            throw new IllegalArgumentException("segmentCount must be positive");
        }
        segments = new Segment[segmentCount];
        for (int i = 0; i < segmentCount; i++) {
            segments[i] = new Segment();
        }
    }

    /**
     * Adds an element to the bag. Never blocks beyond the short critical
     * section of a single segment. Null elements are rejected.
     */
    public void add(T element) {
        if (element == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Segment s = segments[homeIndex()];
        synchronized (s) {
            if (s.size == s.items.length) {
                Object[] bigger = new Object[s.items.length * 2];
                for (int i = 0; i < s.size; i++) {
                    bigger[i] = s.items[i];
                }
                s.items = bigger;
            }
            s.items[s.size++] = element;
        }
        // Wake blocked removers if any exist. The volatile read is safe:
        // if it observes zero waiters, any remover that increments later
        // will scan after this add has been published by the segment lock.
        if (waiters > 0) {
            synchronized (waitMonitor) {
                waitMonitor.notifyAll();
            }
        }
    }

    /**
     * Removes and returns an element, blocking while the bag is empty.
     * Policy: waits indefinitely until an element becomes available.
     * Throws InterruptedException if the calling thread is interrupted while waiting.
     */
    public T remove() throws InterruptedException {
        synchronized (waitMonitor) {
            waiters++;
            try {
                while (true) {
                    T x = tryRemoveOnce();
                    if (x != null) {
                        return x;
                    }
                    waitMonitor.wait();
                }
            } finally {
                waiters--;
            }
        }
    }

    /**
     * Non-blocking removal. Returns an element if one was found in any segment,
     * or null if the bag was observed empty during the scan.
     */
    public T tryRemove() {
        return tryRemoveOnce();
    }

    /**
     * Returns a consistent snapshot of the number of elements. All segment
     * monitors are acquired in index order, so the count reflects a single
     * point in time. This is an explicit snapshot operation and is the only
     * one that touches every segment at once.
     */
    public int size() {
        return sizeFrom(0);
    }

    /** Returns true if the snapshot size is zero. */
    public boolean isEmpty() {
        return size() == 0;
    }

    private int sizeFrom(int index) {
        if (index == segments.length) {
            return 0;
        }
        Segment s = segments[index];
        synchronized (s) {
            return s.size + sizeFrom(index + 1);
        }
    }

    private int homeIndex() {
        int h = System.identityHashCode(Thread.currentThread());
        return (h & 0x7fffffff) % segments.length;
    }

    /**
     * Scans all segments once, starting at the caller's home segment, and
     * removes one element from the first non-empty segment found.
     * Each segment is locked only for its own check-and-remove.
     */
    @SuppressWarnings("unchecked")
    private T tryRemoveOnce() {
        int start = homeIndex();
        int n = segments.length;
        for (int k = 0; k < n; k++) {
            Segment s = segments[(start + k) % n];
            synchronized (s) {
                if (s.size > 0) {
                    Object o = s.items[--s.size];
                    s.items[s.size] = null;
                    return (T) o;
                }
            }
        }
        return null;
    }
}

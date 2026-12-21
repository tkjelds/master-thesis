@PersistedScheduleContext.ThreadSafe
public final class PersistedScheduleContext {
    @interface ThreadSafe {}


    public interface ScheduleSink {
        void persist(ScheduleSnapshot snapshot);
    }

    public static final class ScheduleSnapshot {
        private final long revision;
        private final long[] ids;
        private final long[] starts;
        private final long[] ends;

        ScheduleSnapshot(long revision, long[] ids, long[] starts, long[] ends) {
            this.revision = revision;
            this.ids = ids;
            this.starts = starts;
            this.ends = ends;
        }

        public long revision() {
            return revision;
        }

        public int size() {
            return ids.length;
        }

        public long[] reservationIds() {
            return copyOf(ids);
        }

        public long[] starts() {
            return copyOf(starts);
        }

        public long[] ends() {
            return copyOf(ends);
        }

        private static long[] copyOf(long[] src) {
            long[] dst = new long[src.length];
            System.arraycopy(src, 0, dst, 0, src.length);
            return dst;
        }
    }

    public static final class ContextSnapshot {
        private final long committedRevision;
        private final long durableRevision;
        private final boolean flusherActive;
        private final Throwable failure;
        private final ScheduleSnapshot schedule;

        ContextSnapshot(long committedRevision, long durableRevision, boolean flusherActive,
                        Throwable failure, ScheduleSnapshot schedule) {
            this.committedRevision = committedRevision;
            this.durableRevision = durableRevision;
            this.flusherActive = flusherActive;
            this.failure = failure;
            this.schedule = schedule;
        }

        public long committedRevision() {
            return committedRevision;
        }

        public long durableRevision() {
            return durableRevision;
        }

        public boolean isFlusherActive() {
            return flusherActive;
        }

        public Throwable failure() {
            return failure;
        }

        public ScheduleSnapshot schedule() {
            return schedule;
        }
    }

    private final Object lock = new Object();
    private final ScheduleSink sink;

    // Guarded by lock. Reservations are kept sorted by start; they are non-overlapping.
    private long[] ids = new long[16];
    private long[] starts = new long[16];
    private long[] ends = new long[16];
    private int size;

    private long nextId = 1L;
    private long committedRevision;
    private long durableRevision;
    private boolean flusherActive;
    private Thread flusherThread;
    private RuntimeException failure;

    public PersistedScheduleContext(ScheduleSink sink) {
        if (sink == null) {
            throw new NullPointerException("sink");
        }
        this.sink = sink;
    }

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be less than end");
        }
        synchronized (lock) {
            checkNotFailedLocked();
            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision counter overflow");
            }
            if (nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("reservation id counter overflow");
            }
            int idx = lowerBoundLocked(start);
            if (idx < size && starts[idx] < end) {
                return -1L;
            }
            if (idx > 0 && ends[idx - 1] > start) {
                return -1L;
            }
            if (size == starts.length) {
                growLocked();
            }
            System.arraycopy(starts, idx, starts, idx + 1, size - idx);
            System.arraycopy(ends, idx, ends, idx + 1, size - idx);
            System.arraycopy(ids, idx, ids, idx + 1, size - idx);
            long id = nextId++;
            starts[idx] = start;
            ends[idx] = end;
            ids[idx] = id;
            size++;
            committedRevision++;
            return id;
        }
    }

    public boolean cancel(long reservationId) {
        synchronized (lock) {
            checkNotFailedLocked();
            int idx = -1;
            for (int i = 0; i < size; i++) {
                if (ids[i] == reservationId) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) {
                return false;
            }
            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision counter overflow");
            }
            int tail = size - idx - 1;
            System.arraycopy(starts, idx + 1, starts, idx, tail);
            System.arraycopy(ends, idx + 1, ends, idx, tail);
            System.arraycopy(ids, idx + 1, ids, idx, tail);
            size--;
            committedRevision++;
            return true;
        }
    }

    public void flush() throws InterruptedException {
        long target;
        synchronized (lock) {
            if (flusherThread == Thread.currentThread()) {
                throw new IllegalStateException("sink must not flush recursively");
            }
            target = committedRevision;
            while (true) {
                if (durableRevision >= target) {
                    return;
                }
                if (failure != null) {
                    throw failure;
                }
                if (!flusherActive) {
                    flusherActive = true;
                    flusherThread = Thread.currentThread();
                    break;
                }
                lock.wait();
            }
        }

        runFlusher(target);

        synchronized (lock) {
            if (durableRevision >= target) {
                return;
            }
            if (failure != null) {
                throw failure;
            }
        }
    }

    public ContextSnapshot snapshot() {
        synchronized (lock) {
            return new ContextSnapshot(committedRevision, durableRevision, flusherActive,
                    failure, copyLocked());
        }
    }

    private void runFlusher(long target) {
        RuntimeException persistFailure = null;
        try {
            while (true) {
                ScheduleSnapshot snap;
                synchronized (lock) {
                    if (durableRevision >= target) {
                        return;
                    }
                    snap = copyLocked();
                }
                try {
                    sink.persist(snap);
                } catch (RuntimeException e) {
                    persistFailure = e;
                    return;
                }
                synchronized (lock) {
                    if (snap.revision() > durableRevision) {
                        durableRevision = snap.revision();
                    }
                }
            }
        } finally {
            synchronized (lock) {
                if (persistFailure != null && failure == null) {
                    failure = persistFailure;
                }
                flusherActive = false;
                flusherThread = null;
                lock.notifyAll();
            }
        }
    }

    private void checkNotFailedLocked() {
        if (failure != null) {
            throw new IllegalStateException("persistence has failed", failure);
        }
    }

    private int lowerBoundLocked(long start) {
        int lo = 0;
        int hi = size;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (starts[mid] < start) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private void growLocked() {
        int newCap = starts.length * 2;
        long[] n1 = new long[newCap];
        long[] n2 = new long[newCap];
        long[] n3 = new long[newCap];
        System.arraycopy(starts, 0, n1, 0, size);
        System.arraycopy(ends, 0, n2, 0, size);
        System.arraycopy(ids, 0, n3, 0, size);
        starts = n1;
        ends = n2;
        ids = n3;
    }

    private ScheduleSnapshot copyLocked() {
        long[] c1 = new long[size];
        long[] c2 = new long[size];
        long[] c3 = new long[size];
        System.arraycopy(ids, 0, c1, 0, size);
        System.arraycopy(starts, 0, c2, 0, size);
        System.arraycopy(ends, 0, c3, 0, size);
        return new ScheduleSnapshot(committedRevision, c1, c2, c3);
    }
}

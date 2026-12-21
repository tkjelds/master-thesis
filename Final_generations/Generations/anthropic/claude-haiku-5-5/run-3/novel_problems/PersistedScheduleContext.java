@PersistedScheduleContext.ThreadSafe
public final class PersistedScheduleContext {
    @interface ThreadSafe {}


    public interface ScheduleSink {
        void persist(ScheduleSnapshot snapshot);
    }

    public static final class ScheduleSnapshot {
        private final long revision;
        private final long committedRevision;
        private final long durableRevision;
        private final boolean flusherActive;
        private final RuntimeException failure;
        private final long[] ids;
        private final long[] starts;
        private final long[] ends;

        ScheduleSnapshot(long revision, long committedRevision, long durableRevision,
                         boolean flusherActive, RuntimeException failure,
                         long[] ids, long[] starts, long[] ends) {
            this.revision = revision;
            this.committedRevision = committedRevision;
            this.durableRevision = durableRevision;
            this.flusherActive = flusherActive;
            this.failure = failure;
            this.ids = ids;
            this.starts = starts;
            this.ends = ends;
        }

        public long revision() { return revision; }
        public long committedRevision() { return committedRevision; }
        public long durableRevision() { return durableRevision; }
        public boolean isFlusherActive() { return flusherActive; }
        public RuntimeException failure() { return failure; }
        public int size() { return ids.length; }
        public long[] reservationIds() { return ids.clone(); }
        public long[] reservationStarts() { return starts.clone(); }
        public long[] reservationEnds() { return ends.clone(); }
    }

    private final Object lock = new Object();
    private final ScheduleSink sink;

    private long committedRevision;
    private long durableRevision;
    private long nextId = 1;

    // Sorted by start; reservations are pairwise non-overlapping.
    private long[] starts = new long[8];
    private long[] ends = new long[8];
    private long[] ids = new long[8];
    private int count;

    private boolean flushing;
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
            int idx = lowerBoundLocked(start);
            if (idx < count && starts[idx] < end) {
                return -1;
            }
            if (idx > 0 && ends[idx - 1] > start) {
                return -1;
            }
            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision counter exhausted");
            }
            if (nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("reservation id counter exhausted");
            }
            long id = nextId++;
            ensureCapacityLocked(count + 1);
            System.arraycopy(starts, idx, starts, idx + 1, count - idx);
            System.arraycopy(ends, idx, ends, idx + 1, count - idx);
            System.arraycopy(ids, idx, ids, idx + 1, count - idx);
            starts[idx] = start;
            ends[idx] = end;
            ids[idx] = id;
            count++;
            committedRevision++;
            return id;
        }
    }

    public boolean cancel(long reservationId) {
        if (reservationId <= 0) {
            throw new IllegalArgumentException("reservationId must be positive");
        }
        synchronized (lock) {
            checkNotFailedLocked();
            int idx = -1;
            for (int i = 0; i < count; i++) {
                if (ids[i] == reservationId) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) {
                return false;
            }
            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision counter exhausted");
            }
            int tail = count - idx - 1;
            System.arraycopy(starts, idx + 1, starts, idx, tail);
            System.arraycopy(ends, idx + 1, ends, idx, tail);
            System.arraycopy(ids, idx + 1, ids, idx, tail);
            count--;
            committedRevision++;
            return true;
        }
    }

    public void flush() throws InterruptedException {
        long target;
        synchronized (lock) {
            target = committedRevision;
        }
        while (true) {
            ScheduleSnapshot snap;
            synchronized (lock) {
                while (true) {
                    if (durableRevision >= target) {
                        return;
                    }
                    if (failure != null) {
                        throw failure;
                    }
                    if (!flushing) {
                        break;
                    }
                    if (flusherThread == Thread.currentThread()) {
                        throw new IllegalStateException("recursive flush from sink is not permitted");
                    }
                    lock.wait();
                }
                flushing = true;
                flusherThread = Thread.currentThread();
                snap = buildSnapshotLocked();
            }
            persistClaimed(snap);
        }
    }

    public ScheduleSnapshot snapshot() {
        synchronized (lock) {
            return buildSnapshotLocked();
        }
    }

    private void persistClaimed(ScheduleSnapshot snap) {
        boolean completed = false;
        RuntimeException fail = null;
        try {
            sink.persist(snap);
            completed = true;
        } catch (RuntimeException e) {
            fail = e;
        } finally {
            synchronized (lock) {
                if (completed) {
                    if (snap.revision > durableRevision) {
                        durableRevision = snap.revision;
                    }
                } else if (failure == null) {
                    failure = (fail != null)
                            ? fail
                            : new IllegalStateException("sink terminated with an error");
                }
                flushing = false;
                flusherThread = null;
                lock.notifyAll();
            }
        }
    }

    // Caller must hold lock.
    private void checkNotFailedLocked() {
        if (failure != null) {
            throw new IllegalStateException("persistence has failed", failure);
        }
    }

    // Caller must hold lock.
    private ScheduleSnapshot buildSnapshotLocked() {
        long[] idCopy = new long[count];
        long[] startCopy = new long[count];
        long[] endCopy = new long[count];
        System.arraycopy(ids, 0, idCopy, 0, count);
        System.arraycopy(starts, 0, startCopy, 0, count);
        System.arraycopy(ends, 0, endCopy, 0, count);
        return new ScheduleSnapshot(committedRevision, committedRevision, durableRevision,
                flushing, failure, idCopy, startCopy, endCopy);
    }

    // Caller must hold lock.
    private int lowerBoundLocked(long start) {
        int lo = 0;
        int hi = count;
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

    // Caller must hold lock.
    private void ensureCapacityLocked(int needed) {
        if (needed <= starts.length) {
            return;
        }
        int newCap = Math.max(needed, starts.length * 2);
        long[] ns = new long[newCap];
        long[] ne = new long[newCap];
        long[] ni = new long[newCap];
        System.arraycopy(starts, 0, ns, 0, count);
        System.arraycopy(ends, 0, ne, 0, count);
        System.arraycopy(ids, 0, ni, 0, count);
        starts = ns;
        ends = ne;
        ids = ni;
    }
}

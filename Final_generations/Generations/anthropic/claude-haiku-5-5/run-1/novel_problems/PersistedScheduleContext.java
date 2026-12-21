@PersistedScheduleContext.ThreadSafe
public final class PersistedScheduleContext {
    @interface ThreadSafe {}


    public interface ScheduleSink {
        void persist(ScheduleSnapshot snapshot);
    }

    public static final class ScheduleSnapshot {
        private final long revision;
        private final long durableRevision;
        private final boolean flusherActive;
        private final RuntimeException failure;
        private final long[] reservationIds;
        private final long[] starts;
        private final long[] ends;

        private ScheduleSnapshot(long revision, long durableRevision, boolean flusherActive,
                                 RuntimeException failure, long[] reservationIds,
                                 long[] starts, long[] ends) {
            this.revision = revision;
            this.durableRevision = durableRevision;
            this.flusherActive = flusherActive;
            this.failure = failure;
            this.reservationIds = reservationIds;
            this.starts = starts;
            this.ends = ends;
        }

        public long revision() {
            return revision;
        }

        public long durableRevision() {
            return durableRevision;
        }

        public boolean isFlusherActive() {
            return flusherActive;
        }

        public RuntimeException failure() {
            return failure;
        }

        public int size() {
            return reservationIds.length;
        }

        public long[] reservationIds() {
            return reservationIds.clone();
        }

        public long[] starts() {
            return starts.clone();
        }

        public long[] ends() {
            return ends.clone();
        }
    }

    private static final class Reservation {
        final long id;
        final long start;
        final long end;

        Reservation(long id, long start, long end) {
            this.id = id;
            this.start = start;
            this.end = end;
        }
    }

    private final ScheduleSink sink;
    private final Object lock = new Object();

    // Guarded by lock.
    private Reservation[] byStart = new Reservation[4];
    private Reservation[] byId = new Reservation[4];
    private int size;
    private long nextId = 1;
    private long committedRevision;
    private long durableRevision;
    private boolean flusherActive;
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
            int idx = lowerBoundStartLocked(start);
            if (idx < size && byStart[idx].start < end) {
                return -1;
            }
            if (idx > 0 && byStart[idx - 1].end > start) {
                return -1;
            }
            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision counter overflow");
            }
            if (nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("reservation id counter overflow");
            }
            long id = nextId++;
            Reservation r = new Reservation(id, start, end);
            ensureCapacityLocked();
            System.arraycopy(byStart, idx, byStart, idx + 1, size - idx);
            byStart[idx] = r;
            byId[size] = r; // ids are increasing, so appending keeps byId sorted
            size++;
            committedRevision++;
            return id;
        }
    }

    public boolean cancel(long reservationId) {
        synchronized (lock) {
            checkNotFailedLocked();
            if (reservationId <= 0) {
                return false;
            }
            int bi = findIdIndexLocked(reservationId);
            if (bi < 0) {
                return false;
            }
            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision counter overflow");
            }
            Reservation r = byId[bi];
            int si = lowerBoundStartLocked(r.start);
            System.arraycopy(byId, bi + 1, byId, bi, size - bi - 1);
            byId[size - 1] = null;
            System.arraycopy(byStart, si + 1, byStart, si, size - si - 1);
            byStart[size - 1] = null;
            size--;
            committedRevision++;
            return true;
        }
    }

    public void flush() throws InterruptedException {
        long target;
        synchronized (lock) {
            target = committedRevision;
            while (true) {
                if (durableRevision >= target) {
                    return;
                }
                if (failure != null) {
                    throw new IllegalStateException("persistence failed", failure);
                }
                if (!flusherActive) {
                    break;
                }
                lock.wait();
            }
            flusherActive = true;
        }
        runFlusher(target);
    }

    public ScheduleSnapshot snapshot() {
        synchronized (lock) {
            return copyLocked();
        }
    }

    private void runFlusher(long target) {
        ScheduleSnapshot snap;
        synchronized (lock) {
            snap = copyLocked();
        }

        boolean ok = false;
        RuntimeException failed = null;
        Error err = null;
        try {
            sink.persist(snap);
            ok = true;
        } catch (RuntimeException e) {
            failed = e;
        } catch (Error e) {
            err = e;
        }

        boolean reachedTarget;
        synchronized (lock) {
            if (ok) {
                if (snap.revision > durableRevision) {
                    durableRevision = snap.revision;
                }
            } else if (failure == null) {
                failure = (failed != null)
                        ? failed
                        : new IllegalStateException("sink failed", err);
            }
            flusherActive = false;
            reachedTarget = durableRevision >= target;
            lock.notifyAll();
        }

        if (err != null) {
            throw err;
        }
        if (ok || reachedTarget) {
            return;
        }
        throw failed;
    }

    // Must be called while holding lock.
    private ScheduleSnapshot copyLocked() {
        long[] ids = new long[size];
        long[] s = new long[size];
        long[] e = new long[size];
        for (int i = 0; i < size; i++) {
            Reservation r = byStart[i];
            ids[i] = r.id;
            s[i] = r.start;
            e[i] = r.end;
        }
        return new ScheduleSnapshot(committedRevision, durableRevision, flusherActive,
                failure, ids, s, e);
    }

    // Must be called while holding lock.
    private void checkNotFailedLocked() {
        if (failure != null) {
            throw new IllegalStateException("persistence failed", failure);
        }
    }

    // Must be called while holding lock. Returns first index with start >= x.
    private int lowerBoundStartLocked(long x) {
        int lo = 0;
        int hi = size;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (byStart[mid].start < x) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    // Must be called while holding lock. Returns index or negative value if absent.
    private int findIdIndexLocked(long id) {
        int lo = 0;
        int hi = size - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            long midId = byId[mid].id;
            if (midId < id) {
                lo = mid + 1;
            } else if (midId > id) {
                hi = mid - 1;
            } else {
                return mid;
            }
        }
        return -(lo + 1);
    }

    // Must be called while holding lock.
    private void ensureCapacityLocked() {
        if (size == byStart.length) {
            int newLen = byStart.length * 2;
            Reservation[] ns = new Reservation[newLen];
            Reservation[] ni = new Reservation[newLen];
            System.arraycopy(byStart, 0, ns, 0, size);
            System.arraycopy(byId, 0, ni, 0, size);
            byStart = ns;
            byId = ni;
        }
    }
}

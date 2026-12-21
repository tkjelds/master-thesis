import java.io.Serializable;

interface ScheduleSink {
    void persist(ScheduleSnapshot snapshot);
}

@ScheduleSnapshot.ThreadSafe
final class ScheduleSnapshot {
    @interface ThreadSafe {}

    private final long[] starts;
    private final long[] ends;
    private final long[] ids;
    private final long committedRevision;
    private final long durableRevision;
    private final boolean flusherActive;
    private final RuntimeException failure;

    ScheduleSnapshot(long[] starts, long[] ends, long[] ids, long committedRevision,
                     long durableRevision, boolean flusherActive, RuntimeException failure) {
        this.starts = starts;
        this.ends = ends;
        this.ids = ids;
        this.committedRevision = committedRevision;
        this.durableRevision = durableRevision;
        this.flusherActive = flusherActive;
        this.failure = failure;
    }

    public int size() {
        return ids.length;
    }

    public long startAt(int i) {
        return starts[i];
    }

    public long endAt(int i) {
        return ends[i];
    }

    public long idAt(int i) {
        return ids[i];
    }

    public long[] getStarts() {
        return starts.clone();
    }

    public long[] getEnds() {
        return ends.clone();
    }

    public long[] getIds() {
        return ids.clone();
    }

    public long getRevision() {
        return committedRevision;
    }

    public long getCommittedRevision() {
        return committedRevision;
    }

    public long getDurableRevision() {
        return durableRevision;
    }

    public boolean isFlusherActive() {
        return flusherActive;
    }

    public RuntimeException getFailure() {
        return failure;
    }
}

@PersistedScheduleContext.ThreadSafe
public class PersistedScheduleContext {
    @interface ThreadSafe {}

    private final Object lock = new Object();
    private final ScheduleSink sink;

    // guarded by lock; sorted by start
    private long[] starts = new long[8];
    private long[] ends = new long[8];
    private long[] ids = new long[8];
    private int count = 0;

    private long nextId = 1;
    private long committedRevision = 0;
    private long durableRevision = 0;
    private boolean flusherActive = false;
    private Thread flusherThread = null;
    private RuntimeException failure = null;

    public PersistedScheduleContext(ScheduleSink sink) {
        if (sink == null) {
            throw new NullPointerException("sink");
        }
        this.sink = sink;
    }

    private void checkFailureLocked() {
        if (failure != null) {
            throw new IllegalStateException("persistence failed", failure);
        }
    }

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be < end");
        }
        synchronized (lock) {
            checkFailureLocked();
            if (committedRevision == Long.MAX_VALUE || nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("counter overflow");
            }
            // first index with starts[idx] >= start
            int lo = 0, hi = count;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (starts[mid] < start) {
                    lo = mid + 1;
                } else {
                    hi = mid;
                }
            }
            if (lo > 0 && ends[lo - 1] > start) {
                return -1;
            }
            if (lo < count && starts[lo] < end) {
                return -1;
            }
            if (count == starts.length) {
                int n = count * 2;
                long[] ns = new long[n];
                long[] ne = new long[n];
                long[] ni = new long[n];
                System.arraycopy(starts, 0, ns, 0, count);
                System.arraycopy(ends, 0, ne, 0, count);
                System.arraycopy(ids, 0, ni, 0, count);
                starts = ns;
                ends = ne;
                ids = ni;
            }
            System.arraycopy(starts, lo, starts, lo + 1, count - lo);
            System.arraycopy(ends, lo, ends, lo + 1, count - lo);
            System.arraycopy(ids, lo, ids, lo + 1, count - lo);
            long id = nextId++;
            starts[lo] = start;
            ends[lo] = end;
            ids[lo] = id;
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
            checkFailureLocked();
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
                throw new IllegalStateException("revision overflow");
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

    private ScheduleSnapshot copyLocked(boolean flusher) {
        long[] s = new long[count];
        long[] e = new long[count];
        long[] i = new long[count];
        System.arraycopy(starts, 0, s, 0, count);
        System.arraycopy(ends, 0, e, 0, count);
        System.arraycopy(ids, 0, i, 0, count);
        return new ScheduleSnapshot(s, e, i, committedRevision, durableRevision, flusher, failure);
    }

    public ScheduleSnapshot snapshot() {
        synchronized (lock) {
            return copyLocked(flusherActive);
        }
    }

    public void flush() throws InterruptedException {
        final long target;
        synchronized (lock) {
            if (flusherActive && flusherThread == Thread.currentThread()) {
                throw new IllegalStateException("recursive flush from sink");
            }
            target = committedRevision;
        }
        while (true) {
            ScheduleSnapshot toPersist;
            synchronized (lock) {
                while (true) {
                    if (durableRevision >= target) {
                        return;
                    }
                    if (failure != null) {
                        throw failure;
                    }
                    if (!flusherActive) {
                        break;
                    }
                    lock.wait();
                }
                flusherActive = true;
                flusherThread = Thread.currentThread();
                toPersist = copyLocked(true);
            }
            boolean done = false;
            try {
                sink.persist(toPersist);
                synchronized (lock) {
                    if (toPersist.getRevision() > durableRevision) {
                        durableRevision = toPersist.getRevision();
                    }
                    flusherActive = false;
                    flusherThread = null;
                    done = true;
                    lock.notifyAll();
                }
            } catch (RuntimeException ex) {
                synchronized (lock) {
                    if (failure == null) {
                        failure = ex;
                    }
                    flusherActive = false;
                    flusherThread = null;
                    done = true;
                    lock.notifyAll();
                }
                synchronized (lock) {
                    if (durableRevision >= target) {
                        return;
                    }
                }
                throw ex;
            } finally {
                if (!done) {
                    synchronized (lock) {
                        flusherActive = false;
                        flusherThread = null;
                        lock.notifyAll();
                    }
                }
            }
        }
    }
}

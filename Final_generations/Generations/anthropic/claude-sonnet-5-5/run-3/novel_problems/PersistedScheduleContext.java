import java.lang.reflect.Array;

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

    public long[] getStarts() {
        return starts.clone();
    }

    public long[] getEnds() {
        return ends.clone();
    }

    public long[] getIds() {
        return ids.clone();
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
            throw new IllegalStateException("Persistence failed", failure);
        }
    }

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be < end");
        }
        synchronized (lock) {
            checkFailureLocked();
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
            int idx = lo;
            if (idx < count && starts[idx] < end) {
                return -1;
            }
            if (idx > 0 && ends[idx - 1] > start) {
                return -1;
            }
            if (committedRevision == Long.MAX_VALUE || nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("Counter overflow");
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
            int move = count - idx;
            if (move > 0) {
                System.arraycopy(starts, idx, starts, idx + 1, move);
                System.arraycopy(ends, idx, ends, idx + 1, move);
                System.arraycopy(ids, idx, ids, idx + 1, move);
            }
            long id = nextId++;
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
                throw new IllegalStateException("Counter overflow");
            }
            int move = count - idx - 1;
            if (move > 0) {
                System.arraycopy(starts, idx + 1, starts, idx, move);
                System.arraycopy(ends, idx + 1, ends, idx, move);
                System.arraycopy(ids, idx + 1, ids, idx, move);
            }
            count--;
            committedRevision++;
            return true;
        }
    }

    private ScheduleSnapshot buildLocked() {
        long[] s = new long[count];
        long[] e = new long[count];
        long[] i = new long[count];
        System.arraycopy(starts, 0, s, 0, count);
        System.arraycopy(ends, 0, e, 0, count);
        System.arraycopy(ids, 0, i, 0, count);
        return new ScheduleSnapshot(s, e, i, committedRevision, durableRevision,
                flusherActive, failure);
    }

    public void flush() throws InterruptedException {
        final long target;
        synchronized (lock) {
            if (flusherActive && flusherThread == Thread.currentThread()) {
                throw new IllegalStateException("Recursive flush");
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
                toPersist = buildLocked();
            }
            boolean success = false;
            RuntimeException thrown = null;
            try {
                sink.persist(toPersist);
                success = true;
            } catch (RuntimeException ex) {
                thrown = ex;
            } finally {
                synchronized (lock) {
                    if (success) {
                        if (toPersist.getCommittedRevision() > durableRevision) {
                            durableRevision = toPersist.getCommittedRevision();
                        }
                    } else if (thrown != null) {
                        if (failure == null) {
                            failure = thrown;
                        }
                    }
                    flusherActive = false;
                    flusherThread = null;
                    lock.notifyAll();
                }
            }
            if (thrown != null) {
                synchronized (lock) {
                    if (durableRevision >= target) {
                        return;
                    }
                    throw failure;
                }
            }
        }
    }

    public ScheduleSnapshot snapshot() {
        synchronized (lock) {
            return buildLocked();
        }
    }
}

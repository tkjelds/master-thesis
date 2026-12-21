import java.util.Arrays;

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

    public long[] starts() {
        return starts.clone();
    }

    public long[] ends() {
        return ends.clone();
    }

    public long[] ids() {
        return ids.clone();
    }

    public long revision() {
        return committedRevision;
    }

    public long committedRevision() {
        return committedRevision;
    }

    public long durableRevision() {
        return durableRevision;
    }

    public boolean flusherActive() {
        return flusherActive;
    }

    public RuntimeException failure() {
        return failure;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("ScheduleSnapshot{committed=").append(committedRevision)
                .append(", durable=").append(durableRevision)
                .append(", flusherActive=").append(flusherActive)
                .append(", failure=").append(failure)
                .append(", reservations=[");
        for (int i = 0; i < ids.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(ids[i]).append(":[").append(starts[i]).append(',').append(ends[i]).append(')');
        }
        return sb.append("]}").toString();
    }
}

@PersistedScheduleContext.ThreadSafe
public class PersistedScheduleContext {
    @interface ThreadSafe {}

    private final Object lock = new Object();
    private final ScheduleSink sink;

    // Sorted by start; guarded by lock.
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
            throw new IllegalArgumentException("sink must not be null");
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
            throw new IllegalArgumentException("start must be less than end");
        }
        synchronized (lock) {
            checkFailureLocked();
            // first index with starts[idx] > start
            int lo = 0, hi = count;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (starts[mid] > start) {
                    hi = mid;
                } else {
                    lo = mid + 1;
                }
            }
            int idx = lo;
            if (idx > 0 && ends[idx - 1] > start) {
                return -1;
            }
            if (idx < count && starts[idx] < end) {
                return -1;
            }
            if (committedRevision == Long.MAX_VALUE || nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("counter overflow");
            }
            if (count == starts.length) {
                int n = count * 2;
                starts = Arrays.copyOf(starts, n);
                ends = Arrays.copyOf(ends, n);
                ids = Arrays.copyOf(ids, n);
            }
            System.arraycopy(starts, idx, starts, idx + 1, count - idx);
            System.arraycopy(ends, idx, ends, idx + 1, count - idx);
            System.arraycopy(ids, idx, ids, idx + 1, count - idx);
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

    private ScheduleSnapshot copyLocked() {
        return new ScheduleSnapshot(
                Arrays.copyOf(starts, count),
                Arrays.copyOf(ends, count),
                Arrays.copyOf(ids, count),
                committedRevision, durableRevision, flusherActive, failure);
    }

    public ScheduleSnapshot snapshot() {
        synchronized (lock) {
            return copyLocked();
        }
    }

    public void flush() throws InterruptedException {
        Thread me = Thread.currentThread();
        ScheduleSnapshot toPersist;
        synchronized (lock) {
            final long target = committedRevision;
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
                if (flusherThread == me) {
                    throw new IllegalStateException("recursive flush from sink");
                }
                lock.wait();
            }
            // claim the flusher role
            flusherActive = true;
            flusherThread = me;
            toPersist = copyLocked();
        }

        boolean completed = false;
        try {
            sink.persist(toPersist);
            completed = true;
        } catch (RuntimeException e) {
            synchronized (lock) {
                if (failure == null) {
                    failure = e;
                }
                flusherActive = false;
                flusherThread = null;
                lock.notifyAll();
                throw failure;
            }
        } finally {
            if (!completed) {
                synchronized (lock) {
                    if (flusherActive && flusherThread == me) {
                        flusherActive = false;
                        flusherThread = null;
                    }
                    lock.notifyAll();
                }
            }
        }

        synchronized (lock) {
            if (toPersist.committedRevision() > durableRevision) {
                durableRevision = toPersist.committedRevision();
            }
            flusherActive = false;
            flusherThread = null;
            lock.notifyAll();
        }
    }
}

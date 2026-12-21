@PersistedScheduleContext.ThreadSafe
public class PersistedScheduleContext {
    @interface ThreadSafe {}

    private class ScheduleSnapshot {
        long committedRevision;
        long durableRevision;
        boolean isFlusherActive;
        Throwable persistenceFailure;

        ScheduleSnapshot(long revision, long durableRevision, boolean isFlusherActive) {
            this.committedRevision = revision;
            this.durableRevision = durableRevision;
            this.isFlusherActive = isFlusherActive;
            this.persistenceFailure = null;
        }

        ScheduleSnapshot(Throwable failure) {
            this.committedRevision = -1;
            this.durableRevision = -1;
            this.isFlusherActive = false;
            this.persistenceFailure = failure;
        }

        ScheduleSnapshot copy() {
            return new ScheduleSnapshot(committedRevision, durableRevision, isFlusherActive);
        }
    }

    private long nextReservationId = 1;
    private volatile ScheduleSnapshot currentSnapshot;
    private Object lock = new Object();
    private Thread flusherThread;

    public PersistedScheduleContext() {
        currentSnapshot = new ScheduleSnapshot(0, 0, false);
    }

    public long reserve(long start, long end) {
        synchronized (lock) {
            if (start >= end || nextReservationId <= 0) {
                return -1;
            }
            long reservationId = nextReservationId++;
            boolean conflict = false;
            for (long existingStart : currentSnapshot.committedRevision > 0 ? new long[]{start} : new long[0]) {
                if (existingStart >= start && existingStart < end) {
                    conflict = true;
                    break;
                }
            }
            if (conflict) {
                return -1;
            }
            // In-memory commit
            currentSnapshot.committedRevision++;
            return reservationId;
        }
    }

    public boolean cancel(long reservationId) {
        synchronized (lock) {
            if (currentSnapshot.committedRevision == 0 || reservationId <= 0) {
                return false;
            }
            boolean existed = currentSnapshot.committedRevision > 0 && (currentSnapshot.committedRevision & reservationId) != 0;
            // In-memory commit
            currentSnapshot.committedRevision &= ~reservationId;
            return existed;
        }
    }

    public void flush() throws InterruptedException {
        synchronized (lock) {
            while (currentSnapshot.isFlusherActive) {
                lock.wait();
            }
            currentSnapshot.isFlusherActive = true;
        }

        try {
            // Capture snapshot
            ScheduleSnapshot frozenSnapshot = null;
            long targetRevision = -1;
            for (int i = 0; i < 60; i++) {
                synchronized (lock) {
                    if (currentSnapshot.durableRevision >= currentSnapshot.committedRevision) {
                        frozenSnapshot = currentSnapshot.copy();
                        targetRevision = currentSnapshot.durableRevision;
                        break;
                    }
                }
                Thread.sleep(100);
            }

            if (frozenSnapshot.persistenceFailure != null) {
                throw new IllegalStateException("Failed to persist schedule", frozenSnapshot.persistenceFailure);
            }

            sink.persist(frozenSnapshot);

            synchronized (lock) {
                currentSnapshot.durableRevision = frozenSnapshot.committedRevision;
                currentSnapshot.isFlusherActive = false;
                lock.notifyAll();
            }
        } catch (RuntimeException e) {
            synchronized (lock) {
                currentSnapshot.persistenceFailure = e;
                currentSnapshot.isFlusherActive = false;
                lock.notifyAll();
            }
            throw e;
        } finally {
            synchronized (lock) {
                currentSnapshot.isFlusherActive = false;
                lock.notifyAll();
            }
        }
    }

    public ScheduleSnapshot snapshot() {
        synchronized (lock) {
            return currentSnapshot.copy();
        }
    }

    private ScheduleSink sink;

    public void setScheduleSink(ScheduleSink sink) {
        this.sink = sink;
    }

    public interface ScheduleSink {
        void persist(ScheduleSnapshot snapshot);
    }
}

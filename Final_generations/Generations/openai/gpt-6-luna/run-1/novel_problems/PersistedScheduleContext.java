@PersistedScheduleContext.ThreadSafe
public final class PersistedScheduleContext {
    @interface ThreadSafe {}

    public interface ScheduleSink {
        void persist(ScheduleSnapshot snapshot);
    }

    public static final class ScheduleSnapshot {
        private final long[] reservationIds;
        private final long[] starts;
        private final long[] ends;
        private final long committedRevision;
        private final long durableRevision;
        private final boolean flusherActive;
        private final RuntimeException failure;

        private ScheduleSnapshot(
                long[] reservationIds,
                long[] starts,
                long[] ends,
                long committedRevision,
                long durableRevision,
                boolean flusherActive,
                RuntimeException failure) {
            this.reservationIds = copyOf(reservationIds);
            this.starts = copyOf(starts);
            this.ends = copyOf(ends);
            this.committedRevision = committedRevision;
            this.durableRevision = durableRevision;
            this.flusherActive = flusherActive;
            this.failure = failure;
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

        public int size() {
            return reservationIds.length;
        }

        public long getReservationId(int index) {
            return reservationIds[index];
        }

        public long getStart(int index) {
            return starts[index];
        }

        public long getEnd(int index) {
            return ends[index];
        }

        public long[] getReservationIds() {
            return copyOf(reservationIds);
        }

        public long[] getStarts() {
            return copyOf(starts);
        }

        public long[] getEnds() {
            return copyOf(ends);
        }

        private static long[] copyOf(long[] source) {
            long[] copy = new long[source.length];
            for (int i = 0; i < source.length; i++) {
                copy[i] = source[i];
            }
            return copy;
        }
    }

    private final Object monitor = new Object();
    private final ScheduleSink sink;

    // Reservations are kept in ascending order of start time.
    private long[] reservationIds = new long[0];
    private long[] starts = new long[0];
    private long[] ends = new long[0];

    private long committedRevision;
    private long durableRevision;
    private long nextReservationId = 1L;
    private boolean reservationIdsExhausted;
    private boolean flusherActive;
    private RuntimeException persistenceFailure;

    public PersistedScheduleContext(ScheduleSink sink) {
        if (sink == null) {
            throw new IllegalArgumentException("sink must not be null");
        }
        this.sink = sink;
    }

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be less than end");
        }

        synchronized (monitor) {
            throwIfPersistenceFailed();

            int insertionIndex = 0;
            while (insertionIndex < starts.length && starts[insertionIndex] < start) {
                insertionIndex++;
            }

            if (insertionIndex > 0 && ends[insertionIndex - 1] > start) {
                return -1L;
            }
            if (insertionIndex < starts.length && starts[insertionIndex] < end) {
                return -1L;
            }

            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("committed revision counter exhausted");
            }
            if (reservationIdsExhausted) {
                throw new IllegalStateException("reservation ID counter exhausted");
            }

            long id = nextReservationId;
            int newLength = reservationIds.length + 1;
            long[] newIds = new long[newLength];
            long[] newStarts = new long[newLength];
            long[] newEnds = new long[newLength];

            for (int i = 0; i < insertionIndex; i++) {
                newIds[i] = reservationIds[i];
                newStarts[i] = starts[i];
                newEnds[i] = ends[i];
            }
            newIds[insertionIndex] = id;
            newStarts[insertionIndex] = start;
            newEnds[insertionIndex] = end;
            for (int i = insertionIndex; i < reservationIds.length; i++) {
                newIds[i + 1] = reservationIds[i];
                newStarts[i + 1] = starts[i];
                newEnds[i + 1] = ends[i];
            }

            reservationIds = newIds;
            starts = newStarts;
            ends = newEnds;
            committedRevision++;

            if (id == Long.MAX_VALUE) {
                reservationIdsExhausted = true;
            } else {
                nextReservationId = id + 1L;
            }
            return id;
        }
    }

    public boolean cancel(long reservationId) {
        if (reservationId <= 0L) {
            throw new IllegalArgumentException("reservation ID must be positive");
        }

        synchronized (monitor) {
            throwIfPersistenceFailed();

            int index = -1;
            for (int i = 0; i < reservationIds.length; i++) {
                if (reservationIds[i] == reservationId) {
                    index = i;
                    break;
                }
            }
            if (index < 0) {
                return false;
            }

            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("committed revision counter exhausted");
            }

            int newLength = reservationIds.length - 1;
            long[] newIds = new long[newLength];
            long[] newStarts = new long[newLength];
            long[] newEnds = new long[newLength];

            for (int i = 0; i < index; i++) {
                newIds[i] = reservationIds[i];
                newStarts[i] = starts[i];
                newEnds[i] = ends[i];
            }
            for (int i = index + 1; i < reservationIds.length; i++) {
                newIds[i - 1] = reservationIds[i];
                newStarts[i - 1] = starts[i];
                newEnds[i - 1] = ends[i];
            }

            reservationIds = newIds;
            starts = newStarts;
            ends = newEnds;
            committedRevision++;
            return true;
        }
    }

    public void flush() throws InterruptedException {
        final long targetRevision;

        synchronized (monitor) {
            targetRevision = committedRevision;

            for (;;) {
                if (durableRevision >= targetRevision) {
                    return;
                }
                if (persistenceFailure != null) {
                    throw persistenceFailure;
                }
                if (!flusherActive) {
                    flusherActive = true;
                    break;
                }
                monitor.wait();
            }
        }

        try {
            for (;;) {
                ScheduleSnapshot work;

                synchronized (monitor) {
                    if (durableRevision >= targetRevision) {
                        return;
                    }
                    if (persistenceFailure != null) {
                        throw persistenceFailure;
                    }

                    work = new ScheduleSnapshot(
                            reservationIds,
                            starts,
                            ends,
                            committedRevision,
                            durableRevision,
                            flusherActive,
                            persistenceFailure);
                }

                try {
                    sink.persist(work);
                } catch (RuntimeException failure) {
                    RuntimeException retainedFailure;
                    synchronized (monitor) {
                        if (persistenceFailure == null) {
                            persistenceFailure = failure;
                        }
                        retainedFailure = persistenceFailure;
                        monitor.notifyAll();
                    }
                    throw retainedFailure;
                }

                synchronized (monitor) {
                    if (work.getRevision() > durableRevision) {
                        durableRevision = work.getRevision();
                    }
                    monitor.notifyAll();
                }
            }
        } finally {
            synchronized (monitor) {
                flusherActive = false;
                monitor.notifyAll();
            }
        }
    }

    public ScheduleSnapshot snapshot() {
        synchronized (monitor) {
            return new ScheduleSnapshot(
                    reservationIds,
                    starts,
                    ends,
                    committedRevision,
                    durableRevision,
                    flusherActive,
                    persistenceFailure);
        }
    }

    private void throwIfPersistenceFailed() {
        if (persistenceFailure != null) {
            throw new IllegalStateException(
                    "persistence has failed", persistenceFailure);
        }
    }
}

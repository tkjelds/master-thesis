@PersistedScheduleContext.ThreadSafe
public final class PersistedScheduleContext {
    @interface ThreadSafe {}

    public interface ScheduleSink {
        void persist(ScheduleSnapshot snapshot);
    }

    public static final class Reservation {
        private final long id;
        private final long start;
        private final long end;

        private Reservation(long id, long start, long end) {
            this.id = id;
            this.start = start;
            this.end = end;
        }

        public long getId() {
            return id;
        }

        public long getStart() {
            return start;
        }

        public long getEnd() {
            return end;
        }
    }

    public static final class ScheduleSnapshot {
        private final Reservation[] reservations;
        private final long committedRevision;
        private final long durableRevision;
        private final boolean flushing;
        private final RuntimeException failure;

        private ScheduleSnapshot(
                Reservation[] reservations,
                long committedRevision,
                long durableRevision,
                boolean flushing,
                RuntimeException failure) {
            this.reservations = reservations;
            this.committedRevision = committedRevision;
            this.durableRevision = durableRevision;
            this.flushing = flushing;
            this.failure = failure;
        }

        public int getReservationCount() {
            return reservations.length;
        }

        public Reservation reservationAt(int index) {
            return reservations[index];
        }

        public Reservation[] getReservations() {
            Reservation[] copy = new Reservation[reservations.length];
            for (int i = 0; i < reservations.length; i++) {
                Reservation reservation = reservations[i];
                copy[i] = new Reservation(
                        reservation.id, reservation.start, reservation.end);
            }
            return copy;
        }

        public long getCommittedRevision() {
            return committedRevision;
        }

        public long getDurableRevision() {
            return durableRevision;
        }

        public boolean isFlushing() {
            return flushing;
        }

        public RuntimeException getFailure() {
            return failure;
        }
    }

    private final Object monitor = new Object();
    private final ScheduleSink sink;

    // Reservations are kept sorted by start time.
    private long[] ids = new long[0];
    private long[] starts = new long[0];
    private long[] ends = new long[0];

    private long lastReservationId;
    private long committedRevision;
    private long durableRevision;
    private boolean flushing;
    private RuntimeException failure;

    public PersistedScheduleContext(ScheduleSink sink) {
        if (sink == null) {
            throw new IllegalArgumentException("sink must not be null");
        }
        this.sink = sink;
    }

    /**
     * Commits a reservation in memory. Returns -1 if it conflicts with an
     * existing reservation.
     */
    public long reserve(long start, long end) {
        synchronized (monitor) {
            throwIfPersistenceFailed();

            if (start >= end) {
                throw new IllegalArgumentException("start must be less than end");
            }

            int insertionPoint = 0;
            while (insertionPoint < starts.length
                    && starts[insertionPoint] < start) {
                insertionPoint++;
            }

            if (insertionPoint > 0 && ends[insertionPoint - 1] > start) {
                return -1L;
            }
            if (insertionPoint < starts.length
                    && starts[insertionPoint] < end) {
                return -1L;
            }

            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("committed revision overflow");
            }
            if (lastReservationId == Long.MAX_VALUE) {
                throw new IllegalStateException("reservation ID overflow");
            }

            long newId = lastReservationId + 1L;
            int newLength = starts.length + 1;
            long[] newIds = new long[newLength];
            long[] newStarts = new long[newLength];
            long[] newEnds = new long[newLength];

            for (int i = 0; i < insertionPoint; i++) {
                newIds[i] = ids[i];
                newStarts[i] = starts[i];
                newEnds[i] = ends[i];
            }

            newIds[insertionPoint] = newId;
            newStarts[insertionPoint] = start;
            newEnds[insertionPoint] = end;

            for (int i = insertionPoint; i < starts.length; i++) {
                newIds[i + 1] = ids[i];
                newStarts[i + 1] = starts[i];
                newEnds[i + 1] = ends[i];
            }

            ids = newIds;
            starts = newStarts;
            ends = newEnds;
            lastReservationId = newId;
            committedRevision++;
            return newId;
        }
    }

    /**
     * Removes an existing reservation and commits the change in memory.
     */
    public boolean cancel(long reservationId) {
        synchronized (monitor) {
            throwIfPersistenceFailed();

            if (reservationId <= 0L) {
                throw new IllegalArgumentException("reservation ID must be positive");
            }

            int index = -1;
            for (int i = 0; i < ids.length; i++) {
                if (ids[i] == reservationId) {
                    index = i;
                    break;
                }
            }

            if (index < 0) {
                return false;
            }
            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("committed revision overflow");
            }

            int newLength = ids.length - 1;
            long[] newIds = new long[newLength];
            long[] newStarts = new long[newLength];
            long[] newEnds = new long[newLength];

            for (int oldIndex = 0, newIndex = 0;
                    oldIndex < ids.length;
                    oldIndex++) {
                if (oldIndex != index) {
                    newIds[newIndex] = ids[oldIndex];
                    newStarts[newIndex] = starts[oldIndex];
                    newEnds[newIndex] = ends[oldIndex];
                    newIndex++;
                }
            }

            ids = newIds;
            starts = newStarts;
            ends = newEnds;
            committedRevision++;
            return true;
        }
    }

    /**
     * Persists a complete schedule snapshot. Waiting for another flusher is
     * interruptible; an interrupted waiter does not alter the flusher claim.
     */
    public void flush() throws InterruptedException {
        final long targetRevision;

        synchronized (monitor) {
            targetRevision = committedRevision;

            while (true) {
                if (durableRevision >= targetRevision) {
                    return;
                }
                if (failure != null) {
                    throw failure;
                }
                if (!flushing) {
                    flushing = true;
                    break;
                }
                monitor.wait();
            }
        }

        try {
            while (true) {
                ScheduleSnapshot toPersist;

                synchronized (monitor) {
                    if (durableRevision >= targetRevision) {
                        return;
                    }
                    if (failure != null) {
                        throw failure;
                    }
                    toPersist = snapshotLocked();
                }

                try {
                    sink.persist(toPersist);
                } catch (RuntimeException persistFailure) {
                    RuntimeException retainedFailure;
                    synchronized (monitor) {
                        if (failure == null) {
                            failure = persistFailure;
                        }
                        retainedFailure = failure;
                    }
                    throw retainedFailure;
                }

                synchronized (monitor) {
                    long persistedRevision = toPersist.getCommittedRevision();
                    if (persistedRevision > durableRevision) {
                        durableRevision = persistedRevision;
                    }
                    monitor.notifyAll();

                    if (durableRevision >= targetRevision) {
                        return;
                    }
                }
            }
        } finally {
            synchronized (monitor) {
                flushing = false;
                monitor.notifyAll();
            }
        }
    }

    /**
     * Returns a coherent, detached view of the current context state.
     */
    public ScheduleSnapshot snapshot() {
        synchronized (monitor) {
            return snapshotLocked();
        }
    }

    private void throwIfPersistenceFailed() {
        if (failure != null) {
            throw new IllegalStateException(
                    "persistence has failed", failure);
        }
    }

    private ScheduleSnapshot snapshotLocked() {
        Reservation[] copiedReservations = new Reservation[ids.length];
        for (int i = 0; i < ids.length; i++) {
            copiedReservations[i] =
                    new Reservation(ids[i], starts[i], ends[i]);
        }

        return new ScheduleSnapshot(
                copiedReservations,
                committedRevision,
                durableRevision,
                flushing,
                failure);
    }
}

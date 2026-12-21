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
        private final boolean flushing;
        private final RuntimeException persistenceFailure;
        private final long[] reservationIds;
        private final long[] starts;
        private final long[] ends;

        private ScheduleSnapshot(
                long revision,
                long committedRevision,
                long durableRevision,
                boolean flushing,
                RuntimeException persistenceFailure,
                long[] sourceIds,
                long[] sourceStarts,
                long[] sourceEnds,
                int count) {
            this.revision = revision;
            this.committedRevision = committedRevision;
            this.durableRevision = durableRevision;
            this.flushing = flushing;
            this.persistenceFailure = persistenceFailure;

            this.reservationIds = new long[count];
            this.starts = new long[count];
            this.ends = new long[count];
            for (int i = 0; i < count; i++) {
                this.reservationIds[i] = sourceIds[i];
                this.starts[i] = sourceStarts[i];
                this.ends[i] = sourceEnds[i];
            }
        }

        public long revision() {
            return revision;
        }

        public long committedRevision() {
            return committedRevision;
        }

        public long durableRevision() {
            return durableRevision;
        }

        public boolean isFlushing() {
            return flushing;
        }

        public RuntimeException persistenceFailure() {
            return persistenceFailure;
        }

        public int reservationCount() {
            return reservationIds.length;
        }

        public long reservationIdAt(int index) {
            return reservationIds[index];
        }

        public long startAt(int index) {
            return starts[index];
        }

        public long endAt(int index) {
            return ends[index];
        }
    }

    private final Object monitor = new Object();
    private final ScheduleSink sink;

    // Reservations are kept sorted by start time.
    private long[] reservationIds = new long[8];
    private long[] starts = new long[8];
    private long[] ends = new long[8];
    private int reservationCount;

    private long nextReservationId = 1L;
    private boolean reservationIdsExhausted;

    private long committedRevision;
    private long durableRevision;
    private boolean flushing;
    private RuntimeException persistenceFailure;

    public PersistedScheduleContext(ScheduleSink sink) {
        if (sink == null) {
            throw new IllegalArgumentException("sink must not be null");
        }
        this.sink = sink;
    }

    /**
     * Adds a reservation, returning -1 if it conflicts with an existing one.
     */
    public long reserve(long start, long end) {
        synchronized (monitor) {
            throwIfPersistenceFailed();

            if (start >= end) {
                throw new IllegalArgumentException("start must be less than end");
            }

            int position = 0;
            while (position < reservationCount && starts[position] < start) {
                position++;
            }

            if ((position > 0 && ends[position - 1] > start)
                    || (position < reservationCount && starts[position] < end)) {
                return -1L;
            }

            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("committed revision exhausted");
            }
            if (reservationIdsExhausted) {
                throw new IllegalStateException("reservation IDs exhausted");
            }

            ensureCapacity(reservationCount + 1);

            long id = nextReservationId;
            for (int i = reservationCount; i > position; i--) {
                reservationIds[i] = reservationIds[i - 1];
                starts[i] = starts[i - 1];
                ends[i] = ends[i - 1];
            }

            reservationIds[position] = id;
            starts[position] = start;
            ends[position] = end;
            reservationCount++;

            if (nextReservationId == Long.MAX_VALUE) {
                reservationIdsExhausted = true;
            } else {
                nextReservationId++;
            }
            committedRevision++;
            return id;
        }
    }

    /**
     * Removes the reservation with the given ID, if it exists.
     */
    public boolean cancel(long reservationId) {
        synchronized (monitor) {
            throwIfPersistenceFailed();

            if (reservationId <= 0L) {
                throw new IllegalArgumentException("reservation ID must be positive");
            }

            int index = 0;
            while (index < reservationCount && reservationIds[index] != reservationId) {
                index++;
            }
            if (index == reservationCount) {
                return false;
            }

            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("committed revision exhausted");
            }

            for (int i = index; i < reservationCount - 1; i++) {
                reservationIds[i] = reservationIds[i + 1];
                starts[i] = starts[i + 1];
                ends[i] = ends[i + 1];
            }
            reservationCount--;
            committedRevision++;
            return true;
        }
    }

    /**
     * Persists a complete schedule snapshot covering the revision committed
     * when this call begins. Waiting for another flusher is interruptible.
     */
    public void flush() throws InterruptedException {
        final long targetRevision;

        synchronized (monitor) {
            targetRevision = committedRevision;

            for (;;) {
                if (durableRevision >= targetRevision) {
                    return;
                }
                throwIfPersistenceFailed();

                if (!flushing) {
                    flushing = true;
                    break;
                }
                monitor.wait();
            }
        }

        try {
            for (;;) {
                ScheduleSnapshot toPersist;

                synchronized (monitor) {
                    if (durableRevision >= targetRevision) {
                        return;
                    }
                    throwIfPersistenceFailed();

                    toPersist = new ScheduleSnapshot(
                            committedRevision,
                            committedRevision,
                            durableRevision,
                            flushing,
                            persistenceFailure,
                            reservationIds,
                            starts,
                            ends,
                            reservationCount);
                }

                try {
                    sink.persist(toPersist);
                } catch (RuntimeException failure) {
                    synchronized (monitor) {
                        if (persistenceFailure == null) {
                            persistenceFailure = failure;
                        }
                        monitor.notifyAll();
                    }
                    throw persistenceFailure;
                }

                synchronized (monitor) {
                    // Only the active flusher can advance durability, and sink
                    // calls are therefore serialized in revision order.
                    durableRevision = toPersist.committedRevision();
                    monitor.notifyAll();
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
     * Returns a coherent, detached view of the current schedule and status.
     */
    public ScheduleSnapshot snapshot() {
        synchronized (monitor) {
            return new ScheduleSnapshot(
                    committedRevision,
                    committedRevision,
                    durableRevision,
                    flushing,
                    persistenceFailure,
                    reservationIds,
                    starts,
                    ends,
                    reservationCount);
        }
    }

    private void throwIfPersistenceFailed() {
        if (persistenceFailure != null) {
            throw new IllegalStateException("schedule persistence has failed",
                    persistenceFailure);
        }
    }

    private void ensureCapacity(int required) {
        if (required <= reservationIds.length) {
            return;
        }

        int oldCapacity = reservationIds.length;
        int newCapacity = oldCapacity == 0 ? 1 : oldCapacity;
        while (newCapacity < required) {
            if (newCapacity > Integer.MAX_VALUE / 2) {
                newCapacity = Integer.MAX_VALUE;
            } else {
                newCapacity *= 2;
            }
            if (newCapacity < required && newCapacity == Integer.MAX_VALUE) {
                throw new IllegalStateException("reservation capacity exhausted");
            }
        }

        long[] newIds = new long[newCapacity];
        long[] newStarts = new long[newCapacity];
        long[] newEnds = new long[newCapacity];
        for (int i = 0; i < reservationCount; i++) {
            newIds[i] = reservationIds[i];
            newStarts[i] = starts[i];
            newEnds[i] = ends[i];
        }

        reservationIds = newIds;
        starts = newStarts;
        ends = newEnds;
    }
}

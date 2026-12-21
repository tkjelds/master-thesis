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
        private final boolean flushing;
        private final RuntimeException persistenceFailure;

        private ScheduleSnapshot(
                long[] reservationIds,
                long[] starts,
                long[] ends,
                int count,
                long committedRevision,
                long durableRevision,
                boolean flushing,
                RuntimeException persistenceFailure) {
            this.reservationIds = new long[count];
            this.starts = new long[count];
            this.ends = new long[count];
            for (int i = 0; i < count; i++) {
                this.reservationIds[i] = reservationIds[i];
                this.starts[i] = starts[i];
                this.ends[i] = ends[i];
            }
            this.committedRevision = committedRevision;
            this.durableRevision = durableRevision;
            this.flushing = flushing;
            this.persistenceFailure = persistenceFailure;
        }

        public int reservationCount() {
            return reservationIds.length;
        }

        public long reservationIdAt(int index) {
            return reservationIds[index];
        }

        public long reservationStartAt(int index) {
            return starts[index];
        }

        public long reservationEndAt(int index) {
            return ends[index];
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
    }

    private final Object stateMonitor = new Object();
    private final ScheduleSink sink;

    private long[] reservationIds = new long[8];
    private long[] starts = new long[8];
    private long[] ends = new long[8];
    private int size;

    private long nextReservationId = 1;
    private boolean reservationIdsExhausted;
    private long committedRevision;
    private long durableRevision;
    private boolean flushing;
    private RuntimeException persistenceFailure;

    public PersistedScheduleContext(ScheduleSink sink) {
        if (sink == null) {
            throw new NullPointerException("sink");
        }
        this.sink = sink;
    }

    public long reserve(long start, long end) {
        synchronized (stateMonitor) {
            ensurePersistenceHealthy();
            if (start >= end) {
                throw new IllegalArgumentException("start must be less than end");
            }

            int insertionIndex = 0;
            while (insertionIndex < size && starts[insertionIndex] < start) {
                insertionIndex++;
            }

            if (insertionIndex > 0 && ends[insertionIndex - 1] > start) {
                return -1;
            }
            if (insertionIndex < size && starts[insertionIndex] < end) {
                return -1;
            }

            ensureRevisionCanAdvance();
            if (reservationIdsExhausted) {
                throw new IllegalStateException("Reservation ID counter overflow");
            }
            ensureCapacity(size + 1);

            long id = nextReservationId;
            for (int i = size; i > insertionIndex; i--) {
                reservationIds[i] = reservationIds[i - 1];
                starts[i] = starts[i - 1];
                ends[i] = ends[i - 1];
            }
            reservationIds[insertionIndex] = id;
            starts[insertionIndex] = start;
            ends[insertionIndex] = end;
            size++;

            if (id == Long.MAX_VALUE) {
                reservationIdsExhausted = true;
            } else {
                nextReservationId = id + 1;
            }
            committedRevision++;
            return id;
        }
    }

    public boolean cancel(long reservationId) {
        synchronized (stateMonitor) {
            ensurePersistenceHealthy();
            if (reservationId <= 0) {
                throw new IllegalArgumentException("reservationId must be positive");
            }

            int index = 0;
            while (index < size && reservationIds[index] != reservationId) {
                index++;
            }
            if (index == size) {
                return false;
            }

            ensureRevisionCanAdvance();
            for (int i = index; i < size - 1; i++) {
                reservationIds[i] = reservationIds[i + 1];
                starts[i] = starts[i + 1];
                ends[i] = ends[i + 1];
            }
            size--;
            committedRevision++;
            return true;
        }
    }

    public void flush() throws InterruptedException {
        long targetRevision;
        synchronized (stateMonitor) {
            targetRevision = committedRevision;
            while (true) {
                if (durableRevision >= targetRevision) {
                    return;
                }
                if (persistenceFailure != null) {
                    throw persistenceFailure;
                }
                if (!flushing) {
                    flushing = true;
                    break;
                }
                stateMonitor.wait();
            }
        }

        runFlusher(targetRevision);
    }

    public ScheduleSnapshot snapshot() {
        synchronized (stateMonitor) {
            return copySnapshot(committedRevision);
        }
    }

    private void runFlusher(long targetRevision) {
        try {
            while (true) {
                ScheduleSnapshot snapshot;
                long snapshotRevision;

                synchronized (stateMonitor) {
                    if (durableRevision >= targetRevision) {
                        return;
                    }
                    if (persistenceFailure != null) {
                        throw persistenceFailure;
                    }
                    snapshotRevision = committedRevision;
                    snapshot = copySnapshot(snapshotRevision);
                }

                try {
                    sink.persist(snapshot);
                } catch (RuntimeException failure) {
                    synchronized (stateMonitor) {
                        if (persistenceFailure == null) {
                            persistenceFailure = failure;
                        }
                        if (durableRevision >= targetRevision) {
                            return;
                        }
                        throw persistenceFailure;
                    }
                }

                synchronized (stateMonitor) {
                    if (snapshotRevision > durableRevision) {
                        durableRevision = snapshotRevision;
                    }
                    stateMonitor.notifyAll();
                }
            }
        } finally {
            synchronized (stateMonitor) {
                flushing = false;
                stateMonitor.notifyAll();
            }
        }
    }

    private ScheduleSnapshot copySnapshot(long snapshotCommittedRevision) {
        return new ScheduleSnapshot(
                reservationIds,
                starts,
                ends,
                size,
                snapshotCommittedRevision,
                durableRevision,
                flushing,
                persistenceFailure);
    }

    private void ensurePersistenceHealthy() {
        if (persistenceFailure != null) {
            throw new IllegalStateException("Persistence has failed", persistenceFailure);
        }
    }

    private void ensureRevisionCanAdvance() {
        if (committedRevision == Long.MAX_VALUE) {
            throw new IllegalStateException("Committed revision counter overflow");
        }
    }

    private void ensureCapacity(int requiredCapacity) {
        if (requiredCapacity <= reservationIds.length) {
            return;
        }

        int newCapacity = reservationIds.length * 2;
        if (newCapacity < requiredCapacity) {
            newCapacity = requiredCapacity;
        }

        long[] newReservationIds = new long[newCapacity];
        long[] newStarts = new long[newCapacity];
        long[] newEnds = new long[newCapacity];
        for (int i = 0; i < size; i++) {
            newReservationIds[i] = reservationIds[i];
            newStarts[i] = starts[i];
            newEnds[i] = ends[i];
        }
        reservationIds = newReservationIds;
        starts = newStarts;
        ends = newEnds;
    }
}

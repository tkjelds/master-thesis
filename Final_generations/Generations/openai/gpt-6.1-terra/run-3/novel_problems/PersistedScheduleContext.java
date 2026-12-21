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

        public Reservation[] getReservations() {
            Reservation[] copy = new Reservation[reservations.length];
            for (int i = 0; i < reservations.length; i++) {
                copy[i] = reservations[i];
            }
            return copy;
        }

        public int getReservationCount() {
            return reservations.length;
        }

        public Reservation getReservation(int index) {
            return reservations[index];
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

    private static final long MAX_COUNTER = 0x7fffffffffffffffL;
    private static final int MAX_ARRAY_LENGTH = 0x7fffffff;

    private final Object stateMonitor = new Object();
    private final ScheduleSink sink;

    // Reservations are sorted by start time.
    private Reservation[] reservations = new Reservation[0];
    private int size;
    private long lastId;
    private long committedRevision;
    private long durableRevision;
    private boolean flushing;
    private Thread flusherThread;
    private RuntimeException failure;

    public PersistedScheduleContext(ScheduleSink sink) {
        if (sink == null) {
            throw new IllegalArgumentException("sink must not be null");
        }
        this.sink = sink;
    }

    public long reserve(long start, long end) {
        synchronized (stateMonitor) {
            checkPersistenceFailure();

            if (start >= end) {
                throw new IllegalArgumentException("start must be less than end");
            }

            int low = 0;
            int high = size;
            while (low < high) {
                int mid = low + (high - low) / 2;
                if (reservations[mid].start < start) {
                    low = mid + 1;
                } else {
                    high = mid;
                }
            }

            int insertionIndex = low;
            if (insertionIndex > 0
                    && reservations[insertionIndex - 1].end > start) {
                return -1;
            }
            if (insertionIndex < size
                    && reservations[insertionIndex].start < end) {
                return -1;
            }

            if (lastId == MAX_COUNTER || committedRevision == MAX_COUNTER) {
                throw new IllegalStateException("counter overflow");
            }

            long id = lastId + 1;
            Reservation reservation = new Reservation(id, start, end);
            ensureCapacityForInsert();

            for (int i = size; i > insertionIndex; i--) {
                reservations[i] = reservations[i - 1];
            }
            reservations[insertionIndex] = reservation;
            size++;
            lastId = id;
            committedRevision++;
            return id;
        }
    }

    public boolean cancel(long reservationId) {
        synchronized (stateMonitor) {
            checkPersistenceFailure();

            if (reservationId <= 0) {
                throw new IllegalArgumentException("reservationId must be positive");
            }

            int index = -1;
            for (int i = 0; i < size; i++) {
                if (reservations[i].id == reservationId) {
                    index = i;
                    break;
                }
            }
            if (index < 0) {
                return false;
            }

            if (committedRevision == MAX_COUNTER) {
                throw new IllegalStateException("revision overflow");
            }

            for (int i = index; i < size - 1; i++) {
                reservations[i] = reservations[i + 1];
            }
            reservations[size - 1] = null;
            size--;
            committedRevision++;
            return true;
        }
    }

    public void flush() throws InterruptedException {
        Thread current = Thread.currentThread();
        boolean claimed = false;

        try {
            synchronized (stateMonitor) {
                if (flusherThread == current) {
                    throw new IllegalStateException("recursive flush is not permitted");
                }

                long target = committedRevision;
                while (durableRevision < target) {
                    if (failure != null) {
                        throw failure;
                    }
                    if (!flushing) {
                        flushing = true;
                        flusherThread = current;
                        claimed = true;
                        break;
                    }
                    stateMonitor.wait();
                }

                if (!claimed) {
                    return;
                }
            }

            ScheduleSnapshot toPersist;
            synchronized (stateMonitor) {
                toPersist = copySnapshot();
            }

            try {
                sink.persist(toPersist);
            } catch (RuntimeException ex) {
                synchronized (stateMonitor) {
                    failure = ex;
                }
                throw ex;
            }

            synchronized (stateMonitor) {
                durableRevision = toPersist.committedRevision;
            }
        } finally {
            if (claimed) {
                synchronized (stateMonitor) {
                    flusherThread = null;
                    flushing = false;
                    stateMonitor.notifyAll();
                }
            }
        }
    }

    public ScheduleSnapshot snapshot() {
        synchronized (stateMonitor) {
            return copySnapshot();
        }
    }

    // Called only while holding stateMonitor.
    private ScheduleSnapshot copySnapshot() {
        Reservation[] copy = new Reservation[size];
        for (int i = 0; i < size; i++) {
            copy[i] = reservations[i];
        }
        return new ScheduleSnapshot(
                copy, committedRevision, durableRevision, flushing, failure);
    }

    // Called only while holding stateMonitor.
    private void checkPersistenceFailure() {
        if (failure != null) {
            throw new IllegalStateException("persistence has failed", failure);
        }
    }

    // Called only while holding stateMonitor, before changing the schedule.
    private void ensureCapacityForInsert() {
        if (size < reservations.length) {
            return;
        }
        if (size == MAX_ARRAY_LENGTH) {
            throw new IllegalStateException("schedule capacity overflow");
        }

        int newCapacity;
        if (reservations.length == 0) {
            newCapacity = 4;
        } else if (reservations.length > MAX_ARRAY_LENGTH / 2) {
            newCapacity = MAX_ARRAY_LENGTH;
        } else {
            newCapacity = reservations.length * 2;
        }

        Reservation[] expanded = new Reservation[newCapacity];
        for (int i = 0; i < size; i++) {
            expanded[i] = reservations[i];
        }
        reservations = expanded;
    }
}

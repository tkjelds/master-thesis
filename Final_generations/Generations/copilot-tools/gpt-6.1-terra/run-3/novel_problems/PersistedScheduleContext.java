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
            return copyReservations(reservations);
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

    private static final class State {
        final Reservation[] reservations;
        final long lastId;
        final long committedRevision;
        final long durableRevision;
        final Thread flusher;
        final RuntimeException failure;

        State(
                Reservation[] reservations,
                long lastId,
                long committedRevision,
                long durableRevision,
                Thread flusher,
                RuntimeException failure) {
            this.reservations = reservations;
            this.lastId = lastId;
            this.committedRevision = committedRevision;
            this.durableRevision = durableRevision;
            this.flusher = flusher;
            this.failure = failure;
        }
    }

    private final ScheduleSink sink;
    private final Object mutationLock = new Object();
    private final Object stateMonitor = new Object();
    private volatile State state;

    public PersistedScheduleContext(ScheduleSink sink) {
        if (sink == null) {
            throw new NullPointerException("sink");
        }
        this.sink = sink;
        this.state = new State(new Reservation[0], 0, 0, 0, null, null);
    }

    public long reserve(long start, long end) {
        synchronized (mutationLock) {
            State observed = state;
            checkFailure(observed);
            if (start >= end) {
                throw new IllegalArgumentException("start must be less than end");
            }

            Reservation[] current = observed.reservations;
            int low = 0;
            int high = current.length;
            while (low < high) {
                int middle = low + (high - low) / 2;
                if (current[middle].start < start) {
                    low = middle + 1;
                } else {
                    high = middle;
                }
            }

            int position = low;
            if ((position > 0 && current[position - 1].end > start)
                    || (position < current.length && current[position].start < end)) {
                return -1;
            }
            if (observed.lastId == Long.MAX_VALUE
                    || observed.committedRevision == Long.MAX_VALUE
                    || current.length == Integer.MAX_VALUE) {
                throw new IllegalStateException("reservation counter overflow");
            }

            long id = observed.lastId + 1;
            Reservation[] updated = new Reservation[current.length + 1];
            System.arraycopy(current, 0, updated, 0, position);
            updated[position] = new Reservation(id, start, end);
            System.arraycopy(current, position, updated, position + 1,
                    current.length - position);

            synchronized (stateMonitor) {
                State latest = state;
                checkFailure(latest);
                state = new State(updated, id, latest.committedRevision + 1,
                        latest.durableRevision, latest.flusher, latest.failure);
            }
            return id;
        }
    }

    public boolean cancel(long reservationId) {
        synchronized (mutationLock) {
            State observed = state;
            checkFailure(observed);
            if (reservationId <= 0) {
                throw new IllegalArgumentException("reservationId must be positive");
            }

            Reservation[] current = observed.reservations;
            int position = 0;
            while (position < current.length && current[position].id != reservationId) {
                position++;
            }
            if (position == current.length) {
                return false;
            }
            if (observed.committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }

            Reservation[] updated = new Reservation[current.length - 1];
            System.arraycopy(current, 0, updated, 0, position);
            System.arraycopy(current, position + 1, updated, position,
                    current.length - position - 1);

            synchronized (stateMonitor) {
                State latest = state;
                checkFailure(latest);
                state = new State(updated, latest.lastId, latest.committedRevision + 1,
                        latest.durableRevision, latest.flusher, latest.failure);
            }
            return true;
        }
    }

    public void flush() throws InterruptedException {
        boolean claimed = false;
        try {
            ScheduleSnapshot toPersist;
            synchronized (stateMonitor) {
                Thread caller = Thread.currentThread();
                State initial = state;
                if (initial.flusher == caller) {
                    throw new IllegalStateException("recursive flush");
                }
                long target = initial.committedRevision;

                while (true) {
                    State current = state;
                    if (current.durableRevision >= target) {
                        return;
                    }
                    if (current.failure != null) {
                        throw current.failure;
                    }
                    if (current.flusher == null) {
                        toPersist = new ScheduleSnapshot(
                                copyReservations(current.reservations),
                                current.committedRevision,
                                current.durableRevision,
                                true,
                                current.failure);
                        state = new State(current.reservations, current.lastId,
                                current.committedRevision, current.durableRevision,
                                caller, current.failure);
                        claimed = true;
                        break;
                    }
                    stateMonitor.wait();
                }
            }

            try {
                sink.persist(toPersist);
            } catch (RuntimeException failure) {
                synchronized (stateMonitor) {
                    State current = state;
                    state = new State(current.reservations, current.lastId,
                            current.committedRevision, current.durableRevision,
                            current.flusher, failure);
                    stateMonitor.notifyAll();
                }
                throw failure;
            }

            synchronized (stateMonitor) {
                State current = state;
                state = new State(current.reservations, current.lastId,
                        current.committedRevision, toPersist.committedRevision,
                        current.flusher, current.failure);
                stateMonitor.notifyAll();
            }
        } finally {
            if (claimed) {
                synchronized (stateMonitor) {
                    State current = state;
                    state = new State(current.reservations, current.lastId,
                            current.committedRevision, current.durableRevision,
                            null, current.failure);
                    stateMonitor.notifyAll();
                }
            }
        }
    }

    public ScheduleSnapshot snapshot() {
        State current = state;
        return new ScheduleSnapshot(copyReservations(current.reservations),
                current.committedRevision, current.durableRevision,
                current.flusher != null, current.failure);
    }

    private static Reservation[] copyReservations(Reservation[] source) {
        Reservation[] copy = new Reservation[source.length];
        System.arraycopy(source, 0, copy, 0, source.length);
        return copy;
    }

    private static void checkFailure(State state) {
        if (state.failure != null) {
            throw new IllegalStateException("persistence has failed", state.failure);
        }
    }
}

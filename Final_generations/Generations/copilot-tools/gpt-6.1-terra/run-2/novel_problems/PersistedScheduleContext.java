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
            this.reservations = copyReservations(reservations);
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
        final long revision;
        final long nextId;

        State(Reservation[] reservations, long revision, long nextId) {
            this.reservations = reservations;
            this.revision = revision;
            this.nextId = nextId;
        }
    }

    private final Object monitor = new Object();
    private final ScheduleSink sink;
    private State state = new State(new Reservation[0], 0, 1);
    private long durableRevision;
    private Thread flusher;
    private RuntimeException persistenceFailure;

    public PersistedScheduleContext(ScheduleSink sink) {
        if (sink == null) {
            throw new NullPointerException("sink");
        }
        this.sink = sink;
    }

    public long reserve(long start, long end) {
        for (;;) {
            State observed;
            synchronized (monitor) {
                checkPersistenceFailure();
                if (start >= end) {
                    throw new IllegalArgumentException("start must be less than end");
                }
                observed = state;
            }

            Reservation[] current = observed.reservations;
            for (int i = 0; i < current.length; i++) {
                Reservation reservation = current[i];
                if (start < reservation.end && reservation.start < end) {
                    return -1;
                }
            }

            if (observed.nextId == 0) {
                throw new IllegalStateException("reservation ID overflow");
            }
            if (observed.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            if (current.length == Integer.MAX_VALUE) {
                throw new IllegalStateException("schedule capacity exceeded");
            }

            Reservation[] updated = new Reservation[current.length + 1];
            System.arraycopy(current, 0, updated, 0, current.length);
            long id = observed.nextId;
            updated[current.length] = new Reservation(id, start, end);
            long nextId = id == Long.MAX_VALUE ? 0 : id + 1;
            State replacement = new State(updated, observed.revision + 1, nextId);

            synchronized (monitor) {
                checkPersistenceFailure();
                if (state == observed) {
                    state = replacement;
                    return id;
                }
            }
        }
    }

    public boolean cancel(long reservationId) {
        for (;;) {
            State observed;
            synchronized (monitor) {
                checkPersistenceFailure();
                if (reservationId <= 0) {
                    throw new IllegalArgumentException("reservation ID must be positive");
                }
                observed = state;
            }

            Reservation[] current = observed.reservations;
            int index = -1;
            for (int i = 0; i < current.length; i++) {
                if (current[i].id == reservationId) {
                    index = i;
                    break;
                }
            }
            if (index < 0) {
                return false;
            }
            if (observed.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }

            Reservation[] updated = new Reservation[current.length - 1];
            System.arraycopy(current, 0, updated, 0, index);
            System.arraycopy(current, index + 1, updated, index,
                    current.length - index - 1);
            State replacement = new State(updated, observed.revision + 1, observed.nextId);

            synchronized (monitor) {
                checkPersistenceFailure();
                if (state == observed) {
                    state = replacement;
                    return true;
                }
            }
        }
    }

    public void flush() throws InterruptedException {
        boolean claimed = false;
        try {
            ScheduleSnapshot toPersist;
            synchronized (monitor) {
                if (flusher == Thread.currentThread()) {
                    throw new IllegalStateException("recursive flush");
                }

                long target = state.revision;
                while (true) {
                    if (durableRevision >= target) {
                        return;
                    }
                    if (persistenceFailure != null) {
                        throw persistenceFailure;
                    }
                    if (flusher == null) {
                        flusher = Thread.currentThread();
                        claimed = true;
                        break;
                    }
                    monitor.wait();
                }

                toPersist = new ScheduleSnapshot(
                        state.reservations, state.revision, durableRevision,
                        true, persistenceFailure);
            }

            try {
                sink.persist(toPersist);
            } catch (RuntimeException failure) {
                synchronized (monitor) {
                    persistenceFailure = failure;
                }
                throw failure;
            }

            synchronized (monitor) {
                durableRevision = toPersist.committedRevision;
            }
        } finally {
            if (claimed) {
                synchronized (monitor) {
                    flusher = null;
                    monitor.notifyAll();
                }
            }
        }
    }

    public ScheduleSnapshot snapshot() {
        State observed;
        long durable;
        boolean flushing;
        RuntimeException failure;
        synchronized (monitor) {
            observed = state;
            durable = durableRevision;
            flushing = flusher != null;
            failure = persistenceFailure;
        }
        return new ScheduleSnapshot(
                observed.reservations, observed.revision, durable, flushing, failure);
    }

    private void checkPersistenceFailure() {
        if (persistenceFailure != null) {
            throw new IllegalStateException("persistence has failed", persistenceFailure);
        }
    }

    private static Reservation[] copyReservations(Reservation[] source) {
        Reservation[] copy = new Reservation[source.length];
        System.arraycopy(source, 0, copy, 0, source.length);
        return copy;
    }
}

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
        private final RuntimeException persistenceFailure;

        private ScheduleSnapshot(
                Reservation[] reservations,
                long committedRevision,
                long durableRevision,
                boolean flushing,
                RuntimeException persistenceFailure) {
            this.reservations = copyReservations(reservations);
            this.committedRevision = committedRevision;
            this.durableRevision = durableRevision;
            this.flushing = flushing;
            this.persistenceFailure = persistenceFailure;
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

        public RuntimeException getPersistenceFailure() {
            return persistenceFailure;
        }
    }

    private final Object monitor = new Object();
    private final ScheduleSink sink;

    private Reservation[] reservations = new Reservation[0];
    private long committedRevision;
    private long durableRevision;
    private long nextReservationId = 1;
    private boolean reservationIdsExhausted;
    private boolean flushing;
    private Thread flusherThread;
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
            rejectMutationAfterFailure();
            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("Committed revision exhausted");
            }
            if (reservationIdsExhausted) {
                throw new IllegalStateException("Reservation IDs exhausted");
            }

            int index = 0;
            while (index < reservations.length && reservations[index].start < start) {
                index++;
            }

            if (index > 0 && reservations[index - 1].end > start) {
                return -1;
            }
            if (index < reservations.length && reservations[index].start < end) {
                return -1;
            }

            Reservation[] updated;
            if (reservations.length == Integer.MAX_VALUE) {
                throw new IllegalStateException("Reservation capacity exhausted");
            }
            if (reservations.length == 0) {
                updated = new Reservation[1];
            } else if (reservations.length == Integer.MAX_VALUE) {
                throw new IllegalStateException("Reservation capacity exhausted");
            } else if (reservations.length == reservations.length) {
                int newLength = reservations.length < Integer.MAX_VALUE / 2
                        ? reservations.length * 2
                        : reservations.length + 1;
                updated = new Reservation[newLength];
            } else {
                updated = reservations;
            }

            long id = nextReservationId;
            Reservation reservation = new Reservation(id, start, end);
            if (updated != reservations) {
                for (int i = 0; i < index; i++) {
                    updated[i] = reservations[i];
                }
                updated[index] = reservation;
                for (int i = index; i < reservations.length; i++) {
                    updated[i + 1] = reservations[i];
                }
                reservations = updated;
            } else {
                for (int i = reservations.length; i > index; i--) {
                    reservations[i] = reservations[i - 1];
                }
                reservations[index] = reservation;
            }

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
        if (reservationId <= 0) {
            throw new IllegalArgumentException("reservationId must be positive");
        }

        synchronized (monitor) {
            rejectMutationAfterFailure();

            int index = -1;
            for (int i = 0; i < reservations.length; i++) {
                if (reservations[i].id == reservationId) {
                    index = i;
                    break;
                }
            }
            if (index < 0) {
                return false;
            }
            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("Committed revision exhausted");
            }

            for (int i = index; i < reservations.length - 1; i++) {
                reservations[i] = reservations[i + 1];
            }
            Reservation[] updated = new Reservation[reservations.length - 1];
            for (int i = 0; i < updated.length; i++) {
                updated[i] = reservations[i];
            }
            reservations = updated;
            committedRevision++;
            return true;
        }
    }

    public void flush() throws InterruptedException {
        long target;
        Thread currentThread = Thread.currentThread();

        synchronized (monitor) {
            target = committedRevision;
            if (durableRevision >= target) {
                return;
            }
            if (persistenceFailure != null) {
                throw persistenceFailure;
            }
            if (flushing && flusherThread == currentThread) {
                throw new IllegalStateException("The sink must not recursively flush");
            }

            while (flushing) {
                monitor.wait();
                if (durableRevision >= target) {
                    return;
                }
                if (persistenceFailure != null) {
                    throw persistenceFailure;
                }
            }

            if (durableRevision >= target) {
                return;
            }
            if (persistenceFailure != null) {
                throw persistenceFailure;
            }
            flushing = true;
            flusherThread = currentThread;
        }

        try {
            while (true) {
                ScheduleSnapshot pending;
                synchronized (monitor) {
                    if (durableRevision >= target) {
                        return;
                    }
                    if (persistenceFailure != null) {
                        throw persistenceFailure;
                    }
                    pending = new ScheduleSnapshot(
                            reservations,
                            committedRevision,
                            durableRevision,
                            flushing,
                            persistenceFailure);
                }

                try {
                    sink.persist(pending);
                } catch (RuntimeException failure) {
                    synchronized (monitor) {
                        if (persistenceFailure == null) {
                            persistenceFailure = failure;
                        }
                    }
                    throw failure;
                }

                synchronized (monitor) {
                    if (pending.committedRevision > durableRevision) {
                        durableRevision = pending.committedRevision;
                    }
                    monitor.notifyAll();
                    if (durableRevision >= target) {
                        return;
                    }
                }
            }
        } finally {
            synchronized (monitor) {
                flushing = false;
                flusherThread = null;
                monitor.notifyAll();
            }
        }
    }

    public ScheduleSnapshot snapshot() {
        synchronized (monitor) {
            return new ScheduleSnapshot(
                    reservations,
                    committedRevision,
                    durableRevision,
                    flushing,
                    persistenceFailure);
        }
    }

    private void rejectMutationAfterFailure() {
        if (persistenceFailure != null) {
            throw new IllegalStateException("Persistence has failed", persistenceFailure);
        }
    }

    private static Reservation[] copyReservations(Reservation[] source) {
        Reservation[] copy = new Reservation[source.length];
        for (int i = 0; i < source.length; i++) {
            Reservation reservation = source[i];
            copy[i] = new Reservation(reservation.id, reservation.start, reservation.end);
        }
        return copy;
    }
}

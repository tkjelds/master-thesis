@PersistedScheduleContext.ThreadSafe
public final class PersistedScheduleContext {
    @interface ThreadSafe {}

    public interface ScheduleSink {
        void persist(ScheduleSnapshot snapshot);
    }

    public static final class Reservation {
        public final long id;
        public final long start;
        public final long end;

        private Reservation(long id, long start, long end) {
            this.id = id;
            this.start = start;
            this.end = end;
        }
    }

    public static final class ScheduleSnapshot {
        public final long committedRevision;
        public final long durableRevision;
        public final boolean flushing;
        public final RuntimeException failure;

        private final Reservation[] reservations;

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
    }

    private final Object monitor = new Object();
    private final ScheduleSink sink;

    /*
     * Published arrays and their Reservation elements are never modified.
     * This permits searches and replacement-array construction outside the
     * monitor. A mutation publishes only if its observed array is still current.
     */
    private Reservation[] reservations = new Reservation[0];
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
        for (;;) {
            Reservation[] observed;
            long observedId;
            long observedRevision;

            synchronized (monitor) {
                checkMutationAllowed();
                if (start >= end) {
                    throw new IllegalArgumentException("start must be less than end");
                }
                observed = reservations;
                observedId = lastId;
                observedRevision = committedRevision;
            }

            int low = 0;
            int high = observed.length;
            while (low < high) {
                int mid = (low + high) >>> 1;
                if (observed[mid].start < start) {
                    low = mid + 1;
                } else {
                    high = mid;
                }
            }
            int position = low;
            boolean conflict =
                    (position > 0 && observed[position - 1].end > start)
                    || (position < observed.length && observed[position].start < end);

            if (conflict) {
                synchronized (monitor) {
                    checkMutationAllowed();
                    if (reservations == observed) {
                        return -1;
                    }
                }
                continue;
            }

            if (observedId == Long.MAX_VALUE
                    || observedRevision == Long.MAX_VALUE
                    || observed.length == Integer.MAX_VALUE) {
                synchronized (monitor) {
                    checkMutationAllowed();
                    if (reservations == observed) {
                        throw new IllegalStateException("reservation counter or capacity exhausted");
                    }
                }
                continue;
            }

            long newId = observedId + 1;
            Reservation[] replacement = new Reservation[observed.length + 1];
            System.arraycopy(observed, 0, replacement, 0, position);
            replacement[position] = new Reservation(newId, start, end);
            System.arraycopy(
                    observed, position, replacement, position + 1,
                    observed.length - position);

            synchronized (monitor) {
                checkMutationAllowed();
                if (reservations == observed) {
                    reservations = replacement;
                    lastId = newId;
                    committedRevision = observedRevision + 1;
                    return newId;
                }
            }
        }
    }

    public boolean cancel(long reservationId) {
        for (;;) {
            Reservation[] observed;
            long observedRevision;

            synchronized (monitor) {
                checkMutationAllowed();
                if (reservationId <= 0) {
                    throw new IllegalArgumentException("reservationId must be positive");
                }
                observed = reservations;
                observedRevision = committedRevision;
            }

            int position = 0;
            while (position < observed.length && observed[position].id != reservationId) {
                position++;
            }

            if (position == observed.length) {
                synchronized (monitor) {
                    checkMutationAllowed();
                    if (reservations == observed) {
                        return false;
                    }
                }
                continue;
            }

            if (observedRevision == Long.MAX_VALUE) {
                synchronized (monitor) {
                    checkMutationAllowed();
                    if (reservations == observed) {
                        throw new IllegalStateException("revision counter exhausted");
                    }
                }
                continue;
            }

            Reservation[] replacement = new Reservation[observed.length - 1];
            System.arraycopy(observed, 0, replacement, 0, position);
            System.arraycopy(
                    observed, position + 1, replacement, position,
                    observed.length - position - 1);

            synchronized (monitor) {
                checkMutationAllowed();
                if (reservations == observed) {
                    reservations = replacement;
                    committedRevision = observedRevision + 1;
                    return true;
                }
            }
        }
    }

    public void flush() throws InterruptedException {
        long target;

        synchronized (monitor) {
            if (flushing && flusherThread == Thread.currentThread()) {
                throw new IllegalStateException("recursive flush is not permitted");
            }

            target = committedRevision;
            while (durableRevision < target) {
                if (failure != null) {
                    throw failure;
                }
                if (!flushing) {
                    flushing = true;
                    flusherThread = Thread.currentThread();
                    break;
                }
                monitor.wait();
            }

            if (durableRevision >= target) {
                return;
            }
        }

        try {
            ScheduleSnapshot toPersist;
            synchronized (monitor) {
                toPersist = new ScheduleSnapshot(
                        reservations, committedRevision, durableRevision,
                        flushing, failure);
            }

            try {
                sink.persist(toPersist);
            } catch (RuntimeException ex) {
                synchronized (monitor) {
                    failure = ex;
                    monitor.notifyAll();
                }
                throw ex;
            }

            synchronized (monitor) {
                durableRevision = toPersist.committedRevision;
                monitor.notifyAll();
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
        Reservation[] observed;
        long committed;
        long durable;
        boolean active;
        RuntimeException observedFailure;

        synchronized (monitor) {
            observed = reservations;
            committed = committedRevision;
            durable = durableRevision;
            active = flushing;
            observedFailure = failure;
        }

        return new ScheduleSnapshot(observed, committed, durable, active, observedFailure);
    }

    private void checkMutationAllowed() {
        if (failure != null) {
            throw new IllegalStateException("persistence has failed", failure);
        }
    }

    private static Reservation[] copyReservations(Reservation[] source) {
        Reservation[] copy = new Reservation[source.length];
        System.arraycopy(source, 0, copy, 0, source.length);
        return copy;
    }
}

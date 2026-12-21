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
        final long lastIssuedId;

        State(Reservation[] reservations, long revision, long lastIssuedId) {
            this.reservations = reservations;
            this.revision = revision;
            this.lastIssuedId = lastIssuedId;
        }
    }

    private final Object monitor = new Object();
    private final ScheduleSink sink;

    // State and its reservation array are immutable after publication.
    private State state;
    private long durableRevision;
    private boolean flushing;
    private RuntimeException failure;

    public PersistedScheduleContext(ScheduleSink sink) {
        if (sink == null) {
            throw new IllegalArgumentException("sink must not be null");
        }
        this.sink = sink;
        this.state = new State(new Reservation[0], 0, 0);
    }

    public long reserve(long start, long end) {
        for (;;) {
            State base;
            synchronized (monitor) {
                checkFailure();
                if (start >= end) {
                    throw new IllegalArgumentException("start must be less than end");
                }
                base = state;
            }

            Reservation[] old = base.reservations;
            int low = 0;
            int high = old.length;
            while (low < high) {
                int middle = low + ((high - low) >>> 1);
                if (old[middle].start < start) {
                    low = middle + 1;
                } else {
                    high = middle;
                }
            }
            int position = low;
            boolean conflict =
                    (position > 0 && old[position - 1].end > start)
                    || (position < old.length && old[position].start < end);

            if (conflict) {
                synchronized (monitor) {
                    checkFailure();
                    if (state == base) {
                        return -1;
                    }
                }
                continue;
            }

            if (base.revision == Long.MAX_VALUE
                    || base.lastIssuedId == Long.MAX_VALUE
                    || old.length == Integer.MAX_VALUE) {
                synchronized (monitor) {
                    checkFailure();
                    if (state == base) {
                        throw new IllegalStateException("schedule counter or capacity exhausted");
                    }
                }
                continue;
            }

            long id = base.lastIssuedId + 1;
            Reservation[] next = new Reservation[old.length + 1];
            System.arraycopy(old, 0, next, 0, position);
            next[position] = new Reservation(id, start, end);
            System.arraycopy(old, position, next, position + 1, old.length - position);
            State updated = new State(next, base.revision + 1, id);

            synchronized (monitor) {
                checkFailure();
                if (state == base) {
                    state = updated;
                    return id;
                }
            }
        }
    }

    public boolean cancel(long reservationId) {
        for (;;) {
            State base;
            synchronized (monitor) {
                checkFailure();
                if (reservationId <= 0) {
                    throw new IllegalArgumentException("reservationId must be positive");
                }
                base = state;
            }

            Reservation[] old = base.reservations;
            int position = 0;
            while (position < old.length && old[position].id != reservationId) {
                position++;
            }

            if (position == old.length) {
                synchronized (monitor) {
                    checkFailure();
                    if (state == base) {
                        return false;
                    }
                }
                continue;
            }

            if (base.revision == Long.MAX_VALUE) {
                synchronized (monitor) {
                    checkFailure();
                    if (state == base) {
                        throw new IllegalStateException("revision exhausted");
                    }
                }
                continue;
            }

            Reservation[] next = new Reservation[old.length - 1];
            System.arraycopy(old, 0, next, 0, position);
            System.arraycopy(old, position + 1, next, position, old.length - position - 1);
            State updated = new State(next, base.revision + 1, base.lastIssuedId);

            synchronized (monitor) {
                checkFailure();
                if (state == base) {
                    state = updated;
                    return true;
                }
            }
        }
    }

    public void flush() throws InterruptedException {
        State captured;
        long capturedDurable;

        synchronized (monitor) {
            long target = state.revision;
            while (true) {
                if (durableRevision >= target) {
                    return;
                }
                if (failure != null) {
                    throw failure;
                }
                if (!flushing) {
                    flushing = true;
                    captured = state;
                    capturedDurable = durableRevision;
                    break;
                }
                monitor.wait();
            }
        }

        boolean succeeded = false;
        RuntimeException sinkFailure = null;
        try {
            ScheduleSnapshot toPersist = new ScheduleSnapshot(
                    captured.reservations,
                    captured.revision,
                    capturedDurable,
                    true,
                    null);
            try {
                sink.persist(toPersist);
            } catch (RuntimeException ex) {
                sinkFailure = ex;
                throw ex;
            }
            succeeded = true;
        } finally {
            synchronized (monitor) {
                if (succeeded) {
                    durableRevision = captured.revision;
                } else if (sinkFailure != null) {
                    failure = sinkFailure;
                }
                flushing = false;
                monitor.notifyAll();
            }
        }
    }

    public ScheduleSnapshot snapshot() {
        State captured;
        long capturedDurable;
        boolean capturedFlushing;
        RuntimeException capturedFailure;
        synchronized (monitor) {
            captured = state;
            capturedDurable = durableRevision;
            capturedFlushing = flushing;
            capturedFailure = failure;
        }
        return new ScheduleSnapshot(
                captured.reservations,
                captured.revision,
                capturedDurable,
                capturedFlushing,
                capturedFailure);
    }

    private void checkFailure() {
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

@PersistedScheduleContext.ThreadSafe
public class PersistedScheduleContext {
    @interface ThreadSafe {}

    private ScheduleSnapshot snapshot;
    private long committedRevision = 0;
    private long durableRevision = 0;
    private boolean isFlushing = false;
    private Throwable persistenceFailure = null;

    public PersistedScheduleContext(ScheduleSink sink) {
        this.snapshot = new ScheduleSnapshot(new Reservation[0], committedRevision, durableRevision);
    }

    public synchronized long reserve(long start, long end) {
        checkInputs(start, end);
        Reservation[] reservations = snapshot.getReservations();
        for (Reservation reservation : reservations) {
            if (overlap(reservation.getStart(), reservation.getEnd(), start, end)) {
                return -1;
            }
        }
        Reservation[] newReservations = new Reservation[reservations.length + 1];
        System.arraycopy(reservations, 0, newReservations, 0, reservations.length);
        newReservations[newReservations.length - 1] = new Reservation(reservedId(), start, end);
        snapshot = new ScheduleSnapshot(newReservations, committedRevision + 1, durableRevision);
        return committedRevision;
    }

    private long reservedId() {
        if (Long.MAX_VALUE == durableRevision) {
            throw new IllegalStateException("Counter overflow");
        }
        return durableRevision++;
    }

    public synchronized boolean cancel(long reservationId) {
        Reservation[] reservations = snapshot.getReservations();
        for (int i = 0; i < reservations.length; ++i) {
            if (reservations[i].getId() == reservationId) {
                Reservation[] newReservations = new Reservation[reservations.length - 1];
                System.arraycopy(reservations, 0, newReservations, 0, i);
                System.arraycopy(reservations, i + 1, newReservations, i, reservations.length - i - 1);
                snapshot = new ScheduleSnapshot(newReservations, committedRevision + 1, durableRevision);
                return true;
            }
        }
        return false;
    }

    public void flush() throws InterruptedException {
        synchronized (this) {
            if (isFlushing || committedRevision <= durableRevision) {
                return;
            }
            isFlushing = true;
        }

        try {
            long targetRevision = committedRevision;
            while (durableRevision < targetRevision) {
                wait();
            }
        } catch (InterruptedException e) {
            synchronized (this) {
                isFlushing = false;
                notifyAll();
                throw e;
            }
        }

        synchronized (this) {
            isFlushing = false;
        }
    }

    public synchronized ScheduleSnapshot snapshot() {
        return new ScheduleSnapshot(snapshot.getReservations().clone(), committedRevision, durableRevision);
    }

    private void checkInputs(long start, long end) {
        if (start >= end || start < 0 || Long.MAX_VALUE <= start || Long.MAX_VALUE <= end) {
            throw new IllegalArgumentException("Invalid inputs");
        }
    }

    private boolean overlap(long start1, long end1, long start2, long end2) {
        return start1 <= end2 && start2 < end1;
    }

    public static class ScheduleSnapshot {
        private Reservation[] reservations;
        private long committedRevision;
        private long durableRevision;

        public ScheduleSnapshot(Reservation[] reservations, long committedRevision, long durableRevision) {
            this.reservations = reservations;
            this.committedRevision = committedRevision;
            this.durableRevision = durableRevision;
        }

        public Reservation[] getReservations() {
            return reservations.clone();
        }

        public long getCommittedRevision() {
            return committedRevision;
        }

        public long getDurableRevision() {
            return durableRevision;
        }
    }

    public static class Reservation {
        private long id;
        private long start;
        private long end;

        public Reservation(long id, long start, long end) {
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

    public interface ScheduleSink {
        void persist(ScheduleSnapshot snapshot);
    }
}

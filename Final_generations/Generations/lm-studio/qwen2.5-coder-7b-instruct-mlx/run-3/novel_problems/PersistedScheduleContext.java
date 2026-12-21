@PersistedScheduleContext.ThreadSafe
public class PersistedScheduleContext {
    @interface ThreadSafe {}

    private long committedRevision = 0;
    private long durableRevision = 0;
    private boolean flusherClaimed = false;
    private Exception persistenceFailure = null;

    private final Object lock = new Object();
    private final ScheduleSink sink;
    private final Reservation[] reservations;

    public PersistedScheduleContext(ScheduleSink sink, int capacity) {
        this.sink = sink;
        this.reservations = new Reservation[capacity];
    }

    public long reserve(long start, long end) {
        synchronized (lock) {
            if (persistenceFailure != null) {
                throw new IllegalStateException("Persistence failure: " + persistenceFailure.getMessage());
            }
            if (start >= end) {
                throw new IllegalArgumentException("Invalid reservation: start must be less than end");
            }
            for (int i = 0; i < reservations.length; i++) {
                Reservation res = reservations[i];
                if (res != null && (start < res.end || end > res.start)) {
                    return -1;
                }
            }
            int id = nextUniqueId();
            reservations[id] = new Reservation(start, end);
            committedRevision++;
            return id;
        }
    }

    public boolean cancel(long reservationId) {
        synchronized (lock) {
            if (persistenceFailure != null) {
                throw new IllegalStateException("Persistence failure: " + persistenceFailure.getMessage());
            }
            if (reservationId < 0) {
                throw new IllegalArgumentException("Invalid reservation ID: " + reservationId);
            }
            if (reservations[reservationId] != null) {
                reservations[reservationId] = null;
                committedRevision++;
                return true;
            }
            return false;
        }
    }

    public void flush() throws InterruptedException {
        while (true) {
            synchronized (lock) {
                if (persistenceFailure != null) {
                    throw new IllegalStateException("Persistence failure: " + persistenceFailure.getMessage());
                }
                if (flusherClaimed) {
                    lock.notifyAll();
                    throw new IllegalStateException("Flush already in progress");
                }
                flusherClaimed = true;
            }

            try {
                Snapshot snapshot = new Snapshot(committedRevision, durableRevision, reservations);
                sink.persist(snapshot);

                synchronized (lock) {
                    flusherClaimed = false;
                    durableRevision = committedRevision;
                    lock.notifyAll();
                }
            } catch (RuntimeException e) {
                synchronized (lock) {
                    flusherClaimed = false;
                    persistenceFailure = e;
                    lock.notifyAll();
                }
                throw new IllegalStateException("Persistence failure: " + e.getMessage(), e);
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            return new Snapshot(committedRevision, durableRevision, reservations.clone());
        }
    }

    private static class Reservation {
        final long start;
        final long end;

        Reservation(long start, long end) {
            this.start = start;
            this.end = end;
        }
    }

    private static class Snapshot {
        final long committedRevision;
        final long durableRevision;
        final Reservation[] reservations;

        Snapshot(long committedRevision, long durableRevision, Reservation[] reservations) {
            this.committedRevision = committedRevision;
            this.durableRevision = durableRevision;
            this.reservations = reservations;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append("Snapshot{");
            sb.append("committedRevision=").append(committedRevision);
            sb.append(", durableRevision=").append(durableRevision);
            sb.append(", reservations=");
            for (Reservation res : reservations) {
                if (res != null) {
                    sb.append("[");
                    sb.append(res.start);
                    sb.append(", ");
                    sb.append(res.end);
                    sb.append("], ");
                }
            }
            if (sb.length() > 12) {
                sb.setLength(sb.length() - 2);
            }
            sb.append("}");
            return sb.toString();
        }
    }

    private int nextUniqueId() {
        // Simple linear probing to find an available slot
        for (int i = 0; true; i++) {
            int id = (committedRevision + i) % reservations.length;
            if (reservations[id] == null) {
                return id;
            }
        }
    }

    public static void main(String[] args) {
        // Example usage
        ScheduleSink sink = new ScheduleSink() {
            @Override
            public void persist(Snapshot snapshot) {
                System.out.println("Persisting: " + snapshot);
            }
        };

        PersistedScheduleContext context = new PersistedScheduleContext(sink, 10);
        System.out.println(context.reserve(10, 20)); // should return a non-negative ID
        System.out.println(context.reserve(30, 40)); // should return a non-negative ID
        System.out.println(context.reserve(25, 35)); // should return -1 due to overlap
        context.flush();
        System.out.println(context.snapshot());
    }
}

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
    }

    private static final class Node {
        final Reservation reservation;
        Node next;

        Node(Reservation reservation, Node next) {
            this.reservation = reservation;
            this.next = next;
        }
    }

    private final Object monitor = new Object();
    private final ScheduleSink sink;

    private Node head;
    private int size;
    private long lastId;
    private long committedRevision;
    private long durableRevision;
    private Thread flusher;
    private RuntimeException failure;

    public PersistedScheduleContext(ScheduleSink sink) {
        if (sink == null) {
            throw new IllegalArgumentException("sink must not be null");
        }
        this.sink = sink;
    }

    public long reserve(long start, long end) {
        synchronized (monitor) {
            checkPersistenceFailure();
            if (start >= end) {
                throw new IllegalArgumentException("start must be less than end");
            }

            for (Node node = head; node != null; node = node.next) {
                Reservation existing = node.reservation;
                if (start < existing.end && existing.start < end) {
                    return -1;
                }
            }

            if (lastId == 9223372036854775807L
                    || committedRevision == 9223372036854775807L
                    || size == 2147483647) {
                throw new IllegalStateException("schedule counter overflow");
            }

            long id = lastId + 1;
            Node node = new Node(new Reservation(id, start, end), head);
            head = node;
            size++;
            lastId = id;
            committedRevision++;
            return id;
        }
    }

    public boolean cancel(long reservationId) {
        synchronized (monitor) {
            checkPersistenceFailure();
            if (reservationId <= 0) {
                throw new IllegalArgumentException("reservationId must be positive");
            }

            Node previous = null;
            Node node = head;
            while (node != null && node.reservation.id != reservationId) {
                previous = node;
                node = node.next;
            }
            if (node == null) {
                return false;
            }
            if (committedRevision == 9223372036854775807L) {
                throw new IllegalStateException("revision overflow");
            }

            if (previous == null) {
                head = node.next;
            } else {
                previous.next = node.next;
            }
            size--;
            committedRevision++;
            return true;
        }
    }

    public void flush() throws InterruptedException {
        long target;
        synchronized (monitor) {
            if (flusher == Thread.currentThread()) {
                throw new IllegalStateException("recursive flush is not permitted");
            }
            target = committedRevision;
        }

        while (true) {
            synchronized (monitor) {
                if (durableRevision >= target) {
                    return;
                }
                if (failure != null) {
                    throw failure;
                }
                if (flusher != null) {
                    monitor.wait();
                    continue;
                }
                flusher = Thread.currentThread();
            }

            try {
                ScheduleSnapshot copy;
                synchronized (monitor) {
                    copy = copySnapshot();
                }

                try {
                    sink.persist(copy);
                } catch (RuntimeException exception) {
                    synchronized (monitor) {
                        failure = exception;
                    }
                    throw exception;
                }

                synchronized (monitor) {
                    durableRevision = copy.committedRevision;
                }
            } finally {
                synchronized (monitor) {
                    flusher = null;
                    monitor.notifyAll();
                }
            }
        }
    }

    public ScheduleSnapshot snapshot() {
        synchronized (monitor) {
            return copySnapshot();
        }
    }

    private void checkPersistenceFailure() {
        if (failure != null) {
            throw new IllegalStateException("persistence has failed", failure);
        }
    }

    private ScheduleSnapshot copySnapshot() {
        Reservation[] reservations = new Reservation[size];
        int index = 0;
        for (Node node = head; node != null; node = node.next) {
            reservations[index++] = node.reservation;
        }
        return new ScheduleSnapshot(
                reservations,
                committedRevision,
                durableRevision,
                flusher != null,
                failure);
    }
}

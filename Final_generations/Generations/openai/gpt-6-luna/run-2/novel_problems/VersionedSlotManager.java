@VersionedSlotManager.ThreadSafe
public final class VersionedSlotManager {
    @interface ThreadSafe {}

    public enum Status {
        SUCCESS,
        STALE_REVISION,
        CONFLICT,
        NOT_FOUND
    }

    public static final class Slot {
        public final long start;
        public final long end;
        public final long reservationId;

        public Slot(long start, long end, long reservationId) {
            if (start >= end) {
                throw new IllegalArgumentException("start must be less than end");
            }
            this.start = start;
            this.end = end;
            this.reservationId = reservationId;
        }

        public long getStart() {
            return start;
        }

        public long getEnd() {
            return end;
        }

        public long getReservationId() {
            return reservationId;
        }
    }

    public static final class Snapshot {
        public final long revision;
        private final Slot[] slots;

        private Snapshot(long revision, Slot[] source) {
            this.revision = revision;
            this.slots = new Slot[source.length];
            for (int i = 0; i < source.length; i++) {
                Slot slot = source[i];
                this.slots[i] = new Slot(slot.start, slot.end, slot.reservationId);
            }
        }

        public long getRevision() {
            return revision;
        }

        public Slot[] getSlots() {
            Slot[] copy = new Slot[slots.length];
            for (int i = 0; i < slots.length; i++) {
                Slot slot = slots[i];
                copy[i] = new Slot(slot.start, slot.end, slot.reservationId);
            }
            return copy;
        }

        public int size() {
            return slots.length;
        }
    }

    public static final class ReserveResult {
        public final Status status;
        public final long revision;
        public final long reservationId;

        private ReserveResult(Status status, long revision, long reservationId) {
            this.status = status;
            this.revision = revision;
            this.reservationId = reservationId;
        }

        public Status getStatus() {
            return status;
        }

        public long getRevision() {
            return revision;
        }

        public long getReservationId() {
            return reservationId;
        }
    }

    public static final class CancelResult {
        public final Status status;
        public final long revision;

        private CancelResult(Status status, long revision) {
            this.status = status;
            this.revision = revision;
        }

        public Status getStatus() {
            return status;
        }

        public long getRevision() {
            return revision;
        }
    }

    private static final class State {
        final long revision;
        final Slot[] slots;

        State(long revision, Slot[] slots) {
            this.revision = revision;
            this.slots = slots;
        }
    }

    private final Object commitLock = new Object();
    private volatile State state = new State(0L, new Slot[0]);
    private long nextReservationId = 1L;
    private boolean reservationIdsExhausted;

    public VersionedSlotManager() {
    }

    public Snapshot getSnapshot() {
        State captured = state;
        return new Snapshot(captured.revision, captured.slots);
    }

    public ReserveResult reserve(long start, long end, long expectedRevision) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be less than end");
        }
        if (expectedRevision < 0L) {
            throw new IllegalArgumentException("expectedRevision must be nonnegative");
        }

        while (true) {
            State observed = state;

            if (observed.revision != expectedRevision) {
                return new ReserveResult(Status.STALE_REVISION, observed.revision, 0L);
            }
            if (hasOverlap(observed.slots, start, end)) {
                return new ReserveResult(Status.CONFLICT, observed.revision, 0L);
            }

            synchronized (commitLock) {
                State current = state;
                if (current != observed) {
                    continue;
                }

                if (current.revision == Long.MAX_VALUE) {
                    throw new IllegalStateException("revision space exhausted");
                }
                if (reservationIdsExhausted) {
                    throw new IllegalStateException("reservation ID space exhausted");
                }

                long assignedId = nextReservationId;
                Slot[] updatedSlots = new Slot[current.slots.length + 1];
                System.arraycopy(current.slots, 0, updatedSlots, 0, current.slots.length);
                updatedSlots[current.slots.length] = new Slot(start, end, assignedId);

                if (assignedId == Long.MAX_VALUE) {
                    reservationIdsExhausted = true;
                } else {
                    nextReservationId = assignedId + 1L;
                }

                long newRevision = current.revision + 1L;
                state = new State(newRevision, updatedSlots);
                return new ReserveResult(Status.SUCCESS, newRevision, assignedId);
            }
        }
    }

    public CancelResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0L) {
            throw new IllegalArgumentException("expectedRevision must be nonnegative");
        }

        while (true) {
            State observed = state;

            if (observed.revision != expectedRevision) {
                return new CancelResult(Status.STALE_REVISION, observed.revision);
            }

            int index = findReservation(observed.slots, reservationId);
            if (index < 0) {
                return new CancelResult(Status.NOT_FOUND, observed.revision);
            }

            synchronized (commitLock) {
                State current = state;
                if (current != observed) {
                    continue;
                }

                if (current.revision == Long.MAX_VALUE) {
                    throw new IllegalStateException("revision space exhausted");
                }

                Slot[] updatedSlots = new Slot[current.slots.length - 1];
                System.arraycopy(current.slots, 0, updatedSlots, 0, index);
                System.arraycopy(
                    current.slots,
                    index + 1,
                    updatedSlots,
                    index,
                    current.slots.length - index - 1
                );

                long newRevision = current.revision + 1L;
                state = new State(newRevision, updatedSlots);
                return new CancelResult(Status.SUCCESS, newRevision);
            }
        }
    }

    private static boolean hasOverlap(Slot[] slots, long start, long end) {
        for (int i = 0; i < slots.length; i++) {
            Slot slot = slots[i];
            if (start <= slot.end && slot.start <= end) {
                return true;
            }
        }
        return false;
    }

    private static int findReservation(Slot[] slots, long reservationId) {
        for (int i = 0; i < slots.length; i++) {
            if (slots[i].reservationId == reservationId) {
                return i;
            }
        }
        return -1;
    }
}

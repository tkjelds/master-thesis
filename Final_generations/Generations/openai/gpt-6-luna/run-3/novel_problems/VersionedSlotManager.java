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
        public final long reservationId;
        public final long start;
        public final long end;

        public Slot(long reservationId, long start, long end) {
            this.reservationId = reservationId;
            this.start = start;
            this.end = end;
        }

        public long getReservationId() {
            return reservationId;
        }

        public long getStart() {
            return start;
        }

        public long getEnd() {
            return end;
        }
    }

    public static final class Snapshot {
        public final long revision;
        public final Slot[] slots;

        private Snapshot(long revision, Slot[] slots) {
            this.revision = revision;
            this.slots = slots;
        }

        public long getRevision() {
            return revision;
        }

        public Slot[] getSlots() {
            return slots.clone();
        }
    }

    public static final class MutationResult {
        public final Status status;
        public final long revision;
        public final long reservationId;

        private MutationResult(Status status, long revision, long reservationId) {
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

    private static final class State {
        final long revision;
        final long lastReservationId;
        final Slot[] slots;

        State(long revision, long lastReservationId, Slot[] slots) {
            this.revision = revision;
            this.lastReservationId = lastReservationId;
            this.slots = slots;
        }
    }

    private final Object commitLock = new Object();
    private volatile State state = new State(0L, 0L, new Slot[0]);

    public Snapshot getSnapshot() {
        State captured = state;
        Slot[] copy = new Slot[captured.slots.length];
        for (int i = 0; i < captured.slots.length; i++) {
            Slot slot = captured.slots[i];
            copy[i] = new Slot(slot.reservationId, slot.start, slot.end);
        }
        return new Snapshot(captured.revision, copy);
    }

    public MutationResult reserve(long start, long end, long expectedRevision) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be less than end");
        }
        if (expectedRevision < 0L) {
            throw new IllegalArgumentException("expectedRevision must not be negative");
        }

        State observed = state;
        if (observed.revision != expectedRevision) {
            return new MutationResult(Status.STALE_REVISION, observed.revision, 0L);
        }

        for (int i = 0; i < observed.slots.length; i++) {
            Slot slot = observed.slots[i];
            if (start <= slot.end && slot.start <= end) {
                return new MutationResult(Status.CONFLICT, observed.revision, 0L);
            }
        }

        if (observed.revision == Long.MAX_VALUE) {
            throw new IllegalStateException("revision exhausted");
        }
        if (observed.lastReservationId == Long.MAX_VALUE) {
            throw new IllegalStateException("reservation IDs exhausted");
        }
        if (observed.slots.length == Integer.MAX_VALUE) {
            throw new IllegalStateException("too many reservations");
        }

        long id = observed.lastReservationId + 1L;
        Slot[] updatedSlots = new Slot[observed.slots.length + 1];
        for (int i = 0; i < observed.slots.length; i++) {
            updatedSlots[i] = observed.slots[i];
        }
        updatedSlots[observed.slots.length] = new Slot(id, start, end);
        State updated = new State(observed.revision + 1L, id, updatedSlots);

        synchronized (commitLock) {
            if (state != observed) {
                State current = state;
                return new MutationResult(Status.STALE_REVISION, current.revision, 0L);
            }
            state = updated;
        }

        return new MutationResult(Status.SUCCESS, updated.revision, id);
    }

    public MutationResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0L) {
            throw new IllegalArgumentException("expectedRevision must not be negative");
        }

        State observed = state;
        if (observed.revision != expectedRevision) {
            return new MutationResult(Status.STALE_REVISION, observed.revision, 0L);
        }

        int found = -1;
        for (int i = 0; i < observed.slots.length; i++) {
            if (observed.slots[i].reservationId == reservationId) {
                found = i;
                break;
            }
        }
        if (found < 0) {
            return new MutationResult(Status.NOT_FOUND, observed.revision, 0L);
        }
        if (observed.revision == Long.MAX_VALUE) {
            throw new IllegalStateException("revision exhausted");
        }

        Slot[] updatedSlots = new Slot[observed.slots.length - 1];
        for (int source = 0, target = 0; source < observed.slots.length; source++) {
            if (source != found) {
                updatedSlots[target++] = observed.slots[source];
            }
        }
        State updated = new State(observed.revision + 1L, observed.lastReservationId, updatedSlots);

        synchronized (commitLock) {
            if (state != observed) {
                State current = state;
                return new MutationResult(Status.STALE_REVISION, current.revision, 0L);
            }
            state = updated;
        }

        return new MutationResult(Status.SUCCESS, updated.revision, reservationId);
    }
}

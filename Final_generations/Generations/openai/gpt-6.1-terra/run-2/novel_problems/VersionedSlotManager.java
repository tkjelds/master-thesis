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

        private Slot(long reservationId, long start, long end) {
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
        private final Slot[] slots;

        private Snapshot(long revision, Slot[] slots) {
            this.revision = revision;
            this.slots = slots;
        }

        public long getRevision() {
            return revision;
        }

        public Slot[] getSlots() {
            Slot[] copy = new Slot[slots.length];
            for (int i = 0; i < slots.length; i++) {
                copy[i] = slots[i];
            }
            return copy;
        }
    }

    public static final class MutationResult {
        public final Status status;
        public final long revision;
        // Zero indicates that the operation did not succeed.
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
        final long lastAssignedId;
        final Slot[] slots;

        State(long revision, long lastAssignedId, Slot[] slots) {
            this.revision = revision;
            this.lastAssignedId = lastAssignedId;
            this.slots = slots;
        }
    }

    private final Object commitLock = new Object();
    private volatile State state = new State(0, 0, new Slot[0]);

    public Snapshot getSnapshot() {
        State observed = state;
        Slot[] copiedSlots = new Slot[observed.slots.length];
        for (int i = 0; i < copiedSlots.length; i++) {
            Slot slot = observed.slots[i];
            copiedSlots[i] = new Slot(slot.reservationId, slot.start, slot.end);
        }
        return new Snapshot(observed.revision, copiedSlots);
    }

    public MutationResult reserve(long start, long end, long expectedRevision) {
        if (start >= end || expectedRevision < 0) {
            throw new IllegalArgumentException();
        }

        State observed = state;
        if (observed.revision != expectedRevision) {
            return new MutationResult(Status.STALE_REVISION, observed.revision, 0);
        }

        for (int i = 0; i < observed.slots.length; i++) {
            Slot slot = observed.slots[i];
            if (start <= slot.end && slot.start <= end) {
                return new MutationResult(Status.CONFLICT, observed.revision, 0);
            }
        }

        if (observed.revision == Long.MAX_VALUE
                || observed.lastAssignedId == Long.MAX_VALUE) {
            throw new IllegalStateException("Revision or reservation ID exhausted");
        }
        if (observed.slots.length == Integer.MAX_VALUE) {
            throw new IllegalStateException("Slot capacity exhausted");
        }

        long id = observed.lastAssignedId + 1;
        long revision = observed.revision + 1;
        Slot[] slots = new Slot[observed.slots.length + 1];
        for (int i = 0; i < observed.slots.length; i++) {
            slots[i] = observed.slots[i];
        }
        slots[observed.slots.length] = new Slot(id, start, end);

        State replacement = new State(revision, id, slots);
        MutationResult success = new MutationResult(Status.SUCCESS, revision, id);

        synchronized (commitLock) {
            State current = state;
            if (current != observed) {
                return new MutationResult(Status.STALE_REVISION, current.revision, 0);
            }
            state = replacement;
            return success;
        }
    }

    public MutationResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0) {
            throw new IllegalArgumentException();
        }

        State observed = state;
        if (observed.revision != expectedRevision) {
            return new MutationResult(Status.STALE_REVISION, observed.revision, 0);
        }

        int index = -1;
        for (int i = 0; i < observed.slots.length; i++) {
            if (observed.slots[i].reservationId == reservationId) {
                index = i;
                break;
            }
        }

        if (index < 0) {
            return new MutationResult(Status.NOT_FOUND, observed.revision, 0);
        }
        if (observed.revision == Long.MAX_VALUE) {
            throw new IllegalStateException("Revision exhausted");
        }

        Slot[] slots = new Slot[observed.slots.length - 1];
        for (int source = 0, destination = 0; source < observed.slots.length; source++) {
            if (source != index) {
                slots[destination++] = observed.slots[source];
            }
        }

        long revision = observed.revision + 1;
        State replacement = new State(revision, observed.lastAssignedId, slots);
        MutationResult success =
                new MutationResult(Status.SUCCESS, revision, reservationId);

        synchronized (commitLock) {
            State current = state;
            if (current != observed) {
                return new MutationResult(Status.STALE_REVISION, current.revision, 0);
            }
            state = replacement;
            return success;
        }
    }
}

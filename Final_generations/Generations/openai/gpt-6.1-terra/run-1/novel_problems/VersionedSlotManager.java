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

        private Snapshot(State state) {
            revision = state.revision;
            slots = new Slot[state.slots.length];
            for (int i = 0; i < slots.length; i++) {
                Slot slot = state.slots[i];
                slots[i] = new Slot(slot.reservationId, slot.start, slot.end);
            }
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

        // Positive only for a successful reserve; otherwise zero.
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

    private final Object publicationLock = new Object();
    private volatile State state = new State(0, 0, new Slot[0]);

    public Snapshot getSnapshot() {
        return new Snapshot(state);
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

        if (observed.revision == 0x7fffffffffffffffL
                || observed.lastAssignedId == 0x7fffffffffffffffL
                || observed.slots.length == 0x7fffffff) {
            throw new IllegalStateException();
        }

        long id = observed.lastAssignedId + 1;
        Slot[] updatedSlots = new Slot[observed.slots.length + 1];
        for (int i = 0; i < observed.slots.length; i++) {
            updatedSlots[i] = observed.slots[i];
        }
        updatedSlots[observed.slots.length] = new Slot(id, start, end);

        State updated = new State(observed.revision + 1, id, updatedSlots);
        State current;
        boolean committed;
        synchronized (publicationLock) {
            current = state;
            committed = current == observed;
            if (committed) {
                state = updated;
            }
        }

        if (!committed) {
            return new MutationResult(Status.STALE_REVISION, current.revision, 0);
        }
        return new MutationResult(Status.SUCCESS, updated.revision, id);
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
        if (observed.revision == 0x7fffffffffffffffL) {
            throw new IllegalStateException();
        }

        Slot[] updatedSlots = new Slot[observed.slots.length - 1];
        for (int i = 0, j = 0; i < observed.slots.length; i++) {
            if (i != index) {
                updatedSlots[j++] = observed.slots[i];
            }
        }

        State updated = new State(
                observed.revision + 1, observed.lastAssignedId, updatedSlots);
        State current;
        boolean committed;
        synchronized (publicationLock) {
            current = state;
            committed = current == observed;
            if (committed) {
                state = updated;
            }
        }

        if (!committed) {
            return new MutationResult(Status.STALE_REVISION, current.revision, 0);
        }
        return new MutationResult(Status.SUCCESS, updated.revision, 0);
    }
}

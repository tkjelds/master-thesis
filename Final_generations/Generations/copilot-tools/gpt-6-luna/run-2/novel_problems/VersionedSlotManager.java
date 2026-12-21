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
        private final long id;
        private final long start;
        private final long end;

        public Slot(long id, long start, long end) {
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

    public static final class Snapshot {
        private final long revision;
        private final Slot[] slots;

        private Snapshot(long revision, Slot[] source) {
            this.revision = revision;
            this.slots = new Slot[source.length];
            for (int i = 0; i < source.length; i++) {
                Slot slot = source[i];
                this.slots[i] = new Slot(slot.id, slot.start, slot.end);
            }
        }

        public long getRevision() {
            return revision;
        }

        public Slot[] getSlots() {
            Slot[] copy = new Slot[slots.length];
            for (int i = 0; i < slots.length; i++) {
                Slot slot = slots[i];
                copy[i] = new Slot(slot.id, slot.start, slot.end);
            }
            return copy;
        }
    }

    public static final class MutationResult {
        private final Status status;
        private final long revision;
        private final long reservationId;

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
        private final long revision;
        private final long lastId;
        private final Slot[] slots;

        private State(long revision, long lastId, Slot[] slots) {
            this.revision = revision;
            this.lastId = lastId;
            this.slots = slots;
        }
    }

    private final Object commitLock = new Object();
    private volatile State state = new State(0L, 0L, new Slot[0]);

    public Snapshot getSnapshot() {
        State captured = state;
        return new Snapshot(captured.revision, captured.slots);
    }

    public MutationResult reserve(long start, long end, long expectedRevision) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be less than end");
        }
        if (expectedRevision < 0) {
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

        Slot[] updatedSlots = new Slot[observed.slots.length + 1];
        for (int i = 0; i < observed.slots.length; i++) {
            updatedSlots[i] = observed.slots[i];
        }

        synchronized (commitLock) {
            State current = state;
            if (current.revision != expectedRevision) {
                return new MutationResult(Status.STALE_REVISION, current.revision, 0L);
            }
            if (current.revision == Long.MAX_VALUE || current.lastId == Long.MAX_VALUE) {
                throw new IllegalStateException("revision or reservation ID space exhausted");
            }

            long id = current.lastId + 1L;
            updatedSlots[updatedSlots.length - 1] = new Slot(id, start, end);
            State updated = new State(current.revision + 1L, id, updatedSlots);
            state = updated;
            return new MutationResult(Status.SUCCESS, updated.revision, id);
        }
    }

    public MutationResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("expectedRevision must not be negative");
        }

        State observed = state;
        if (observed.revision != expectedRevision) {
            return new MutationResult(Status.STALE_REVISION, observed.revision, 0L);
        }

        int found = -1;
        for (int i = 0; i < observed.slots.length; i++) {
            if (observed.slots[i].id == reservationId) {
                found = i;
                break;
            }
        }
        if (found < 0) {
            return new MutationResult(Status.NOT_FOUND, observed.revision, 0L);
        }

        Slot[] updatedSlots = new Slot[observed.slots.length - 1];
        for (int i = 0, j = 0; i < observed.slots.length; i++) {
            if (i != found) {
                updatedSlots[j++] = observed.slots[i];
            }
        }

        synchronized (commitLock) {
            State current = state;
            if (current.revision != expectedRevision) {
                return new MutationResult(Status.STALE_REVISION, current.revision, 0L);
            }
            if (current.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision space exhausted");
            }

            State updated = new State(current.revision + 1L, current.lastId, updatedSlots);
            state = updated;
            return new MutationResult(Status.SUCCESS, updated.revision, reservationId);
        }
    }
}

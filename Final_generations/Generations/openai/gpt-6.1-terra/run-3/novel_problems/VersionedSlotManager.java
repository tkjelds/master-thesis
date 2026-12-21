@VersionedSlotManager.ThreadSafe
public final class VersionedSlotManager {
    @interface ThreadSafe {}

    private static final long MAX_LONG = 9223372036854775807L;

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
    }

    public static final class Snapshot {
        public final long revision;
        private final Slot[] slots;

        private Snapshot(long revision, Slot[] slots) {
            this.revision = revision;
            this.slots = slots;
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

        // Zero for unsuccessful mutations.
        public final long reservationId;

        private MutationResult(Status status, long revision, long reservationId) {
            this.status = status;
            this.revision = revision;
            this.reservationId = reservationId;
        }
    }

    private static final class State {
        final long revision;
        final long lastId;
        final Slot[] slots;

        State(long revision, long lastId, Slot[] slots) {
            this.revision = revision;
            this.lastId = lastId;
            this.slots = slots;
        }
    }

    private static final class CommitLock {
    }

    private final CommitLock commitLock = new CommitLock();
    private volatile State state = new State(0, 0, new Slot[0]);

    public Snapshot getSnapshot() {
        State observed = state;
        Slot[] copies = new Slot[observed.slots.length];
        for (int i = 0; i < copies.length; i++) {
            Slot slot = observed.slots[i];
            copies[i] = new Slot(slot.reservationId, slot.start, slot.end);
        }
        return new Snapshot(observed.revision, copies);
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

        if (observed.revision == MAX_LONG || observed.lastId == MAX_LONG) {
            throw new IllegalStateException("Revision or reservation ID exhausted");
        }

        Slot[] updated = new Slot[observed.slots.length + 1];
        for (int i = 0; i < observed.slots.length; i++) {
            updated[i] = observed.slots[i];
        }
        long id = observed.lastId + 1;
        updated[observed.slots.length] = new Slot(id, start, end);
        State replacement = new State(observed.revision + 1, id, updated);

        // Only validation and publication are serialized; scanning and copying
        // use the immutable observed state outside the monitor.
        synchronized (commitLock) {
            if (state != observed) {
                return new MutationResult(Status.STALE_REVISION, state.revision, 0);
            }
            state = replacement;
            return new MutationResult(Status.SUCCESS, replacement.revision, id);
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
        if (observed.revision == MAX_LONG) {
            throw new IllegalStateException("Revision exhausted");
        }

        Slot[] updated = new Slot[observed.slots.length - 1];
        for (int i = 0, j = 0; i < observed.slots.length; i++) {
            if (i != index) {
                updated[j++] = observed.slots[i];
            }
        }
        State replacement =
                new State(observed.revision + 1, observed.lastId, updated);

        synchronized (commitLock) {
            if (state != observed) {
                return new MutationResult(Status.STALE_REVISION, state.revision, 0);
            }
            state = replacement;
            return new MutationResult(
                    Status.SUCCESS, replacement.revision, reservationId);
        }
    }
}

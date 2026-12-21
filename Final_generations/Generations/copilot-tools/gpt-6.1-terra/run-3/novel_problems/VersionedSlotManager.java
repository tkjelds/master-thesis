@VersionedSlotManager.ThreadSafe
public final class VersionedSlotManager {
    @interface ThreadSafe {}

    public enum Status {
        SUCCESS, STALE_REVISION, CONFLICT, NOT_FOUND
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
        public final Slot[] slots;

        private Snapshot(long revision, Slot[] slots) {
            this.revision = revision;
            this.slots = slots;
        }
    }

    public static final class MutationResult {
        public final Status status;
        public final long revision;
        // Zero indicates that no reservation ID was assigned.
        public final long reservationId;

        private MutationResult(Status status, long revision, long reservationId) {
            this.status = status;
            this.revision = revision;
            this.reservationId = reservationId;
        }
    }

    private static final long MAX_VALUE = 9223372036854775807L;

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

    private final Object commitLock = new Object();
    private volatile State state = new State(0, 0, new Slot[0]);

    public Snapshot getSnapshot() {
        State captured = state;
        Slot[] copies = new Slot[captured.slots.length];
        for (int i = 0; i < copies.length; i++) {
            Slot slot = captured.slots[i];
            copies[i] = new Slot(slot.reservationId, slot.start, slot.end);
        }
        return new Snapshot(captured.revision, copies);
    }

    public MutationResult reserve(long start, long end, long expectedRevision) {
        if (start >= end || expectedRevision < 0) {
            throw new IllegalArgumentException();
        }

        State captured = state;
        if (captured.revision != expectedRevision) {
            return new MutationResult(Status.STALE_REVISION, captured.revision, 0);
        }

        for (int i = 0; i < captured.slots.length; i++) {
            Slot slot = captured.slots[i];
            if (start <= slot.end && slot.start <= end) {
                return new MutationResult(Status.CONFLICT, captured.revision, 0);
            }
        }

        if (captured.revision == MAX_VALUE || captured.lastId == MAX_VALUE
                || captured.slots.length == 2147483647) {
            return commit(captured, null, null);
        }

        long id = captured.lastId + 1;
        Slot[] slots = new Slot[captured.slots.length + 1];
        for (int i = 0; i < captured.slots.length; i++) {
            slots[i] = captured.slots[i];
        }
        slots[captured.slots.length] = new Slot(id, start, end);

        State next = new State(captured.revision + 1, id, slots);
        MutationResult result = new MutationResult(Status.SUCCESS, next.revision, id);
        return commit(captured, next, result);
    }

    public MutationResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0) {
            throw new IllegalArgumentException();
        }

        State captured = state;
        if (captured.revision != expectedRevision) {
            return new MutationResult(Status.STALE_REVISION, captured.revision, 0);
        }

        int found = -1;
        for (int i = 0; i < captured.slots.length; i++) {
            if (captured.slots[i].reservationId == reservationId) {
                found = i;
                break;
            }
        }
        if (found < 0) {
            return new MutationResult(Status.NOT_FOUND, captured.revision, 0);
        }
        if (captured.revision == MAX_VALUE) {
            return commit(captured, null, null);
        }

        Slot[] slots = new Slot[captured.slots.length - 1];
        for (int i = 0, j = 0; i < captured.slots.length; i++) {
            if (i != found) {
                slots[j++] = captured.slots[i];
            }
        }

        State next = new State(captured.revision + 1, captured.lastId, slots);
        MutationResult result = new MutationResult(Status.SUCCESS, next.revision, 0);
        return commit(captured, next, result);
    }

    private MutationResult commit(State captured, State next, MutationResult result) {
        synchronized (commitLock) {
            if (state != captured) {
                return new MutationResult(Status.STALE_REVISION, state.revision, 0);
            }
            if (next == null) {
                throw new IllegalStateException("Revision, ID, or capacity exhausted");
            }
            state = next;
            return result;
        }
    }
}

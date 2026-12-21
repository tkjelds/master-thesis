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
            if (reservationId <= 0) {
                throw new IllegalArgumentException("reservationId must be positive");
            }
            if (start >= end) {
                throw new IllegalArgumentException("start must be less than end");
            }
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

        private Snapshot(long revision, Slot[] source) {
            this.revision = revision;
            this.slots = new Slot[source.length];
            for (int i = 0; i < source.length; i++) {
                Slot slot = source[i];
                this.slots[i] = new Slot(slot.reservationId, slot.start, slot.end);
            }
        }

        public long getRevision() {
            return revision;
        }

        public int size() {
            return slots.length;
        }

        public Slot getSlot(int index) {
            Slot slot = slots[index];
            return new Slot(slot.reservationId, slot.start, slot.end);
        }

        public Slot[] getSlots() {
            Slot[] copy = new Slot[slots.length];
            for (int i = 0; i < slots.length; i++) {
                Slot slot = slots[i];
                copy[i] = new Slot(slot.reservationId, slot.start, slot.end);
            }
            return copy;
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
        final Slot[] slots;

        State(long revision, Slot[] slots) {
            this.revision = revision;
            this.slots = slots;
        }
    }

    private final Object writerLock = new Object();
    private volatile State state = new State(0, new Slot[0]);
    private long lastReservationId;

    public VersionedSlotManager() {
    }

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

        synchronized (writerLock) {
            State current = state;
            if (expectedRevision != current.revision) {
                return new MutationResult(Status.STALE_REVISION, current.revision, 0);
            }

            for (Slot slot : current.slots) {
                if (start <= slot.end && end >= slot.start) {
                    return new MutationResult(Status.CONFLICT, current.revision, 0);
                }
            }

            if (current.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            if (lastReservationId == Long.MAX_VALUE) {
                throw new IllegalStateException("reservation ID overflow");
            }

            long newId = lastReservationId + 1;
            Slot[] updatedSlots = new Slot[current.slots.length + 1];
            System.arraycopy(current.slots, 0, updatedSlots, 0, current.slots.length);
            updatedSlots[current.slots.length] = new Slot(newId, start, end);

            long newRevision = current.revision + 1;
            State updated = new State(newRevision, updatedSlots);
            lastReservationId = newId;
            state = updated;
            return new MutationResult(Status.SUCCESS, newRevision, newId);
        }
    }

    public MutationResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("expectedRevision must not be negative");
        }

        synchronized (writerLock) {
            State current = state;
            if (expectedRevision != current.revision) {
                return new MutationResult(Status.STALE_REVISION, current.revision, 0);
            }

            int index = -1;
            for (int i = 0; i < current.slots.length; i++) {
                if (current.slots[i].reservationId == reservationId) {
                    index = i;
                    break;
                }
            }
            if (index < 0) {
                return new MutationResult(Status.NOT_FOUND, current.revision, 0);
            }

            if (current.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }

            Slot[] updatedSlots = new Slot[current.slots.length - 1];
            System.arraycopy(current.slots, 0, updatedSlots, 0, index);
            System.arraycopy(current.slots, index + 1, updatedSlots, index,
                    current.slots.length - index - 1);

            long newRevision = current.revision + 1;
            state = new State(newRevision, updatedSlots);
            return new MutationResult(Status.SUCCESS, newRevision, reservationId);
        }
    }
}

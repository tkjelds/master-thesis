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
        private final long reservationId;
        private final long start;
        private final long end;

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
        private final long revision;
        private final Slot[] slots;

        private Snapshot(long revision, Slot[] source) {
            this.revision = revision;
            this.slots = new Slot[source.length];
            for (int i = 0; i < source.length; i++) {
                Slot slot = source[i];
                this.slots[i] = new Slot(
                    slot.reservationId, slot.start, slot.end);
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

        /**
         * The resulting revision on success, or the observed current revision
         * when the operation did not succeed.
         */
        public long getRevision() {
            return revision;
        }

        /**
         * The assigned ID for a successful reservation. For cancellation,
         * this is the requested ID; failed reservations return zero.
         */
        public long getReservationId() {
            return reservationId;
        }
    }

    private static final class State {
        private final long revision;
        private final Slot[] slots;

        private State(long revision, Slot[] slots) {
            this.revision = revision;
            this.slots = slots;
        }
    }

    private final Object writeLock = new Object();
    private volatile State state = new State(0L, new Slot[0]);
    private long nextId = 1L;
    private boolean idsExhausted;

    public Snapshot getSnapshot() {
        State captured = state;
        return new Snapshot(captured.revision, captured.slots);
    }

    public MutationResult reserve(
            long start, long end, long expectedRevision) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be less than end");
        }
        if (expectedRevision < 0L) {
            throw new IllegalArgumentException("expectedRevision must be nonnegative");
        }

        synchronized (writeLock) {
            State current = state;

            if (expectedRevision != current.revision) {
                return new MutationResult(
                    Status.STALE_REVISION, current.revision, 0L);
            }

            for (Slot slot : current.slots) {
                if (slot.start <= end && start <= slot.end) {
                    return new MutationResult(
                        Status.CONFLICT, current.revision, 0L);
                }
            }

            if (current.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision space exhausted");
            }
            if (idsExhausted) {
                throw new IllegalStateException("reservation ID space exhausted");
            }

            long assignedId = nextId;
            if (assignedId == Long.MAX_VALUE) {
                idsExhausted = true;
            } else {
                nextId = assignedId + 1L;
            }

            Slot[] updated = new Slot[current.slots.length + 1];
            System.arraycopy(current.slots, 0, updated, 0, current.slots.length);
            updated[current.slots.length] = new Slot(assignedId, start, end);

            long newRevision = current.revision + 1L;
            state = new State(newRevision, updated);
            return new MutationResult(Status.SUCCESS, newRevision, assignedId);
        }
    }

    public MutationResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0L) {
            throw new IllegalArgumentException("expectedRevision must be nonnegative");
        }

        synchronized (writeLock) {
            State current = state;

            if (expectedRevision != current.revision) {
                return new MutationResult(
                    Status.STALE_REVISION, current.revision, reservationId);
            }

            int foundIndex = -1;
            for (int i = 0; i < current.slots.length; i++) {
                if (current.slots[i].reservationId == reservationId) {
                    foundIndex = i;
                    break;
                }
            }

            if (foundIndex < 0) {
                return new MutationResult(
                    Status.NOT_FOUND, current.revision, reservationId);
            }

            if (current.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision space exhausted");
            }

            Slot[] updated = new Slot[current.slots.length - 1];
            if (foundIndex > 0) {
                System.arraycopy(current.slots, 0, updated, 0, foundIndex);
            }
            if (foundIndex < current.slots.length - 1) {
                System.arraycopy(
                    current.slots,
                    foundIndex + 1,
                    updated,
                    foundIndex,
                    current.slots.length - foundIndex - 1);
            }

            long newRevision = current.revision + 1L;
            state = new State(newRevision, updated);
            return new MutationResult(Status.SUCCESS, newRevision, reservationId);
        }
    }
}

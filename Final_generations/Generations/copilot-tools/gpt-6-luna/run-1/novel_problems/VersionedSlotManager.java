@VersionedSlotManager.ThreadSafe
public final class VersionedSlotManager {
    @interface ThreadSafe {}

    public enum MutationStatus {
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

        private Snapshot(long revision, Slot[] slots) {
            this.revision = revision;
            this.slots = copySlots(slots);
        }

        public long getRevision() {
            return revision;
        }

        public Slot[] getSlots() {
            return copySlots(slots);
        }
    }

    public static final class ReserveResult {
        private final MutationStatus status;
        private final long revision;
        private final long reservationId;

        private ReserveResult(MutationStatus status, long revision, long reservationId) {
            this.status = status;
            this.revision = revision;
            this.reservationId = reservationId;
        }

        public MutationStatus getStatus() {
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
        private final MutationStatus status;
        private final long revision;

        private CancelResult(MutationStatus status, long revision) {
            this.status = status;
            this.revision = revision;
        }

        public MutationStatus getStatus() {
            return status;
        }

        public long getRevision() {
            return revision;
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

    private final Object commitLock = new Object();
    private volatile State state = new State(0L, new Slot[0]);
    private long nextReservationId = 1L;
    private boolean reservationIdsExhausted;

    public Snapshot getSnapshot() {
        State captured = state;
        return new Snapshot(captured.revision, captured.slots);
    }

    public ReserveResult reserve(long start, long end, long expectedRevision) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be less than end");
        }
        if (expectedRevision < 0L) {
            throw new IllegalArgumentException("expectedRevision must not be negative");
        }

        State observed = state;
        if (observed.revision != expectedRevision) {
            return new ReserveResult(MutationStatus.STALE_REVISION, observed.revision, 0L);
        }

        for (Slot slot : observed.slots) {
            if (start <= slot.end && slot.start <= end) {
                State current = state;
                if (current != observed) {
                    return new ReserveResult(
                            MutationStatus.STALE_REVISION, current.revision, 0L);
                }
                return new ReserveResult(MutationStatus.CONFLICT, observed.revision, 0L);
            }
        }

        synchronized (commitLock) {
            State current = state;
            if (current != observed) {
                return new ReserveResult(
                        MutationStatus.STALE_REVISION, current.revision, 0L);
            }
            if (current.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision exhausted");
            }
            if (reservationIdsExhausted) {
                throw new IllegalStateException("reservation IDs exhausted");
            }

            long id = nextReservationId;
            Slot[] updatedSlots = new Slot[current.slots.length + 1];
            System.arraycopy(current.slots, 0, updatedSlots, 0, current.slots.length);
            updatedSlots[current.slots.length] = new Slot(id, start, end);

            long updatedRevision = current.revision + 1L;
            if (id == Long.MAX_VALUE) {
                reservationIdsExhausted = true;
            } else {
                nextReservationId = id + 1L;
            }
            state = new State(updatedRevision, updatedSlots);
            return new ReserveResult(MutationStatus.SUCCESS, updatedRevision, id);
        }
    }

    public CancelResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0L) {
            throw new IllegalArgumentException("expectedRevision must not be negative");
        }

        State observed = state;
        if (observed.revision != expectedRevision) {
            return new CancelResult(MutationStatus.STALE_REVISION, observed.revision);
        }

        int index = -1;
        for (int i = 0; i < observed.slots.length; i++) {
            if (observed.slots[i].id == reservationId) {
                index = i;
                break;
            }
        }

        if (index < 0) {
            State current = state;
            if (current != observed) {
                return new CancelResult(MutationStatus.STALE_REVISION, current.revision);
            }
            return new CancelResult(MutationStatus.NOT_FOUND, observed.revision);
        }

        synchronized (commitLock) {
            State current = state;
            if (current != observed) {
                return new CancelResult(MutationStatus.STALE_REVISION, current.revision);
            }
            if (current.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision exhausted");
            }

            Slot[] updatedSlots = new Slot[current.slots.length - 1];
            System.arraycopy(current.slots, 0, updatedSlots, 0, index);
            System.arraycopy(
                    current.slots,
                    index + 1,
                    updatedSlots,
                    index,
                    current.slots.length - index - 1);

            long updatedRevision = current.revision + 1L;
            state = new State(updatedRevision, updatedSlots);
            return new CancelResult(MutationStatus.SUCCESS, updatedRevision);
        }
    }

    private static Slot[] copySlots(Slot[] slots) {
        Slot[] copy = new Slot[slots.length];
        for (int i = 0; i < slots.length; i++) {
            Slot slot = slots[i];
            copy[i] = new Slot(slot.id, slot.start, slot.end);
        }
        return copy;
    }
}

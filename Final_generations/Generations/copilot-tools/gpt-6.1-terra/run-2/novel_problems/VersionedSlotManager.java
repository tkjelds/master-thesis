@VersionedSlotManager.ThreadSafe
public final class VersionedSlotManager {
    @interface ThreadSafe {}

    public enum ReserveStatus {
        SUCCESS, STALE_REVISION, CONFLICT
    }

    public enum CancelStatus {
        SUCCESS, STALE_REVISION, NOT_FOUND
    }

    public static final class Slot {
        public final long id;
        public final long start;
        public final long end;

        private Slot(long id, long start, long end) {
            this.id = id;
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
                Slot slot = slots[i];
                copy[i] = new Slot(slot.id, slot.start, slot.end);
            }
            return copy;
        }
    }

    public static final class ReserveResult {
        public final ReserveStatus status;
        public final long revision;
        // Zero indicates that no reservation was assigned.
        public final long reservationId;

        private ReserveResult(ReserveStatus status, long revision, long reservationId) {
            this.status = status;
            this.revision = revision;
            this.reservationId = reservationId;
        }
    }

    public static final class CancelResult {
        public final CancelStatus status;
        public final long revision;

        private CancelResult(CancelStatus status, long revision) {
            this.status = status;
            this.revision = revision;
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

    private final Object commitLock = new Object();
    private volatile State state = new State(0L, 0L, new Slot[0]);

    public Snapshot getSnapshot() {
        State observed = state;
        Slot[] copy = new Slot[observed.slots.length];
        for (int i = 0; i < copy.length; i++) {
            Slot slot = observed.slots[i];
            copy[i] = new Slot(slot.id, slot.start, slot.end);
        }
        return new Snapshot(observed.revision, copy);
    }

    public ReserveResult reserve(long start, long end, long expectedRevision) {
        if (start >= end || expectedRevision < 0) {
            throw new IllegalArgumentException();
        }

        for (;;) {
            State observed = state;
            if (observed.revision != expectedRevision) {
                return new ReserveResult(ReserveStatus.STALE_REVISION, observed.revision, 0L);
            }

            for (Slot slot : observed.slots) {
                if (start <= slot.end && slot.start <= end) {
                    return new ReserveResult(ReserveStatus.CONFLICT, observed.revision, 0L);
                }
            }

            if (observed.revision == Long.MAX_VALUE || observed.lastId == Long.MAX_VALUE) {
                throw new IllegalStateException("Revision or reservation ID exhausted");
            }
            if (observed.slots.length == Integer.MAX_VALUE) {
                throw new IllegalStateException("Slot capacity exhausted");
            }

            long id = observed.lastId + 1;
            Slot[] slots = new Slot[observed.slots.length + 1];
            for (int i = 0; i < observed.slots.length; i++) {
                slots[i] = observed.slots[i];
            }
            slots[observed.slots.length] = new Slot(id, start, end);
            State updated = new State(observed.revision + 1, id, slots);
            ReserveResult result = new ReserveResult(ReserveStatus.SUCCESS, updated.revision, id);

            synchronized (commitLock) {
                if (state == observed) {
                    state = updated;
                    return result;
                }
            }
        }
    }

    public CancelResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0) {
            throw new IllegalArgumentException();
        }

        for (;;) {
            State observed = state;
            if (observed.revision != expectedRevision) {
                return new CancelResult(CancelStatus.STALE_REVISION, observed.revision);
            }

            int index = -1;
            for (int i = 0; i < observed.slots.length; i++) {
                if (observed.slots[i].id == reservationId) {
                    index = i;
                    break;
                }
            }
            if (index < 0) {
                return new CancelResult(CancelStatus.NOT_FOUND, observed.revision);
            }
            if (observed.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("Revision exhausted");
            }

            Slot[] slots = new Slot[observed.slots.length - 1];
            for (int i = 0, j = 0; i < observed.slots.length; i++) {
                if (i != index) {
                    slots[j++] = observed.slots[i];
                }
            }
            State updated = new State(observed.revision + 1, observed.lastId, slots);
            CancelResult result = new CancelResult(CancelStatus.SUCCESS, updated.revision);

            synchronized (commitLock) {
                if (state == observed) {
                    state = updated;
                    return result;
                }
            }
        }
    }
}

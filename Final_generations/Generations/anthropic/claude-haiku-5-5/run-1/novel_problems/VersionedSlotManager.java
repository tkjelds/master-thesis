@VersionedSlotManager.ThreadSafe
public final class VersionedSlotManager {
    @interface ThreadSafe {}


    /** Immutable, detached view of one reserved closed interval [start, end]. */
    public static final class Slot {
        private final long id;
        private final long start;
        private final long end;

        Slot(long id, long start, long end) {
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

        @Override
        public String toString() {
            return "Slot[id=" + id + ", start=" + start + ", end=" + end + "]";
        }
    }

    /** Immutable snapshot containing copied slots and the revision captured with them. */
    public static final class Snapshot {
        private final long revision;
        private final Slot[] slots;

        Snapshot(long revision, Slot[] source) {
            this.revision = revision;
            this.slots = copyArray(source);
        }

        public long getRevision() {
            return revision;
        }

        /** Returns a fresh copy of the slots; mutating the returned array does not affect the snapshot. */
        public Slot[] getSlots() {
            return copyArray(slots);
        }

        public int size() {
            return slots.length;
        }
    }

    public enum MutationStatus {
        SUCCESS,
        STALE_REVISION,
        CONFLICT,
        NOT_FOUND
    }

    /** Result of reserve(). reservationId is meaningful only when status is SUCCESS (otherwise 0). */
    public static final class ReserveResult {
        private final MutationStatus status;
        private final long revision;
        private final long reservationId;

        ReserveResult(MutationStatus status, long revision, long reservationId) {
            this.status = status;
            this.revision = revision;
            this.reservationId = reservationId;
        }

        public MutationStatus getStatus() {
            return status;
        }

        /** Resulting revision on SUCCESS; observed current revision otherwise. */
        public long getRevision() {
            return revision;
        }

        public long getReservationId() {
            return reservationId;
        }
    }

    /** Result of cancel(). revision is the resulting revision on SUCCESS; observed current revision otherwise. */
    public static final class CancelResult {
        private final MutationStatus status;
        private final long revision;

        CancelResult(MutationStatus status, long revision) {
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

    /**
     * Immutable published state. Slots are kept sorted by start and are pairwise disjoint,
     * so ends are also strictly increasing. A new State (and new arrays) is created for every
     * successful write; existing states are never modified, so readers need no locks.
     */
    private static final class State {
        final long revision;
        final long nextId;
        final Slot[] slots;

        State(long revision, long nextId, Slot[] slots) {
            this.revision = revision;
            this.nextId = nextId;
            this.slots = slots;
        }
    }

    private static final Slot[] EMPTY = new Slot[0];

    /** Guards writers only. Readers use the volatile published state without locking. */
    private final Object writeLock = new Object();

    /** Published atomically; a reader sees revision and slots captured together. */
    private volatile State state = new State(0L, 1L, EMPTY);

    public VersionedSlotManager() {
    }

    /**
     * Returns a consistent snapshot of the current slots and revision.
     * Never blocks on writers.
     */
    public Snapshot getSnapshot() {
        State s = state;
        return new Snapshot(s.revision, s.slots);
    }

    /**
     * Attempts to reserve the closed interval [start, end].
     * Checks revision first (STALE_REVISION), then overlaps (CONFLICT), then performs the write.
     * Never waits; the only blocking is the short write monitor.
     *
     * @throws IllegalArgumentException if start >= end or expectedRevision < 0
     * @throws IllegalStateException if the revision or ID counter would overflow on success
     */
    public ReserveResult reserve(long start, long end, long expectedRevision) {
        if (start >= end) {
            throw new IllegalArgumentException("Invalid interval: start must be < end");
        }
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("expectedRevision must be non-negative");
        }

        synchronized (writeLock) {
            State cur = state;

            if (expectedRevision != cur.revision) {
                return new ReserveResult(MutationStatus.STALE_REVISION, cur.revision, 0L);
            }

            // Find first slot whose end >= start. Since slots are disjoint and sorted,
            // this is the only candidate that can overlap [start, end].
            int pos = lowerBoundByEnd(cur.slots, start);
            if (pos < cur.slots.length && cur.slots[pos].start <= end) {
                return new ReserveResult(MutationStatus.CONFLICT, cur.revision, 0L);
            }

            if (cur.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("Revision overflow");
            }
            if (cur.nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("Reservation ID overflow");
            }

            long id = cur.nextId;
            Slot[] old = cur.slots;
            Slot[] next = new Slot[old.length + 1];
            System.arraycopy(old, 0, next, 0, pos);
            next[pos] = new Slot(id, start, end);
            System.arraycopy(old, pos, next, pos + 1, old.length - pos);

            long newRevision = cur.revision + 1;
            state = new State(newRevision, cur.nextId + 1, next);
            return new ReserveResult(MutationStatus.SUCCESS, newRevision, id);
        }
    }

    /**
     * Attempts to cancel the reservation with the given ID.
     * Checks revision first (STALE_REVISION), then existence (NOT_FOUND), then performs the write.
     *
     * @throws IllegalArgumentException if expectedRevision < 0
     * @throws IllegalStateException if the revision would overflow on success
     */
    public CancelResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("expectedRevision must be non-negative");
        }

        synchronized (writeLock) {
            State cur = state;

            if (expectedRevision != cur.revision) {
                return new CancelResult(MutationStatus.STALE_REVISION, cur.revision);
            }

            int index = -1;
            for (int i = 0; i < cur.slots.length; i++) {
                if (cur.slots[i].id == reservationId) {
                    index = i;
                    break;
                }
            }
            if (index < 0) {
                return new CancelResult(MutationStatus.NOT_FOUND, cur.revision);
            }

            if (cur.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("Revision overflow");
            }

            Slot[] old = cur.slots;
            Slot[] next = new Slot[old.length - 1];
            System.arraycopy(old, 0, next, 0, index);
            System.arraycopy(old, index + 1, next, index, old.length - index - 1);

            long newRevision = cur.revision + 1;
            state = new State(newRevision, cur.nextId, next);
            return new CancelResult(MutationStatus.SUCCESS, newRevision);
        }
    }

    /** Returns the first index i such that slots[i].end >= value, or slots.length if none. */
    private static int lowerBoundByEnd(Slot[] slots, long value) {
        int lo = 0;
        int hi = slots.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (slots[mid].end < value) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private static Slot[] copyArray(Slot[] source) {
        Slot[] copy = new Slot[source.length];
        System.arraycopy(source, 0, copy, 0, source.length);
        return copy;
    }
}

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

    public static final class Snapshot {
        private final long revision;
        private final Slot[] slots;

        Snapshot(long revision, Slot[] slots) {
            this.revision = revision;
            this.slots = slots;
        }

        public long getRevision() {
            return revision;
        }

        public int size() {
            return slots.length;
        }

        /** Returns a fresh copy of the slot array; Slot objects are immutable. */
        public Slot[] getSlots() {
            Slot[] copy = new Slot[slots.length];
            for (int i = 0; i < slots.length; i++) {
                copy[i] = slots[i];
            }
            return copy;
        }
    }

    public static final class ReserveResult {
        private final Status status;
        private final long revision;
        private final long reservationId;

        ReserveResult(Status status, long revision, long reservationId) {
            this.status = status;
            this.revision = revision;
            this.reservationId = reservationId;
        }

        public Status getStatus() {
            return status;
        }

        /** Resulting revision on success; observed current revision otherwise. */
        public long getRevision() {
            return revision;
        }

        /** Assigned positive ID on success; 0 otherwise. */
        public long getReservationId() {
            return reservationId;
        }
    }

    public static final class CancelResult {
        private final Status status;
        private final long revision;

        CancelResult(Status status, long revision) {
            this.status = status;
            this.revision = revision;
        }

        public Status getStatus() {
            return status;
        }

        /** Resulting revision on success; observed current revision otherwise. */
        public long getRevision() {
            return revision;
        }
    }

    /** Immutable published state. Never mutated after publication. */
    private static final class State {
        final long revision;
        final long nextId;
        final Slot[] slots; // sorted by start, immutable contents

        State(long revision, long nextId, Slot[] slots) {
            this.revision = revision;
            this.nextId = nextId;
            this.slots = slots;
        }
    }

    // Writes are serialized by this monitor (they must be: each successful
    // write advances the single global revision). Reads never take the lock;
    // they read an immutable state published through a volatile reference.
    private final Object writeLock = new Object();
    private volatile State state = new State(0L, 1L, new Slot[0]);

    public VersionedSlotManager() {
    }

    /**
     * Returns a consistent snapshot of slots and the revision captured with them.
     * Lock-free: reads a single immutable published state.
     */
    public Snapshot getSnapshot() {
        State s = state;
        return new Snapshot(s.revision, s.slots);
    }

    /**
     * Reserves the closed interval [start, end] if expectedRevision matches the
     * current revision and no existing slot overlaps (touching endpoints conflict).
     * Never blocks beyond the write monitor; returns immediately with a status.
     *
     * @throws IllegalArgumentException if start >= end or expectedRevision < 0
     * @throws IllegalStateException if a successful write would overflow the
     *         revision or ID counter
     */
    public ReserveResult reserve(long start, long end, long expectedRevision) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be < end");
        }
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("expectedRevision must be non-negative");
        }

        synchronized (writeLock) {
            State s = state;

            if (expectedRevision != s.revision) {
                return new ReserveResult(Status.STALE_REVISION, s.revision, 0L);
            }

            for (Slot existing : s.slots) {
                if (start <= existing.end && existing.start <= end) {
                    return new ReserveResult(Status.CONFLICT, s.revision, 0L);
                }
            }

            if (s.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            if (s.nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("reservation ID overflow");
            }

            long id = s.nextId;
            Slot slot = new Slot(id, start, end);

            int n = s.slots.length;
            int pos = 0;
            while (pos < n && s.slots[pos].start <= start) {
                pos++;
            }
            Slot[] next = new Slot[n + 1];
            for (int i = 0; i < pos; i++) {
                next[i] = s.slots[i];
            }
            next[pos] = slot;
            for (int i = pos; i < n; i++) {
                next[i + 1] = s.slots[i];
            }

            long newRevision = s.revision + 1;
            state = new State(newRevision, s.nextId + 1, next);
            return new ReserveResult(Status.SUCCESS, newRevision, id);
        }
    }

    /**
     * Cancels the reservation with the given ID if expectedRevision matches the
     * current revision. A stale revision takes precedence over not-found.
     *
     * @throws IllegalArgumentException if expectedRevision < 0
     * @throws IllegalStateException if a successful write would overflow the revision
     */
    public CancelResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("expectedRevision must be non-negative");
        }

        synchronized (writeLock) {
            State s = state;

            if (expectedRevision != s.revision) {
                return new CancelResult(Status.STALE_REVISION, s.revision);
            }

            int n = s.slots.length;
            int index = -1;
            for (int i = 0; i < n; i++) {
                if (s.slots[i].id == reservationId) {
                    index = i;
                    break;
                }
            }
            if (index < 0) {
                return new CancelResult(Status.NOT_FOUND, s.revision);
            }

            if (s.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }

            Slot[] next = new Slot[n - 1];
            int j = 0;
            for (int i = 0; i < n; i++) {
                if (i != index) {
                    next[j++] = s.slots[i];
                }
            }

            long newRevision = s.revision + 1;
            state = new State(newRevision, s.nextId, next);
            return new CancelResult(Status.SUCCESS, newRevision);
        }
    }
}

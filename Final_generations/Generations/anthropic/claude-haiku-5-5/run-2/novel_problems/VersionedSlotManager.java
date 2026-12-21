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

        public Slot[] getSlots() {
            Slot[] copy = new Slot[slots.length];
            for (int i = 0; i < slots.length; i++) {
                Slot s = slots[i];
                copy[i] = new Slot(s.getId(), s.getStart(), s.getEnd());
            }
            return copy;
        }
    }

    public static final class MutationResult {
        private final Status status;
        private final long revision;
        private final long reservationId;

        MutationResult(Status status, long revision, long reservationId) {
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

    // Immutable published state. Arrays are never modified after publication.
    private static final class State {
        final long revision;
        final long nextId;
        final long[] ids;
        final long[] starts;
        final long[] ends;
        final int count;

        State(long revision, long nextId, long[] ids, long[] starts, long[] ends, int count) {
            this.revision = revision;
            this.nextId = nextId;
            this.ids = ids;
            this.starts = starts;
            this.ends = ends;
            this.count = count;
        }
    }

    private final Object writeLock = new Object();
    private volatile State state;

    public VersionedSlotManager() {
        this.state = new State(0L, 1L, new long[0], new long[0], new long[0], 0);
    }

    public Snapshot getSnapshot() {
        State s = state;
        Slot[] slots = new Slot[s.count];
        for (int i = 0; i < s.count; i++) {
            slots[i] = new Slot(s.ids[i], s.starts[i], s.ends[i]);
        }
        return new Snapshot(s.revision, slots);
    }

    public MutationResult reserve(long start, long end, long expectedRevision) {
        if (start >= end) {
            throw new IllegalArgumentException("Invalid interval: start must be < end");
        }
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("Negative expected revision");
        }
        synchronized (writeLock) {
            State s = state;
            if (expectedRevision != s.revision) {
                return new MutationResult(Status.STALE_REVISION, s.revision, 0L);
            }
            for (int i = 0; i < s.count; i++) {
                // Closed intervals: touching endpoints conflict.
                if (start <= s.ends[i] && s.starts[i] <= end) {
                    return new MutationResult(Status.CONFLICT, s.revision, 0L);
                }
            }
            if (s.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("Revision overflow");
            }
            if (s.nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("Reservation ID overflow");
            }
            int n = s.count;
            long[] ids = new long[n + 1];
            long[] starts = new long[n + 1];
            long[] ends = new long[n + 1];
            System.arraycopy(s.ids, 0, ids, 0, n);
            System.arraycopy(s.starts, 0, starts, 0, n);
            System.arraycopy(s.ends, 0, ends, 0, n);
            long newId = s.nextId;
            ids[n] = newId;
            starts[n] = start;
            ends[n] = end;
            long newRevision = s.revision + 1;
            state = new State(newRevision, newId + 1, ids, starts, ends, n + 1);
            return new MutationResult(Status.SUCCESS, newRevision, newId);
        }
    }

    public MutationResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("Negative expected revision");
        }
        synchronized (writeLock) {
            State s = state;
            if (expectedRevision != s.revision) {
                return new MutationResult(Status.STALE_REVISION, s.revision, 0L);
            }
            int index = -1;
            for (int i = 0; i < s.count; i++) {
                if (s.ids[i] == reservationId) {
                    index = i;
                    break;
                }
            }
            if (index < 0) {
                return new MutationResult(Status.NOT_FOUND, s.revision, 0L);
            }
            if (s.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("Revision overflow");
            }
            int n = s.count - 1;
            long[] ids = new long[n];
            long[] starts = new long[n];
            long[] ends = new long[n];
            int out = 0;
            for (int i = 0; i < s.count; i++) {
                if (i == index) {
                    continue;
                }
                ids[out] = s.ids[i];
                starts[out] = s.starts[i];
                ends[out] = s.ends[i];
                out++;
            }
            long newRevision = s.revision + 1;
            state = new State(newRevision, s.nextId, ids, starts, ends, n);
            return new MutationResult(Status.SUCCESS, newRevision, reservationId);
        }
    }
}

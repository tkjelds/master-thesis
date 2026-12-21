@VersionedSlotManager.ThreadSafe
public class VersionedSlotManager {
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

        private Slot(long id, long start, long end) {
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
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Slot)) return false;
            Slot s = (Slot) o;
            return id == s.id && start == s.start && end == s.end;
        }

        @Override
        public int hashCode() {
            int h = Long.hashCode(id);
            h = 31 * h + Long.hashCode(start);
            h = 31 * h + Long.hashCode(end);
            return h;
        }

        @Override
        public String toString() {
            return "Slot{id=" + id + ", [" + start + ", " + end + "]}";
        }
    }

    public static final class Snapshot {
        private final long revision;
        private final Slot[] slots; // private; Slot is immutable

        private Snapshot(long revision, Slot[] slots) {
            this.revision = revision;
            this.slots = slots;
        }

        public long getRevision() {
            return revision;
        }

        public int size() {
            return slots.length;
        }

        // Returns a fresh copy each call.
        public Slot[] getSlots() {
            return slots.clone();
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

        // Resulting revision on success, observed revision otherwise.
        public long getRevision() {
            return revision;
        }

        // Assigned ID on reserve success; for cancel success, the cancelled ID;
        // 0 otherwise.
        public long getReservationId() {
            return reservationId;
        }

        @Override
        public String toString() {
            return "MutationResult{" + status + ", revision=" + revision
                    + ", id=" + reservationId + "}";
        }
    }

    // Immutable published state; revision and slots always captured together.
    private static final class State {
        final long revision;
        final long nextId;
        final Slot[] slots; // sorted by start, never mutated after construction

        State(long revision, long nextId, Slot[] slots) {
            this.revision = revision;
            this.nextId = nextId;
            this.slots = slots;
        }
    }

    private final Object writeLock = new Object();
    private volatile State state = new State(0L, 1L, new Slot[0]);

    public Snapshot getSnapshot() {
        State s = state; // single volatile read: consistent revision + slots
        return new Snapshot(s.revision, s.slots.clone());
    }

    public MutationResult reserve(long start, long end, long expectedRevision) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be < end");
        }
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("expectedRevision must be >= 0");
        }
        synchronized (writeLock) {
            State s = state;
            if (s.revision != expectedRevision) {
                return new MutationResult(Status.STALE_REVISION, s.revision, 0L);
            }
            Slot[] old = s.slots;
            int pos = old.length;
            for (int i = 0; i < old.length; i++) {
                Slot o = old[i];
                if (start <= o.end && o.start <= end) {
                    return new MutationResult(Status.CONFLICT, s.revision, 0L);
                }
                if (o.start > end && pos == old.length) {
                    pos = i;
                }
            }
            if (s.revision == Long.MAX_VALUE || s.nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("revision or id space exhausted");
            }
            long id = s.nextId;
            Slot[] ns = new Slot[old.length + 1];
            System.arraycopy(old, 0, ns, 0, pos);
            ns[pos] = new Slot(id, start, end);
            System.arraycopy(old, pos, ns, pos + 1, old.length - pos);
            long newRev = s.revision + 1;
            state = new State(newRev, id + 1, ns);
            return new MutationResult(Status.SUCCESS, newRev, id);
        }
    }

    public MutationResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("expectedRevision must be >= 0");
        }
        synchronized (writeLock) {
            State s = state;
            if (s.revision != expectedRevision) {
                return new MutationResult(Status.STALE_REVISION, s.revision, 0L);
            }
            Slot[] old = s.slots;
            int idx = -1;
            for (int i = 0; i < old.length; i++) {
                if (old[i].id == reservationId) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) {
                return new MutationResult(Status.NOT_FOUND, s.revision, 0L);
            }
            if (s.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision space exhausted");
            }
            Slot[] ns = new Slot[old.length - 1];
            System.arraycopy(old, 0, ns, 0, idx);
            System.arraycopy(old, idx + 1, ns, idx, old.length - idx - 1);
            long newRev = s.revision + 1;
            state = new State(newRev, s.nextId, ns);
            return new MutationResult(Status.SUCCESS, newRev, reservationId);
        }
    }
}

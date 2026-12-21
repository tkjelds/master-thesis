import java.util.*;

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
        private final Slot[] slots; // private copy; Slot is immutable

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
            return slots.clone();
        }

        public Slot getSlot(int index) {
            return slots[index];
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

        /** Observed revision on failure, resulting revision on success. */
        public long getRevision() {
            return revision;
        }

        /** Assigned ID on reserve success, cancelled ID on cancel success, otherwise 0. */
        public long getReservationId() {
            return reservationId;
        }

        public boolean isSuccess() {
            return status == Status.SUCCESS;
        }

        @Override
        public String toString() {
            return "MutationResult{" + status + ", revision=" + revision
                    + ", id=" + reservationId + "}";
        }
    }

    // Immutable published state; readers never block.
    private static final class State {
        final long revision;
        final long lastId;
        final Slot[] slots; // sorted by start, never modified after construction

        State(long revision, long lastId, Slot[] slots) {
            this.revision = revision;
            this.lastId = lastId;
            this.slots = slots;
        }
    }

    private final Object writeLock = new Object();
    private volatile State state = new State(0L, 0L, new Slot[0]);

    public Snapshot getSnapshot() {
        State s = state; // single volatile read gives a consistent revision+slots pair
        return new Snapshot(s.revision, s.slots.clone());
    }

    public MutationResult reserve(long start, long end, long expectedRevision) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be < end");
        }
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("expectedRevision must be non-negative");
        }
        synchronized (writeLock) {
            State cur = state;
            if (cur.revision != expectedRevision) {
                return new MutationResult(Status.STALE_REVISION, cur.revision, 0L);
            }
            Slot[] old = cur.slots;
            int insertAt = old.length;
            for (int i = 0; i < old.length; i++) {
                Slot s = old[i];
                if (s.start <= end && start <= s.end) {
                    return new MutationResult(Status.CONFLICT, cur.revision, 0L);
                }
            }
            if (cur.revision == Long.MAX_VALUE || cur.lastId == Long.MAX_VALUE) {
                throw new IllegalStateException("revision or id space exhausted");
            }
            for (int i = 0; i < old.length; i++) {
                if (old[i].start > start) {
                    insertAt = i;
                    break;
                }
            }
            long id = cur.lastId + 1;
            Slot[] n = new Slot[old.length + 1];
            System.arraycopy(old, 0, n, 0, insertAt);
            n[insertAt] = new Slot(id, start, end);
            System.arraycopy(old, insertAt, n, insertAt + 1, old.length - insertAt);
            long newRev = cur.revision + 1;
            state = new State(newRev, id, n);
            return new MutationResult(Status.SUCCESS, newRev, id);
        }
    }

    public MutationResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("expectedRevision must be non-negative");
        }
        synchronized (writeLock) {
            State cur = state;
            if (cur.revision != expectedRevision) {
                return new MutationResult(Status.STALE_REVISION, cur.revision, 0L);
            }
            Slot[] old = cur.slots;
            int idx = -1;
            for (int i = 0; i < old.length; i++) {
                if (old[i].id == reservationId) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) {
                return new MutationResult(Status.NOT_FOUND, cur.revision, 0L);
            }
            if (cur.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision space exhausted");
            }
            Slot[] n = new Slot[old.length - 1];
            System.arraycopy(old, 0, n, 0, idx);
            System.arraycopy(old, idx + 1, n, idx, old.length - idx - 1);
            long newRev = cur.revision + 1;
            state = new State(newRev, cur.lastId, n);
            return new MutationResult(Status.SUCCESS, newRev, reservationId);
        }
    }
}

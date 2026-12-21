import java.io.Serializable;

@VersionedSlotManager.ThreadSafe
public class VersionedSlotManager {
    @interface ThreadSafe {}


    public enum Status {
        SUCCESS,
        STALE_REVISION,
        CONFLICT,
        NOT_FOUND
    }

    /** Immutable detached slot. */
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
            return "Slot{id=" + id + ", [" + start + "," + end + "]}";
        }
    }

    /** Immutable snapshot: slots and the revision captured together. */
    public static final class Snapshot {
        private final long revision;
        private final Slot[] slots; // private, never exposed, never mutated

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

        public Slot get(int index) {
            return slots[index];
        }

        /** Returns a fresh copy of the slots, sorted by start. */
        public Slot[] getSlots() {
            Slot[] copy = new Slot[slots.length];
            for (int i = 0; i < slots.length; i++) {
                copy[i] = slots[i];
            }
            return copy;
        }
    }

    /** Immutable result of a mutation attempt. */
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

        /** Resulting revision on success; observed current revision otherwise. */
        public long getRevision() {
            return revision;
        }

        /** Assigned ID on reserve success, cancelled ID on cancel success, otherwise 0. */
        public long getReservationId() {
            return reservationId;
        }

        @Override
        public String toString() {
            return "MutationResult{" + status + ", revision=" + revision
                    + ", id=" + reservationId + "}";
        }
    }

    // Published immutable state: readers never block.
    private volatile Snapshot current = new Snapshot(0L, new Slot[0]);

    // Guards writers only (conditional writes need an atomic check-and-set).
    private final Object writeLock = new Object();
    private long nextId = 1L; // guarded by writeLock

    public VersionedSlotManager() {
    }

    public Snapshot getSnapshot() {
        // Snapshot is immutable and revision+slots were published together.
        return current;
    }

    public MutationResult reserve(long start, long end, long expectedRevision) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be < end");
        }
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("expectedRevision must be >= 0");
        }
        synchronized (writeLock) {
            Snapshot s = current;
            if (s.revision != expectedRevision) {
                return new MutationResult(Status.STALE_REVISION, s.revision, 0L);
            }
            Slot[] old = s.slots;
            // first slot whose end >= start (slots sorted, non-overlapping)
            int lo = 0;
            int hi = old.length;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (old[mid].end >= start) {
                    hi = mid;
                } else {
                    lo = mid + 1;
                }
            }
            if (lo < old.length && old[lo].start <= end) {
                return new MutationResult(Status.CONFLICT, s.revision, 0L);
            }
            if (s.revision == Long.MAX_VALUE || nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("revision or id space exhausted");
            }
            long id = nextId++;
            Slot[] fresh = new Slot[old.length + 1];
            for (int i = 0; i < lo; i++) {
                fresh[i] = old[i];
            }
            fresh[lo] = new Slot(id, start, end);
            for (int i = lo; i < old.length; i++) {
                fresh[i + 1] = old[i];
            }
            long newRev = s.revision + 1;
            current = new Snapshot(newRev, fresh);
            return new MutationResult(Status.SUCCESS, newRev, id);
        }
    }

    public MutationResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("expectedRevision must be >= 0");
        }
        synchronized (writeLock) {
            Snapshot s = current;
            if (s.revision != expectedRevision) {
                return new MutationResult(Status.STALE_REVISION, s.revision, 0L);
            }
            Slot[] old = s.slots;
            int idx = -1;
            if (reservationId > 0) {
                for (int i = 0; i < old.length; i++) {
                    if (old[i].id == reservationId) {
                        idx = i;
                        break;
                    }
                }
            }
            if (idx < 0) {
                return new MutationResult(Status.NOT_FOUND, s.revision, 0L);
            }
            if (s.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision space exhausted");
            }
            Slot[] fresh = new Slot[old.length - 1];
            for (int i = 0; i < idx; i++) {
                fresh[i] = old[i];
            }
            for (int i = idx + 1; i < old.length; i++) {
                fresh[i - 1] = old[i];
            }
            long newRev = s.revision + 1;
            current = new Snapshot(newRev, fresh);
            return new MutationResult(Status.SUCCESS, newRev, reservationId);
        }
    }
}

@VersionedSlotManager.ThreadSafe
public class VersionedSlotManager {
    @interface ThreadSafe {}

    private static final long MAX_REVISION = Long.MAX_VALUE - 1;
    private static long nextSlotId = 1;
    private static final Object lock = new Object();
    private long revision = 0;
    private Slot[] slots;

    public VersionedSlotManager(int maxSlots) {
        this.slots = new Slot[maxSlots];
    }

    public Snapshot getSnapshot() {
        synchronized (lock) {
            return new Snapshot(revision, slots.clone());
        }
    }

    public MutationResult reserve(long start, long end, long expectedRevision) {
        if (start >= end || expectedRevision < 0) {
            throw new IllegalArgumentException("Invalid interval or negative expected revision");
        }
        synchronized (lock) {
            if (revision != expectedRevision) {
                return new MutationResult(STALE_REVISION, revision, -1);
            }
            for (Slot slot : slots) {
                if (slot != null && !(start > slot.end || end < slot.start)) {
                    return new MutationResult(CONFLICT, revision, -1);
                }
            }
            long assignedId = nextSlotId++;
            slots[start] = new Slot(start, end, assignedId);
            revision++;
            return new MutationResult(SUCCESS, revision, assignedId);
        }
    }

    public MutationResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("Negative expected revision");
        }
        synchronized (lock) {
            if (revision != expectedRevision) {
                return new MutationResult(STALE_REVISION, revision, -1);
            }
            boolean found = false;
            for (int i = 0; i < slots.length; i++) {
                if (slots[i] != null && slots[i].id == reservationId) {
                    slots[i] = null;
                    found = true;
                    break;
                }
            }
            if (found) {
                revision++;
                return new MutationResult(SUCCESS, revision, reservationId);
            } else {
                return new MutationResult(NOT_FOUND, revision, -1);
            }
        }
    }

    private static class Slot {
        long start;
        long end;
        long id;

        Slot(long start, long end, long id) {
            this.start = start;
            this.end = end;
            this.id = id;
        }
    }

    public static class Snapshot {
        long revision;
        Slot[] slots;

        Snapshot(long revision, Slot[] slots) {
            this.revision = revision;
            this.slots = slots.clone();
        }
    }

    public static class MutationResult {
        int status;
        long revision;
        long assignedId;

        MutationResult(int status, long revision, long assignedId) {
            this.status = status;
            this.revision = revision;
            this.assignedId = assignedId;
        }

        public static final int SUCCESS = 0;
        public static final int STALE_REVISION = 1;
        public static final int CONFLICT = 2;
        public static final int NOT_FOUND = 3;
    }
}

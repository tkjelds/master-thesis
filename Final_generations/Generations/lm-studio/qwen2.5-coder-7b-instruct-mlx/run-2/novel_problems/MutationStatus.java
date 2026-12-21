@VersionedSlotManager.ThreadSafe
class VersionedSlotManager {
    @interface ThreadSafe {}

    private static final long MAX_REVISION = Long.MAX_VALUE;
    private static final int MAX_ID = Integer.MAX_VALUE;

    private long revision;
    private int nextId;
    private Slot[] slots;

    public VersionedSlotManager() {
        this.revision = 0;
        this.nextId = 1; // start with id 1
        this.slots = new Slot[1024]; // initial capacity, can grow if needed
    }

    public synchronized Snapshot getSnapshot() {
        Slot[] snapshotSlots = slots.clone();
        return new Snapshot(snapshotSlots, revision);
    }

    public synchronized MutationResult reserve(long start, long end, long expectedRevision) {
        if (start >= end || expectedRevision < 0) {
            throw new IllegalArgumentException("Invalid interval or negative expected revision");
        }

        if (revision != expectedRevision) {
            return new MutationResult(MutationStatus.STALE_REVISION, revision, -1);
        }

        for (Slot slot : slots) {
            if (slot != null && !(start > slot.end || end < slot.start)) {
                return new MutationResult(MutationStatus.CONFLICT, revision, -1);
            }
        }

        int id = nextId++;
        if (nextId > MAX_ID) {
            throw new IllegalStateException("ID overflow");
        }

        Slot newSlot = new Slot(start, end);
        slots[id] = newSlot;

        return new MutationResult(MutationStatus.SUCCESS, revision + 1, id);
    }

    public synchronized MutationResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("Negative expected revision");
        }

        if (revision != expectedRevision) {
            return new MutationResult(MutationStatus.STALE_REVISION, revision, -1);
        }

        if (reservationId <= 0 || reservationId >= nextId || slots[reservationId] == null) {
            return new MutationResult(MutationStatus.NOT_FOUND, revision, -1);
        }

        slots[reservationId] = null;

        return new MutationResult(MutationStatus.SUCCESS, revision + 1, -1);
    }

    private static class Slot {
        long start;
        long end;

        Slot(long start, long end) {
            this.start = start;
            this.end = end;
        }
    }

    public static class Snapshot {
        private final Slot[] slots;
        private final long revision;

        Snapshot(Slot[] slots, long revision) {
            this.slots = slots;
            this.revision = revision;
        }

        public Slot[] getSlots() {
            return slots;
        }

        public long getRevision() {
            return revision;
        }
    }

    public static class MutationResult {
        private final MutationStatus status;
        private final long revision;
        private final int id;

        public MutationResult(MutationStatus status, long revision, int id) {
            this.status = status;
            this.revision = revision;
            this.id = id;
        }

        public MutationStatus getStatus() {
            return status;
        }

        public long getRevision() {
            return revision;
        }

        public int getId() {
            return id;
        }
    }

    public enum MutationStatus {
        SUCCESS, STALE_REVISION, CONFLICT, NOT_FOUND
    }
}

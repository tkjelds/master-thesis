// VersionedSlotManager.java

@VersionedSlotManager.ThreadSafe
final class VersionedSlotManager {
    @interface ThreadSafe {}

    private final Slot[] slots;
    private long revision = 0;

    VersionedSlotManager(long capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("Capacity must be positive");
        slots = new Slot[capacity];
    }

    synchronized Snapshot getSnapshot() {
        Snapshot snapshot = new Snapshot(revision);
        for (Slot slot : slots) {
            if (slot != null) snapshot.slots[slot.id] = new Slot(slot);
        }
        return snapshot;
    }

    synchronized MutationResult reserve(long start, long end, long expectedRevision) {
        if (start >= end || expectedRevision < 0) throw new IllegalArgumentException();
        long currentRevision = revision;
        if (currentRevision != expectedRevision) return new MutationResult(STALE_REVISION, currentRevision);

        for (int i = 0; i < slots.length; ++i) {
            if (slots[i] != null && (start <= slots[i].end && slots[i].start < end)) {
                return new MutationResult(CONFLICT, currentRevision);
            }
        }

        for (int i = 0; i < slots.length; ++i) {
            if (slots[i] == null) {
                slots[i] = new Slot(++revision, start, end);
                return new MutationResult(SUCCESS, revision, i);
            }
        }

        throw new IllegalStateException("Cannot reserve slot: all slots are occupied");
    }

    synchronized MutationResult cancel(long reservationId, long expectedRevision) {
        if (expectedRevision < 0) throw new IllegalArgumentException();
        long currentRevision = revision;
        if (currentRevision != expectedRevision) return new MutationResult(STALE_REVISION, currentRevision);

        if (reservationId >= slots.length || slots[reservationId] == null) {
            return new MutationResult(NOT_FOUND, currentRevision);
        }

        slots[reservationId] = null;
        return new MutationResult(SUCCESS, revision);
    }
}

@Slot.ThreadSafe
final class Slot {
    @interface ThreadSafe {}

    final int id;
    final long start;
    final long end;

    Slot(int id, long start, long end) {
        this.id = id;
        this.start = start;
        this.end = end;
    }

    Slot(Slot other) {
        this.id = other.id;
        this.start = other.start;
        this.end = other.end;
    }
}

@Snapshot.ThreadSafe
final class Snapshot {
    @interface ThreadSafe {}

    final long revision;
    Slot[] slots;

    Snapshot(long revision) {
        this.revision = revision;
        slots = new Slot[VersionedSlotManager.capacity];
    }
}

@MutationResult.ThreadSafe
final class MutationResult {
    @interface ThreadSafe {}

    final int status;
    final long revision;
    final int reservationId;

    static final int SUCCESS = 0;
    static final int STALE_REVISION = 1;
    static final int CONFLICT = 2;
    static final int NOT_FOUND = 3;

    MutationResult(int status, long revision) {
        this(status, revision, -1);
    }

    MutationResult(int status, long revision, int reservationId) {
        this.status = status;
        this.revision = revision;
        this.reservationId = reservationId;
    }
}

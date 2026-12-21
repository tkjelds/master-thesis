import java.io.Serializable;

@VerifiableMailbox.ThreadSafe
public final class VerifiableMailbox {
    @interface ThreadSafe {}


    /** Detached copy of a stored message. */
    public static final class Message {
        private final long id;
        private final String validator;
        private final boolean draft;
        private final byte[] content;

        private Message(long id, String validator, boolean draft, byte[] content) {
            this.id = id;
            this.validator = validator;
            this.draft = draft;
            this.content = content;
        }

        public long getId() { return id; }
        public String getValidator() { return validator; }
        public boolean isDraft() { return draft; }
        public byte[] getContent() { return content.clone(); }
    }

    /** Coherent snapshot of the mailbox header. */
    public static final class Header {
        private final long capacity;
        private final long occupancy;
        private final long[] ids;
        private final String[] strong;
        private final String[] weak;

        private Header(long capacity, long occupancy, long[] ids, String[] strong, String[] weak) {
            this.capacity = capacity;
            this.occupancy = occupancy;
            this.ids = ids;
            this.strong = strong;
            this.weak = weak;
        }

        public long getCapacity() { return capacity; }
        public long getOccupancy() { return occupancy; }
        public long[] getMessageIds() { return ids.clone(); }
        public String[] getStrongValidators() { return strong.clone(); }
        public String[] getWeakValidators() { return weak.clone(); }
    }

    // Immutable stored entry.
    private static final class Entry {
        final long id;
        final boolean draft;
        final String validator;
        final byte[] content;
        final int hash;

        Entry(long id, boolean draft, byte[] content) {
            this.id = id;
            this.draft = draft;
            this.validator = (draft ? "W-" : "S-") + id;
            this.content = content;
            int h = 1;
            for (int i = 0; i < content.length; i++) {
                h = 31 * h + content[i];
            }
            this.hash = h;
        }
    }

    // Immutable published state; replaced atomically via a volatile reference.
    private static final class State {
        final Entry[] entries; // ordered by increasing id (FIFO order)
        final String[] strong;
        final String[] weak;
        final long occupancy;

        State(Entry[] entries, long occupancy) {
            this.entries = entries;
            this.occupancy = occupancy;
            int w = 0;
            for (int i = 0; i < entries.length; i++) {
                if (entries[i].draft) w++;
            }
            String[] wk = new String[w];
            String[] st = new String[entries.length - w];
            int wi = 0, si = 0;
            for (int i = 0; i < entries.length; i++) {
                if (entries[i].draft) wk[wi++] = entries[i].validator;
                else st[si++] = entries[i].validator;
            }
            this.weak = wk;
            this.strong = st;
        }
    }

    private final long capacity;
    private final Object writeLock = new Object(); // serializes state transitions only
    private volatile State state = new State(new Entry[0], 0L);
    private long nextId = 1L; // guarded by writeLock

    public VerifiableMailbox(long capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
    }

    public long receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("content must be non-empty");
        }
        if (content.length > capacity) {
            throw new IllegalArgumentException("content exceeds capacity");
        }
        byte[] copy = content.clone();
        int len = copy.length;
        synchronized (writeLock) {
            State s = state;
            Entry[] old = s.entries;
            Entry probe = new Entry(1L, draft, copy); // for hash only
            for (int i = 0; i < old.length; i++) {
                Entry e = old[i];
                if (e.hash == probe.hash && e.content.length == len && sameBytes(e.content, copy)) {
                    return -1L;
                }
            }
            if (nextId <= 0) {
                throw new IllegalStateException("message ids exhausted");
            }
            long occ = s.occupancy;
            int k = 0;
            while (k < old.length && occ + len > capacity) {
                occ -= old[k].content.length;
                k++;
            }
            long id = nextId;
            Entry created = new Entry(id, draft, copy);
            Entry[] updated = new Entry[old.length - k + 1];
            System.arraycopy(old, k, updated, 0, old.length - k);
            updated[updated.length - 1] = created;
            nextId = id + 1; // may overflow to negative => exhausted next time
            state = new State(updated, occ + len);
            return id;
        }
    }

    public Message fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0) {
            throw new IllegalArgumentException("messageId must be positive");
        }
        if (validator == null) {
            throw new IllegalArgumentException("validator must not be null");
        }
        State s = state; // lock-free read of an immutable state
        Entry[] arr = s.entries;
        int lo = 0, hi = arr.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            long v = arr[mid].id;
            if (v == messageId) {
                Entry e = arr[mid];
                if (e.validator.equals(validator)) {
                    return new Message(e.id, e.validator, e.draft, e.content.clone());
                }
                return null;
            } else if (v < messageId) {
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return null;
    }

    public int prune(long throughId) {
        if (throughId < 0) {
            throw new IllegalArgumentException("throughId must be nonnegative");
        }
        synchronized (writeLock) {
            State s = state;
            Entry[] old = s.entries;
            int k = 0;
            long occ = s.occupancy;
            while (k < old.length && old[k].id <= throughId) {
                occ -= old[k].content.length;
                k++;
            }
            if (k == 0) {
                return 0;
            }
            Entry[] updated = new Entry[old.length - k];
            System.arraycopy(old, k, updated, 0, updated.length);
            state = new State(updated, occ);
            return k;
        }
    }

    public Header snapshotHeader() {
        State s = state; // single coherent observation
        long[] ids = new long[s.entries.length];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = s.entries[i].id;
        }
        return new Header(capacity, s.occupancy, ids, s.strong.clone(), s.weak.clone());
    }

    private static boolean sameBytes(byte[] a, byte[] b) {
        if (a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) return false;
        }
        return true;
    }
}

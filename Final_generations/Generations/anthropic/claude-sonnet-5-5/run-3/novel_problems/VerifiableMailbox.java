@VerifiableMailbox.ThreadSafe
public class VerifiableMailbox {
    @interface ThreadSafe {}


    /** Detached copy of a stored message. */
    public static final class Message {
        private final long id;
        private final String validator;
        private final boolean draft;
        private final byte[] content;

        Message(long id, String validator, boolean draft, byte[] content) {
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

    /** Coherent observation of the mailbox header. */
    public static final class Snapshot {
        private final long capacity;
        private final long occupancy;
        private final long[] ids;
        private final String[] strong;
        private final String[] weak;

        Snapshot(long capacity, long occupancy, long[] ids, String[] strong, String[] weak) {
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

    private static final class Stored {
        final long id;
        final boolean draft;
        final String validator;
        final byte[] content;
        final int hash;

        Stored(long id, boolean draft, byte[] content, int hash) {
            this.id = id;
            this.draft = draft;
            this.content = content;
            this.hash = hash;
            this.validator = (draft ? "W-" : "S-") + id;
        }
    }

    /** Immutable published state; replaced wholesale by writers. */
    private static final class State {
        final Stored[] msgs;
        final long occupancy;
        final long[] ids;
        final String[] strong;
        final String[] weak;

        State(Stored[] msgs, long occupancy) {
            this.msgs = msgs;
            this.occupancy = occupancy;
            int n = msgs.length;
            ids = new long[n];
            int d = 0;
            for (int i = 0; i < n; i++) {
                ids[i] = msgs[i].id;
                if (msgs[i].draft) d++;
            }
            weak = new String[d];
            strong = new String[n - d];
            int w = 0, s = 0;
            for (int i = 0; i < n; i++) {
                if (msgs[i].draft) weak[w++] = msgs[i].validator;
                else strong[s++] = msgs[i].validator;
            }
        }
    }

    private final long capacity;
    private final Object writeLock = new Object(); // serializes mutations only
    private volatile State state = new State(new Stored[0], 0L);
    private long nextId = 1L; // guarded by writeLock

    public VerifiableMailbox(long capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity must be positive");
        this.capacity = capacity;
    }

    private static int hashOf(byte[] b) {
        int h = 1;
        for (int i = 0; i < b.length; i++) h = 31 * h + b[i];
        return h;
    }

    private static boolean same(byte[] a, byte[] b) {
        if (a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return false;
        return true;
    }

    public long receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0)
            throw new IllegalArgumentException("content must be non-empty");
        if (content.length > capacity)
            throw new IllegalArgumentException("content exceeds capacity");
        final byte[] copy = content.clone();
        final int hash = hashOf(copy);
        final int len = copy.length;

        synchronized (writeLock) {
            State cur = state;
            Stored[] msgs = cur.msgs;
            int n = msgs.length;
            for (int i = 0; i < n; i++) {
                if (msgs[i].hash == hash && same(msgs[i].content, copy)) return -1L;
            }
            if (nextId == Long.MAX_VALUE)
                throw new IllegalStateException("message ids exhausted");
            long occ = cur.occupancy;
            int k = 0;
            while (k < n && occ + len > capacity) {
                occ -= msgs[k].content.length;
                k++;
            }
            long id = nextId++;
            Stored[] next = new Stored[n - k + 1];
            System.arraycopy(msgs, k, next, 0, n - k);
            next[n - k] = new Stored(id, draft, copy, hash);
            state = new State(next, occ + len);
            return id;
        }
    }

    public Message fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0) throw new IllegalArgumentException("id must be positive");
        if (validator == null) throw new IllegalArgumentException("validator must not be null");
        State cur = state; // immutable, lock-free read
        Stored[] msgs = cur.msgs;
        int lo = 0, hi = msgs.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            long v = msgs[mid].id;
            if (v == messageId) {
                Stored s = msgs[mid];
                if (s.validator.equals(validator))
                    return new Message(s.id, s.validator, s.draft, s.content.clone());
                return null;
            } else if (v < messageId) lo = mid + 1;
            else hi = mid - 1;
        }
        return null;
    }

    public int prune(long throughId) {
        if (throughId < 0) throw new IllegalArgumentException("throughId must be nonnegative");
        synchronized (writeLock) {
            State cur = state;
            Stored[] msgs = cur.msgs;
            int n = msgs.length;
            int k = 0;
            long occ = cur.occupancy;
            while (k < n && msgs[k].id <= throughId) {
                occ -= msgs[k].content.length;
                k++;
            }
            if (k == 0) return 0;
            Stored[] next = new Stored[n - k];
            System.arraycopy(msgs, k, next, 0, n - k);
            state = new State(next, occ);
            return k;
        }
    }

    public Snapshot snapshotHeader() {
        State cur = state; // one coherent immutable observation
        return new Snapshot(capacity, cur.occupancy, cur.ids.clone(),
                cur.strong.clone(), cur.weak.clone());
    }
}

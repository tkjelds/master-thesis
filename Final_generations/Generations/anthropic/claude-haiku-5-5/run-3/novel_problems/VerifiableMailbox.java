@VerifiableMailbox.ThreadSafe
public final class VerifiableMailbox {
    @interface ThreadSafe {}


    private static final int K_ID = 0;
    private static final int K_CONTENT = 1;
    private static final int K_STRONG = 2;
    private static final int K_WEAK = 3;
    private static final int KIND_COUNT = 4;
    private static final int INITIAL_BUCKETS = 16;

    private static final class Message {
        final long id;
        final byte[] content;
        final boolean draft;
        final String validator;
        final int contentHash;
        final int validatorHash;
        Message prev;
        Message next;
        final Message[] chain = new Message[KIND_COUNT];

        Message(long id, byte[] content, boolean draft, String validator, int contentHash) {
            this.id = id;
            this.content = content;
            this.draft = draft;
            this.validator = validator;
            this.contentHash = contentHash;
            this.validatorHash = validator.hashCode();
        }
    }

    public static final class MessageCopy {
        private final long id;
        private final boolean draft;
        private final String validator;
        private final byte[] content;

        private MessageCopy(long id, boolean draft, String validator, byte[] content) {
            this.id = id;
            this.draft = draft;
            this.validator = validator;
            this.content = content;
        }

        public long getId() {
            return id;
        }

        public boolean isDraft() {
            return draft;
        }

        public String getValidator() {
            return validator;
        }

        public byte[] getContent() {
            return content.clone();
        }
    }

    public static final class Snapshot {
        private final int capacity;
        private final int occupancy;
        private final long[] ids;
        private final String[] strongValidators;
        private final String[] weakValidators;

        private Snapshot(int capacity, int occupancy, long[] ids,
                         String[] strongValidators, String[] weakValidators) {
            this.capacity = capacity;
            this.occupancy = occupancy;
            this.ids = ids;
            this.strongValidators = strongValidators;
            this.weakValidators = weakValidators;
        }

        public int getCapacity() {
            return capacity;
        }

        public int getOccupancy() {
            return occupancy;
        }

        public long[] getIds() {
            return ids.clone();
        }

        public String[] getStrongValidators() {
            return strongValidators.clone();
        }

        public String[] getWeakValidators() {
            return weakValidators.clone();
        }
    }

    private final int capacity;
    private final Object lock = new Object();

    // Guarded by lock.
    private Message head;
    private Message tail;
    private int occupancy;
    private long nextId = 1L;
    private final Message[][] buckets = new Message[KIND_COUNT][];
    private final int[] sizes = new int[KIND_COUNT];

    public VerifiableMailbox(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        for (int k = 0; k < KIND_COUNT; k++) {
            buckets[k] = new Message[INITIAL_BUCKETS];
        }
    }

    public long receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("content must be non-null and non-empty");
        }
        if (content.length > capacity) {
            throw new IllegalArgumentException("content exceeds total capacity");
        }
        byte[] copy = content.clone();
        int hash = contentHash(copy);

        synchronized (lock) {
            if (findContent(copy, hash) != null) {
                return -1L;
            }
            if (nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("message ID space exhausted");
            }
            while ((long) occupancy + copy.length > capacity) {
                destroy(head);
            }
            long id = nextId++;
            String validator = (draft ? "W-" : "S-") + id;
            Message m = new Message(id, copy, draft, validator, hash);

            linkTail(m);
            insert(K_ID, m);
            insert(K_CONTENT, m);
            insert(draft ? K_WEAK : K_STRONG, m);
            occupancy += copy.length;
            return id;
        }
    }

    public MessageCopy fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0L) {
            throw new IllegalArgumentException("messageId must be positive");
        }
        if (validator == null) {
            throw new IllegalArgumentException("validator must be non-null");
        }
        int kind = validator.startsWith("W-") ? K_WEAK : K_STRONG;
        byte[] content;
        boolean draft;
        synchronized (lock) {
            Message m = findValidator(kind, validator, validator.hashCode());
            if (m == null || m.id != messageId) {
                return null;
            }
            content = m.content;
            draft = m.draft;
        }
        return new MessageCopy(messageId, draft, validator, content.clone());
    }

    public long prune(long throughId) {
        if (throughId < 0L) {
            throw new IllegalArgumentException("throughId must be nonnegative");
        }
        synchronized (lock) {
            long removed = 0L;
            while (head != null && head.id <= throughId) {
                destroy(head);
                removed++;
            }
            return removed;
        }
    }

    public Snapshot snapshotHeader() {
        synchronized (lock) {
            int n = sizes[K_ID];
            int strongCount = sizes[K_STRONG];
            int weakCount = sizes[K_WEAK];
            long[] ids = new long[n];
            String[] strong = new String[strongCount];
            String[] weak = new String[weakCount];
            int i = 0;
            int s = 0;
            int w = 0;
            for (Message m = head; m != null; m = m.next) {
                ids[i++] = m.id;
                if (m.draft) {
                    weak[w++] = m.validator;
                } else {
                    strong[s++] = m.validator;
                }
            }
            return new Snapshot(capacity, occupancy, ids, strong, weak);
        }
    }

    // ---- Internal helpers; all called while holding lock ----

    private void linkTail(Message m) {
        m.prev = tail;
        m.next = null;
        if (tail != null) {
            tail.next = m;
        } else {
            head = m;
        }
        tail = m;
    }

    private void unlink(Message m) {
        if (m.prev != null) {
            m.prev.next = m.next;
        } else {
            head = m.next;
        }
        if (m.next != null) {
            m.next.prev = m.prev;
        } else {
            tail = m.prev;
        }
        m.prev = null;
        m.next = null;
    }

    private void destroy(Message m) {
        unlink(m);
        remove(K_ID, m);
        remove(K_CONTENT, m);
        remove(m.draft ? K_WEAK : K_STRONG, m);
        occupancy -= m.content.length;
    }

    private static int hashId(long id) {
        int h = (int) (id ^ (id >>> 32));
        return spread(h);
    }

    private static int spread(int h) {
        h ^= (h >>> 16);
        h *= 0x85ebca6b;
        h ^= (h >>> 13);
        return h;
    }

    private static int contentHash(byte[] c) {
        int h = 1;
        for (int i = 0; i < c.length; i++) {
            h = 31 * h + c[i];
        }
        return spread(h);
    }

    private static int hashOf(int kind, Message m) {
        if (kind == K_ID) {
            return hashId(m.id);
        } else if (kind == K_CONTENT) {
            return m.contentHash;
        } else {
            return spread(m.validatorHash);
        }
    }

    private void insert(int kind, Message m) {
        Message[] table = buckets[kind];
        int idx = hashOf(kind, m) & (table.length - 1);
        m.chain[kind] = table[idx];
        table[idx] = m;
        sizes[kind]++;
        if (sizes[kind] * 4L > table.length * 3L) {
            rehash(kind);
        }
    }

    private void rehash(int kind) {
        Message[] old = buckets[kind];
        Message[] nb = new Message[old.length * 2];
        for (int i = 0; i < old.length; i++) {
            Message m = old[i];
            while (m != null) {
                Message nxt = m.chain[kind];
                int idx = hashOf(kind, m) & (nb.length - 1);
                m.chain[kind] = nb[idx];
                nb[idx] = m;
                m = nxt;
            }
        }
        buckets[kind] = nb;
    }

    private void remove(int kind, Message m) {
        Message[] table = buckets[kind];
        int idx = hashOf(kind, m) & (table.length - 1);
        Message cur = table[idx];
        if (cur == m) {
            table[idx] = m.chain[kind];
        } else {
            while (cur != null && cur.chain[kind] != m) {
                cur = cur.chain[kind];
            }
            if (cur != null) {
                cur.chain[kind] = m.chain[kind];
            }
        }
        m.chain[kind] = null;
        sizes[kind]--;
    }

    private Message findById(long id) {
        Message[] table = buckets[K_ID];
        for (Message m = table[hashId(id) & (table.length - 1)]; m != null; m = m.chain[K_ID]) {
            if (m.id == id) {
                return m;
            }
        }
        return null;
    }

    private Message findContent(byte[] c, int hash) {
        Message[] table = buckets[K_CONTENT];
        for (Message m = table[hash & (table.length - 1)]; m != null; m = m.chain[K_CONTENT]) {
            if (m.contentHash == hash && sameBytes(m.content, c)) {
                return m;
            }
        }
        return null;
    }

    private Message findValidator(int kind, String validator, int rawHash) {
        Message[] table = buckets[kind];
        int h = spread(rawHash);
        for (Message m = table[h & (table.length - 1)]; m != null; m = m.chain[kind]) {
            if (m.validatorHash == rawHash && m.validator.equals(validator)) {
                return m;
            }
        }
        return null;
    }

    private static boolean sameBytes(byte[] a, byte[] b) {
        if (a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                return false;
            }
        }
        return true;
    }
}

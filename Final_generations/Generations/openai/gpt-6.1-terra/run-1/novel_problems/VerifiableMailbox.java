@VerifiableMailbox.ThreadSafe
public final class VerifiableMailbox {
    @interface ThreadSafe {}

    public static final class Message {
        public final long id;
        public final byte[] content;
        public final boolean draft;
        public final String validator;

        private Message(long id, byte[] content, boolean draft, String validator) {
            this.id = id;
            this.content = content;
            this.draft = draft;
            this.validator = validator;
        }
    }

    public static final class Header {
        public final int capacity;
        public final int occupancy;
        public final long[] messageIds;
        public final String[] strongValidators;
        public final String[] weakValidators;

        private Header(int capacity, int occupancy, long[] messageIds,
                       String[] strongValidators, String[] weakValidators) {
            this.capacity = capacity;
            this.occupancy = occupancy;
            this.messageIds = messageIds;
            this.strongValidators = strongValidators;
            this.weakValidators = weakValidators;
        }
    }

    private static final class Entry {
        final long id;
        final byte[] content;
        final boolean draft;
        final String validator;

        Entry(long id, byte[] content, boolean draft) {
            this.id = id;
            this.content = content;
            this.draft = draft;
            this.validator = (draft ? "W-" : "S-") + id;
        }
    }

    /*
     * States and everything reachable from them are immutable after publication.
     * Validator arrays are ordered according to the entries in the inbox.
     */
    private static final class State {
        final Entry[] entries;
        final int occupancy;
        final long lastAssignedId;
        final String[] strongValidators;
        final String[] weakValidators;

        State(Entry[] entries, int occupancy, long lastAssignedId) {
            this.entries = entries;
            this.occupancy = occupancy;
            this.lastAssignedId = lastAssignedId;

            int strongCount = 0;
            int weakCount = 0;
            for (int i = 0; i < entries.length; i++) {
                if (entries[i].draft) {
                    weakCount++;
                } else {
                    strongCount++;
                }
            }

            String[] strong = new String[strongCount];
            String[] weak = new String[weakCount];
            int strongIndex = 0;
            int weakIndex = 0;
            for (int i = 0; i < entries.length; i++) {
                Entry entry = entries[i];
                if (entry.draft) {
                    weak[weakIndex++] = entry.validator;
                } else {
                    strong[strongIndex++] = entry.validator;
                }
            }
            this.strongValidators = strong;
            this.weakValidators = weak;
        }
    }

    private final int capacity;
    private final Object commitLock = new Object();
    private volatile State state;

    public VerifiableMailbox(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.state = new State(new Entry[0], 0, 0);
    }

    public long receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("content must not be null or empty");
        }
        if (content.length > capacity) {
            throw new IllegalArgumentException("content exceeds capacity");
        }

        byte[] retained = copyBytes(content);

        for (;;) {
            State observed = state;

            for (int i = 0; i < observed.entries.length; i++) {
                if (equalBytes(observed.entries[i].content, retained)) {
                    return -1;
                }
            }

            if (observed.lastAssignedId == 9223372036854775807L) {
                throw new IllegalStateException("message IDs exhausted");
            }

            int remainingOccupancy = observed.occupancy;
            int firstKept = 0;
            while (remainingOccupancy > capacity - retained.length) {
                remainingOccupancy -= observed.entries[firstKept].content.length;
                firstKept++;
            }

            long id = observed.lastAssignedId + 1;
            int keptCount = observed.entries.length - firstKept;
            Entry[] entries = new Entry[keptCount + 1];
            for (int i = 0; i < keptCount; i++) {
                entries[i] = observed.entries[firstKept + i];
            }
            entries[keptCount] = new Entry(id, retained, draft);
            State replacement = new State(
                    entries, remainingOccupancy + retained.length, id);

            synchronized (commitLock) {
                if (state == observed) {
                    state = replacement;
                    return id;
                }
            }
        }
    }

    public Message fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0) {
            throw new IllegalArgumentException("messageId must be positive");
        }
        if (validator == null) {
            throw new IllegalArgumentException("validator must not be null");
        }

        State observed = state;
        for (int i = 0; i < observed.entries.length; i++) {
            Entry entry = observed.entries[i];
            if (entry.id == messageId) {
                if (!entry.validator.equals(validator)) {
                    return null;
                }
                return new Message(entry.id, copyBytes(entry.content),
                                   entry.draft, entry.validator);
            }
            if (entry.id > messageId) {
                break;
            }
        }
        return null;
    }

    public int prune(long throughId) {
        if (throughId < 0) {
            throw new IllegalArgumentException("throughId must be nonnegative");
        }

        for (;;) {
            State observed = state;
            int removed = 0;
            int remainingOccupancy = observed.occupancy;
            while (removed < observed.entries.length
                    && observed.entries[removed].id <= throughId) {
                remainingOccupancy -= observed.entries[removed].content.length;
                removed++;
            }

            if (removed == 0) {
                return 0;
            }

            Entry[] entries = new Entry[observed.entries.length - removed];
            for (int i = 0; i < entries.length; i++) {
                entries[i] = observed.entries[removed + i];
            }
            State replacement = new State(
                    entries, remainingOccupancy, observed.lastAssignedId);

            synchronized (commitLock) {
                if (state == observed) {
                    state = replacement;
                    return removed;
                }
            }
        }
    }

    public Header snapshotHeader() {
        State observed = state;
        long[] ids = new long[observed.entries.length];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = observed.entries[i].id;
        }

        String[] strong = new String[observed.strongValidators.length];
        for (int i = 0; i < strong.length; i++) {
            strong[i] = observed.strongValidators[i];
        }

        String[] weak = new String[observed.weakValidators.length];
        for (int i = 0; i < weak.length; i++) {
            weak[i] = observed.weakValidators[i];
        }

        return new Header(capacity, observed.occupancy, ids, strong, weak);
    }

    private static byte[] copyBytes(byte[] source) {
        byte[] copy = new byte[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static boolean equalBytes(byte[] left, byte[] right) {
        if (left.length != right.length) {
            return false;
        }
        for (int i = 0; i < left.length; i++) {
            if (left[i] != right[i]) {
                return false;
            }
        }
        return true;
    }
}

@VerifiableMailbox.ThreadSafe
public final class VerifiableMailbox {
    @interface ThreadSafe {}

    public static final class Message {
        public final long id;
        public final byte[] content;
        public final boolean draft;
        public final String validator;

        private Message(Entry entry) {
            this.id = entry.id;
            this.content = copyBytes(entry.content);
            this.draft = entry.draft;
            this.validator = entry.validator;
        }
    }

    public static final class Header {
        public final long capacity;
        public final long occupancy;
        public final long[] messageIds;
        public final String[] strongValidators;
        public final String[] weakValidators;

        private Header(long capacity, State state) {
            this.capacity = capacity;
            this.occupancy = state.occupancy;
            this.messageIds = new long[state.entries.length];
            for (int i = 0; i < state.entries.length; i++) {
                this.messageIds[i] = state.entries[i].id;
            }
            this.strongValidators = copyStrings(state.strongValidators);
            this.weakValidators = copyStrings(state.weakValidators);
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

    private static final class State {
        final Entry[] entries;
        final long occupancy;
        final long lastId;
        final String[] strongValidators;
        final String[] weakValidators;

        State(Entry[] entries, long occupancy, long lastId) {
            this.entries = entries;
            this.occupancy = occupancy;
            this.lastId = lastId;

            int weakCount = 0;
            for (int i = 0; i < entries.length; i++) {
                if (entries[i].draft) {
                    weakCount++;
                }
            }

            this.weakValidators = new String[weakCount];
            this.strongValidators = new String[entries.length - weakCount];
            int weakIndex = 0;
            int strongIndex = 0;
            for (int i = 0; i < entries.length; i++) {
                Entry entry = entries[i];
                if (entry.draft) {
                    this.weakValidators[weakIndex++] = entry.validator;
                } else {
                    this.strongValidators[strongIndex++] = entry.validator;
                }
            }
        }
    }

    private final long capacity;
    private final Object commitLock = new Object();
    private volatile State state;

    public VerifiableMailbox(long capacity) {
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
                if (sameBytes(observed.entries[i].content, retained)) {
                    return -1;
                }
            }
            if (observed.lastId == 9223372036854775807L) {
                throw new IllegalStateException("message IDs exhausted");
            }

            long occupancy = observed.occupancy;
            int first = 0;
            while (occupancy > capacity - retained.length) {
                occupancy -= observed.entries[first++].content.length;
            }

            int remaining = observed.entries.length - first;
            Entry[] entries = new Entry[remaining + 1];
            for (int i = 0; i < remaining; i++) {
                entries[i] = observed.entries[first + i];
            }
            long id = observed.lastId + 1;
            entries[remaining] = new Entry(id, retained, draft);
            State updated = new State(entries, occupancy + retained.length, id);

            synchronized (commitLock) {
                if (state == observed) {
                    state = updated;
                    return id;
                }
            }
        }
    }

    public Message fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0 || validator == null) {
            throw new IllegalArgumentException("invalid ID or validator");
        }

        State observed = state;
        for (int i = 0; i < observed.entries.length; i++) {
            Entry entry = observed.entries[i];
            if (entry.id == messageId) {
                return entry.validator.equals(validator) ? new Message(entry) : null;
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
            long occupancy = observed.occupancy;
            while (removed < observed.entries.length
                    && observed.entries[removed].id <= throughId) {
                occupancy -= observed.entries[removed].content.length;
                removed++;
            }
            if (removed == 0) {
                return 0;
            }

            Entry[] entries = new Entry[observed.entries.length - removed];
            for (int i = 0; i < entries.length; i++) {
                entries[i] = observed.entries[removed + i];
            }
            State updated = new State(entries, occupancy, observed.lastId);

            synchronized (commitLock) {
                if (state == observed) {
                    state = updated;
                    return removed;
                }
            }
        }
    }

    public Header snapshotHeader() {
        return new Header(capacity, state);
    }

    private static byte[] copyBytes(byte[] source) {
        byte[] copy = new byte[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static String[] copyStrings(String[] source) {
        String[] copy = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static boolean sameBytes(byte[] first, byte[] second) {
        if (first.length != second.length) {
            return false;
        }
        for (int i = 0; i < first.length; i++) {
            if (first[i] != second[i]) {
                return false;
            }
        }
        return true;
    }
}

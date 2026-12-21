@VerifiableMailbox.ThreadSafe
public final class VerifiableMailbox {
    @interface ThreadSafe {}

    public static final class Message {
        public final long messageId;
        public final byte[] content;
        public final boolean draft;
        public final String validator;

        private Message(Entry entry) {
            this.messageId = entry.id;
            this.content = copyBytes(entry.content);
            this.draft = entry.draft;
            this.validator = entry.validator;
        }
    }

    public static final class Header {
        public final int capacity;
        public final int occupancy;
        public final long[] messageIds;
        public final String[] strongValidators;
        public final String[] weakValidators;

        private Header(int capacity, State state) {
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
        final int occupancy;
        final long lastId;
        final String[] strongValidators;
        final String[] weakValidators;

        State(Entry[] entries, int occupancy, long lastId) {
            this.entries = entries;
            this.occupancy = occupancy;
            this.lastId = lastId;

            int strongCount = 0;
            int weakCount = 0;
            for (int i = 0; i < entries.length; i++) {
                if (entries[i].draft) {
                    weakCount++;
                } else {
                    strongCount++;
                }
            }

            this.strongValidators = new String[strongCount];
            this.weakValidators = new String[weakCount];
            int strongIndex = 0;
            int weakIndex = 0;
            for (int i = 0; i < entries.length; i++) {
                Entry entry = entries[i];
                if (entry.draft) {
                    weakValidators[weakIndex++] = entry.validator;
                } else {
                    strongValidators[strongIndex++] = entry.validator;
                }
            }
        }
    }

    private final int capacity;
    private final Object publicationLock = new Object();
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
            if (observed.lastId == 9223372036854775807L) {
                throw new IllegalStateException("message IDs exhausted");
            }

            int first = 0;
            int occupancy = observed.occupancy;
            while (retained.length > capacity - occupancy) {
                occupancy -= observed.entries[first++].content.length;
            }

            long id = observed.lastId + 1;
            Entry[] entries = new Entry[observed.entries.length - first + 1];
            for (int i = first; i < observed.entries.length; i++) {
                entries[i - first] = observed.entries[i];
            }
            entries[entries.length - 1] = new Entry(id, retained, draft);
            State updated = new State(entries, occupancy + retained.length, id);

            // Only publication is locked; a conflicting transition causes a retry.
            synchronized (publicationLock) {
                if (state == observed) {
                    state = updated;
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
                return validator.equals(entry.validator) ? new Message(entry) : null;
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
            int occupancy = observed.occupancy;
            while (removed < observed.entries.length
                    && observed.entries[removed].id <= throughId) {
                occupancy -= observed.entries[removed].content.length;
                removed++;
            }
            if (removed == 0) {
                return 0;
            }

            Entry[] entries = new Entry[observed.entries.length - removed];
            for (int i = removed; i < observed.entries.length; i++) {
                entries[i - removed] = observed.entries[i];
            }
            State updated = new State(entries, occupancy, observed.lastId);

            synchronized (publicationLock) {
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

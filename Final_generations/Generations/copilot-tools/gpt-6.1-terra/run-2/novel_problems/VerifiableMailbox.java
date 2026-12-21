@VerifiableMailbox.ThreadSafe
public final class VerifiableMailbox {
    @interface ThreadSafe {}

    public static final class Message {
        public final long messageId;
        public final boolean draft;
        public final String validator;
        public final byte[] content;

        private Message(Entry entry) {
            this.messageId = entry.id;
            this.draft = entry.draft;
            this.validator = entry.validator;
            this.content = entry.content.clone();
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
            this.strongValidators = state.strongValidators.clone();
            this.weakValidators = state.weakValidators.clone();
        }
    }

    private static final class Entry {
        final long id;
        final boolean draft;
        final String validator;
        final byte[] content;

        Entry(long id, boolean draft, byte[] content) {
            this.id = id;
            this.draft = draft;
            this.validator = (draft ? "W-" : "S-") + id;
            this.content = content;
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
                if (entries[i].draft) {
                    weakValidators[weakIndex++] = entries[i].validator;
                } else {
                    strongValidators[strongIndex++] = entries[i].validator;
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

        byte[] copy = content.clone();
        for (;;) {
            State observed = state;

            for (int i = 0; i < observed.entries.length; i++) {
                if (sameContent(observed.entries[i].content, copy)) {
                    return -1;
                }
            }

            if (observed.lastId == 9223372036854775807L) {
                throw new IllegalStateException("message IDs exhausted");
            }

            int first = 0;
            long occupancy = observed.occupancy;
            while (occupancy > capacity - copy.length) {
                occupancy -= observed.entries[first].content.length;
                first++;
            }

            long id = observed.lastId + 1;
            Entry[] entries = new Entry[observed.entries.length - first + 1];
            for (int i = first; i < observed.entries.length; i++) {
                entries[i - first] = observed.entries[i];
            }
            entries[entries.length - 1] = new Entry(id, draft, copy);
            State updated = new State(entries, occupancy + copy.length, id);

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
            throw new IllegalArgumentException("invalid message ID or validator");
        }

        State observed = state;
        for (int i = 0; i < observed.entries.length; i++) {
            Entry entry = observed.entries[i];
            if (entry.id == messageId) {
                return entry.validator.equals(validator) ? new Message(entry) : null;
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
            for (int i = removed; i < observed.entries.length; i++) {
                entries[i - removed] = observed.entries[i];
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

    private static boolean sameContent(byte[] first, byte[] second) {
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

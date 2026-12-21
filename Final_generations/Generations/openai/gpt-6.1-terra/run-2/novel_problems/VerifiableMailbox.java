@VerifiableMailbox.ThreadSafe
public final class VerifiableMailbox {
    @interface ThreadSafe {}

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

    /*
     * Writers build immutable replacement states outside the commit lock.
     * A conflicting publication causes the operation to recompute its result.
     * Readers observe one published state without acquiring the commit lock.
     * Capacity is reclaimed by eviction; operations do not wait for space.
     */
    public long receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("content must be nonempty");
        }
        if ((long) content.length > capacity) {
            throw new IllegalArgumentException("content exceeds capacity");
        }

        byte[] payload = copyBytes(content);

        for (;;) {
            State observed = state;

            for (int i = 0; i < observed.entries.length; i++) {
                if (sameBytes(observed.entries[i].content, payload)) {
                    return -1;
                }
            }

            if (observed.lastId == Long.MAX_VALUE) {
                throw new IllegalStateException("message IDs exhausted");
            }

            long remaining = observed.occupancy;
            int first = 0;
            while (remaining > capacity - payload.length) {
                remaining -= observed.entries[first].content.length;
                first++;
            }

            long id = observed.lastId + 1;
            Entry[] replacement = new Entry[observed.entries.length - first + 1];
            int destination = 0;
            for (int i = first; i < observed.entries.length; i++) {
                replacement[destination++] = observed.entries[i];
            }
            replacement[destination] = new Entry(id, draft, payload);

            State updated = new State(replacement, remaining + payload.length, id);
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
        int low = 0;
        int high = observed.entries.length - 1;
        while (low <= high) {
            int middle = low + (high - low) / 2;
            Entry entry = observed.entries[middle];
            if (entry.id < messageId) {
                low = middle + 1;
            } else if (entry.id > messageId) {
                high = middle - 1;
            } else {
                if (!entry.validator.equals(validator)) {
                    return null;
                }
                return new Message(entry.id, entry.draft, entry.validator,
                        copyBytes(entry.content));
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
            long remaining = observed.occupancy;

            while (removed < observed.entries.length
                    && observed.entries[removed].id <= throughId) {
                remaining -= observed.entries[removed].content.length;
                removed++;
            }

            if (removed == 0) {
                return 0;
            }

            Entry[] replacement = new Entry[observed.entries.length - removed];
            for (int i = 0; i < replacement.length; i++) {
                replacement[i] = observed.entries[i + removed];
            }
            State updated = new State(replacement, remaining, observed.lastId);

            synchronized (commitLock) {
                if (state == observed) {
                    state = updated;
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

    public static final class Message {
        public final long id;
        public final boolean draft;
        public final String validator;
        public final byte[] content;

        private Message(long id, boolean draft, String validator, byte[] content) {
            this.id = id;
            this.draft = draft;
            this.validator = validator;
            this.content = content;
        }
    }

    public static final class Header {
        public final long capacity;
        public final long occupancy;
        public final long[] messageIds;
        public final String[] strongValidators;
        public final String[] weakValidators;

        private Header(long capacity, long occupancy, long[] messageIds,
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

            int weakCount = 0;
            for (int i = 0; i < entries.length; i++) {
                if (entries[i].draft) {
                    weakCount++;
                }
            }
            weakValidators = new String[weakCount];
            strongValidators = new String[entries.length - weakCount];

            int weakIndex = 0;
            int strongIndex = 0;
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

    private static byte[] copyBytes(byte[] source) {
        byte[] copy = new byte[source.length];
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

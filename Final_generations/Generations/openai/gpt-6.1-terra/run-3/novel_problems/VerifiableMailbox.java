@VerifiableMailbox.ThreadSafe
public final class VerifiableMailbox {
    @interface ThreadSafe {}

    private final long capacity;
    private final Object writerLock = new Object();
    private volatile State state;

    public VerifiableMailbox(int capacity) {
        this((long) capacity);
    }

    public VerifiableMailbox(long capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = capacity;
        this.state = new State(new Entry[0], 0, 0);
    }

    public long receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("Content must not be null or empty");
        }
        if ((long) content.length > capacity) {
            throw new IllegalArgumentException("Content exceeds capacity");
        }

        byte[] copy = copyBytes(content);

        synchronized (writerLock) {
            State current = state;

            for (int i = 0; i < current.entries.length; i++) {
                if (sameBytes(current.entries[i].content, copy)) {
                    return -1;
                }
            }

            if (current.lastId == 0x7fffffffffffffffL) {
                throw new IllegalStateException("Message IDs exhausted");
            }

            long occupied = current.occupancy;
            int first = 0;
            while ((long) copy.length > capacity - occupied) {
                occupied -= current.entries[first].content.length;
                first++;
            }

            long id = current.lastId + 1;
            Entry added = new Entry(id, copy, draft);
            int remaining = current.entries.length - first;
            Entry[] nextEntries = new Entry[remaining + 1];
            for (int i = 0; i < remaining; i++) {
                nextEntries[i] = current.entries[first + i];
            }
            nextEntries[remaining] = added;

            state = new State(nextEntries, occupied + copy.length, id);
            return id;
        }
    }

    public Message fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0) {
            throw new IllegalArgumentException("Message ID must be positive");
        }
        if (validator == null) {
            throw new IllegalArgumentException("Validator must not be null");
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
                return new Message(entry.id, copyBytes(entry.content),
                                   entry.draft, entry.validator);
            }
        }
        return null;
    }

    public int prune(long throughId) {
        if (throughId < 0) {
            throw new IllegalArgumentException("throughId must be nonnegative");
        }

        synchronized (writerLock) {
            State current = state;
            int removed = 0;
            long occupied = current.occupancy;

            while (removed < current.entries.length
                    && current.entries[removed].id <= throughId) {
                occupied -= current.entries[removed].content.length;
                removed++;
            }

            if (removed == 0) {
                return 0;
            }

            Entry[] nextEntries = new Entry[current.entries.length - removed];
            for (int i = 0; i < nextEntries.length; i++) {
                nextEntries[i] = current.entries[removed + i];
            }
            state = new State(nextEntries, occupied, current.lastId);
            return removed;
        }
    }

    public Header snapshotHeader() {
        State observed = state;
        long[] ids = new long[observed.entries.length];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = observed.entries[i].id;
        }

        return new Header(capacity, observed.occupancy, ids,
                          copyStrings(observed.strongValidators),
                          copyStrings(observed.weakValidators));
    }

    public static final class Message {
        public final long messageId;
        public final byte[] content;
        public final boolean draft;
        public final String validator;

        private Message(long messageId, byte[] content, boolean draft,
                        String validator) {
            this.messageId = messageId;
            this.content = content;
            this.draft = draft;
            this.validator = validator;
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
     * Published states and their contents are never modified. Writers publish
     * a complete replacement; readers can therefore operate without the
     * writer lock and observe one coherent state.
     */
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

            strongValidators = new String[strongCount];
            weakValidators = new String[weakCount];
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

    private static boolean sameBytes(byte[] left, byte[] right) {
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

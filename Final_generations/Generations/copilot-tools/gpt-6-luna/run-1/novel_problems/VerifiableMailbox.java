@VerifiableMailbox.ThreadSafe
public final class VerifiableMailbox {
    @interface ThreadSafe {}

    private final int capacity;
    private final Object mutationLock = new Object();
    private volatile State state;
    private long nextId = 1L;
    private boolean idExhausted;

    public VerifiableMailbox(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.state = new State(new Entry[0], 0, new String[0], new String[0]);
    }

    public long receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("content must not be null or empty");
        }
        if (content.length > capacity) {
            throw new IllegalArgumentException("content exceeds mailbox capacity");
        }
        byte[] retainedContent = content.clone();

        synchronized (mutationLock) {
            State current = state;

            for (Entry entry : current.entries) {
                if (contentsEqual(entry.content, retainedContent)) {
                    return -1L;
                }
            }

            if (idExhausted) {
                throw new IllegalStateException("message ID space exhausted");
            }

            int firstRetained = 0;
            int remainingOccupancy = current.occupancy;
            while (remainingOccupancy + retainedContent.length > capacity) {
                remainingOccupancy -= current.entries[firstRetained].content.length;
                firstRetained++;
            }

            long id = nextId;
            String validator = (draft ? "W-" : "S-") + id;
            Entry added = new Entry(id, retainedContent, draft, validator);
            int retainedCount = current.entries.length - firstRetained;
            Entry[] entries = new Entry[retainedCount + 1];
            System.arraycopy(current.entries, firstRetained, entries, 0, retainedCount);
            entries[retainedCount] = added;

            int occupancy = remainingOccupancy + retainedContent.length;
            state = createState(entries, occupancy);

            if (id == Long.MAX_VALUE) {
                idExhausted = true;
            } else {
                nextId = id + 1L;
            }
            return id;
        }
    }

    public Message fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0L) {
            throw new IllegalArgumentException("message ID must be positive");
        }
        if (validator == null) {
            throw new IllegalArgumentException("validator must not be null");
        }

        State observed = state;
        for (Entry entry : observed.entries) {
            if (entry.id == messageId && entry.validator.equals(validator)) {
                return new Message(entry.id, entry.content, entry.draft, entry.validator);
            }
        }
        return null;
    }

    public int prune(long throughId) {
        if (throughId < 0L) {
            throw new IllegalArgumentException("throughId must be nonnegative");
        }

        synchronized (mutationLock) {
            State current = state;
            int firstRetained = 0;
            int occupancy = current.occupancy;

            while (firstRetained < current.entries.length
                    && current.entries[firstRetained].id <= throughId) {
                occupancy -= current.entries[firstRetained].content.length;
                firstRetained++;
            }

            int removed = firstRetained;
            if (removed != 0) {
                Entry[] entries = new Entry[current.entries.length - removed];
                System.arraycopy(current.entries, removed, entries, 0, entries.length);
                state = createState(entries, occupancy);
            }
            return removed;
        }
    }

    public Header snapshotHeader() {
        State observed = state;
        long[] messageIds = new long[observed.entries.length];
        for (int i = 0; i < observed.entries.length; i++) {
            messageIds[i] = observed.entries[i].id;
        }
        return new Header(
                capacity,
                observed.occupancy,
                messageIds,
                observed.strongValidators.clone(),
                observed.weakValidators.clone());
    }

    private static State createState(Entry[] entries, int occupancy) {
        int strongCount = 0;
        int weakCount = 0;
        for (Entry entry : entries) {
            if (entry.draft) {
                weakCount++;
            } else {
                strongCount++;
            }
        }

        String[] strongValidators = new String[strongCount];
        String[] weakValidators = new String[weakCount];
        int strongIndex = 0;
        int weakIndex = 0;
        for (Entry entry : entries) {
            if (entry.draft) {
                weakValidators[weakIndex++] = entry.validator;
            } else {
                strongValidators[strongIndex++] = entry.validator;
            }
        }
        return new State(entries, occupancy, strongValidators, weakValidators);
    }

    private static boolean contentsEqual(byte[] left, byte[] right) {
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

    private static final class Entry {
        private final long id;
        private final byte[] content;
        private final boolean draft;
        private final String validator;

        private Entry(long id, byte[] content, boolean draft, String validator) {
            this.id = id;
            this.content = content;
            this.draft = draft;
            this.validator = validator;
        }
    }

    private static final class State {
        private final Entry[] entries;
        private final int occupancy;
        private final String[] strongValidators;
        private final String[] weakValidators;

        private State(
                Entry[] entries,
                int occupancy,
                String[] strongValidators,
                String[] weakValidators) {
            this.entries = entries;
            this.occupancy = occupancy;
            this.strongValidators = strongValidators;
            this.weakValidators = weakValidators;
        }
    }

    public static final class Message {
        private final long messageId;
        private final byte[] content;
        private final boolean draft;
        private final String validator;

        private Message(long messageId, byte[] content, boolean draft, String validator) {
            this.messageId = messageId;
            this.content = content.clone();
            this.draft = draft;
            this.validator = validator;
        }

        public long getMessageId() {
            return messageId;
        }

        public byte[] getContent() {
            return content.clone();
        }

        public boolean isDraft() {
            return draft;
        }

        public String getValidator() {
            return validator;
        }
    }

    public static final class Header {
        private final int capacity;
        private final int occupancy;
        private final long[] messageIds;
        private final String[] strongValidators;
        private final String[] weakValidators;

        private Header(
                int capacity,
                int occupancy,
                long[] messageIds,
                String[] strongValidators,
                String[] weakValidators) {
            this.capacity = capacity;
            this.occupancy = occupancy;
            this.messageIds = messageIds;
            this.strongValidators = strongValidators;
            this.weakValidators = weakValidators;
        }

        public int getCapacity() {
            return capacity;
        }

        public int getOccupancy() {
            return occupancy;
        }

        public long[] getMessageIds() {
            return messageIds.clone();
        }

        public String[] getStrongValidators() {
            return strongValidators.clone();
        }

        public String[] getWeakValidators() {
            return weakValidators.clone();
        }
    }
}

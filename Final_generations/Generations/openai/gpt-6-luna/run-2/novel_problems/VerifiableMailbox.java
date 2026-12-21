@VerifiableMailbox.ThreadSafe
public final class VerifiableMailbox {
    @interface ThreadSafe {}

    private final int capacity;
    private final Object mutationLock = new Object();

    /*
     * State and everything reachable from it are immutable after publication.
     * Readers can therefore observe a coherent state without acquiring the
     * writer lock.
     */
    private volatile State state;

    // Accessed only while holding mutationLock.
    private long nextId = 1L;
    private boolean idsExhausted;

    public VerifiableMailbox(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.state = new State(0, new Entry[0], new String[0], new String[0]);
    }

    /**
     * Adds content unless byte-for-byte identical content is already stored.
     * Returns -1 for a duplicate, or the assigned positive message ID.
     */
    public long receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("content must not be null or empty");
        }
        if (content.length > capacity) {
            throw new IllegalArgumentException("content exceeds mailbox capacity");
        }

        byte[] retainedContent = copyBytes(content);

        synchronized (mutationLock) {
            State current = state;

            for (Entry entry : current.messages) {
                if (sameBytes(entry.content, retainedContent)) {
                    return -1L;
                }
            }

            if (idsExhausted) {
                throw new IllegalStateException("message ID space exhausted");
            }

            int firstRetained = 0;
            int remainingOccupancy = current.occupancy;
            while (remainingOccupancy > capacity - retainedContent.length) {
                remainingOccupancy -= current.messages[firstRetained].content.length;
                firstRetained++;
            }

            long id = nextId;
            String validator = (draft ? "W-" : "S-") + id;
            Entry newEntry = new Entry(id, retainedContent, draft, validator);

            int retainedCount = current.messages.length - firstRetained;
            Entry[] newMessages = new Entry[retainedCount + 1];
            for (int i = 0; i < retainedCount; i++) {
                newMessages[i] = current.messages[firstRetained + i];
            }
            newMessages[retainedCount] = newEntry;

            int newOccupancy = remainingOccupancy + retainedContent.length;
            state = buildState(newOccupancy, newMessages);

            if (id == Long.MAX_VALUE) {
                idsExhausted = true;
            } else {
                nextId = id + 1L;
            }
            return id;
        }
    }

    /**
     * Returns a detached message only when both its ID and validator match.
     * Fetching does not remove the message.
     */
    public Message fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0L) {
            throw new IllegalArgumentException("messageId must be positive");
        }
        if (validator == null) {
            throw new IllegalArgumentException("validator must not be null");
        }

        State observed = state;
        for (Entry entry : observed.messages) {
            if (entry.id == messageId && entry.validator.equals(validator)) {
                return new Message(entry.id, copyBytes(entry.content),
                        entry.draft, entry.validator);
            }
        }
        return null;
    }

    /**
     * Removes all messages whose IDs are at most throughId.
     *
     * @return the number of messages removed
     */
    public int prune(long throughId) {
        if (throughId < 0L) {
            throw new IllegalArgumentException("throughId must be nonnegative");
        }

        synchronized (mutationLock) {
            State current = state;
            int firstRetained = 0;
            int reclaimedBytes = 0;

            while (firstRetained < current.messages.length
                    && current.messages[firstRetained].id <= throughId) {
                reclaimedBytes += current.messages[firstRetained].content.length;
                firstRetained++;
            }

            if (firstRetained == 0) {
                return 0;
            }

            int newCount = current.messages.length - firstRetained;
            Entry[] newMessages = new Entry[newCount];
            for (int i = 0; i < newCount; i++) {
                newMessages[i] = current.messages[firstRetained + i];
            }

            state = buildState(current.occupancy - reclaimedBytes, newMessages);
            return firstRetained;
        }
    }

    /**
     * Returns a coherent, detached view of the mailbox header.
     */
    public SnapshotHeader snapshotHeader() {
        State observed = state;
        long[] ids = new long[observed.messages.length];
        for (int i = 0; i < observed.messages.length; i++) {
            ids[i] = observed.messages[i].id;
        }

        return new SnapshotHeader(
                capacity,
                observed.occupancy,
                ids,
                observed.strongValidators.clone(),
                observed.weakValidators.clone());
    }

    private static State buildState(int occupancy, Entry[] messages) {
        int strongCount = 0;
        int weakCount = 0;

        for (Entry entry : messages) {
            if (entry.draft) {
                weakCount++;
            } else {
                strongCount++;
            }
        }

        String[] strong = new String[strongCount];
        String[] weak = new String[weakCount];
        int strongIndex = 0;
        int weakIndex = 0;

        for (Entry entry : messages) {
            if (entry.draft) {
                weak[weakIndex++] = entry.validator;
            } else {
                strong[strongIndex++] = entry.validator;
            }
        }

        return new State(occupancy, messages, strong, weak);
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

    private static byte[] copyBytes(byte[] source) {
        byte[] copy = new byte[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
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
        private final int occupancy;
        private final Entry[] messages;
        private final String[] strongValidators;
        private final String[] weakValidators;

        private State(int occupancy, Entry[] messages,
                      String[] strongValidators, String[] weakValidators) {
            this.occupancy = occupancy;
            this.messages = messages;
            this.strongValidators = strongValidators;
            this.weakValidators = weakValidators;
        }
    }

    public static final class Message {
        public final long messageId;
        public final byte[] content;
        public final boolean draft;
        public final String validator;

        private Message(long messageId, byte[] content,
                        boolean draft, String validator) {
            this.messageId = messageId;
            this.content = content;
            this.draft = draft;
            this.validator = validator;
        }

        public long getMessageId() {
            return messageId;
        }

        public byte[] getContent() {
            return copyBytes(content);
        }

        public boolean isDraft() {
            return draft;
        }

        public String getValidator() {
            return validator;
        }
    }

    public static final class SnapshotHeader {
        public final int capacity;
        public final int occupancy;
        public final long[] messageIds;
        public final String[] strongValidators;
        public final String[] weakValidators;

        private SnapshotHeader(int capacity, int occupancy, long[] messageIds,
                               String[] strongValidators, String[] weakValidators) {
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

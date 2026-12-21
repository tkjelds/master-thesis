@VerifiableMailbox.ThreadSafe
public final class VerifiableMailbox {
    @interface ThreadSafe {}

    private final long capacity;
    private final Object mutationLock = new Object();
    private volatile State state = new State(new Message[0], 0L, 1L, false);

    public VerifiableMailbox(long capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
    }

    public long receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("content must not be null or empty");
        }
        if ((long) content.length > capacity) {
            throw new IllegalArgumentException("content exceeds capacity");
        }

        byte[] retainedContent = copy(content);

        synchronized (mutationLock) {
            State current = state;

            for (Message message : current.messages) {
                if (sameContent(message.content, retainedContent)) {
                    return -1L;
                }
            }

            if (current.idsExhausted) {
                throw new IllegalStateException("message IDs are exhausted");
            }

            int evicted = 0;
            long remainingBytes = current.occupancy;
            while (remainingBytes > capacity - retainedContent.length) {
                remainingBytes -= current.messages[evicted].content.length;
                evicted++;
            }

            long id = current.nextId;
            boolean idsExhausted = id == Long.MAX_VALUE;
            long nextId = idsExhausted ? id : id + 1L;

            Message[] messages = new Message[current.messages.length - evicted + 1];
            int retainedCount = current.messages.length - evicted;
            System.arraycopy(current.messages, evicted, messages, 0, retainedCount);
            messages[retainedCount] = new Message(id, draft, retainedContent);

            state = new State(
                messages,
                remainingBytes + retainedContent.length,
                nextId,
                idsExhausted
            );
            return id;
        }
    }

    public Message fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0) {
            throw new IllegalArgumentException("messageId must be positive");
        }
        if (validator == null) {
            throw new IllegalArgumentException("validator must not be null");
        }

        State current = state;
        for (Message message : current.messages) {
            if (message.id == messageId && message.validator.equals(validator)) {
                return new Message(message.id, message.draft, copy(message.content));
            }
        }
        return null;
    }

    public int prune(long throughId) {
        if (throughId < 0) {
            throw new IllegalArgumentException("throughId must be nonnegative");
        }

        synchronized (mutationLock) {
            State current = state;
            int removed = 0;
            while (removed < current.messages.length
                    && current.messages[removed].id <= throughId) {
                removed++;
            }

            if (removed == 0) {
                return 0;
            }

            Message[] messages = new Message[current.messages.length - removed];
            System.arraycopy(current.messages, removed, messages, 0, messages.length);

            long occupancy = 0L;
            for (Message message : messages) {
                occupancy += message.content.length;
            }

            state = new State(messages, occupancy, current.nextId, current.idsExhausted);
            return removed;
        }
    }

    public Header snapshotHeader() {
        State current = state;
        long[] messageIds = new long[current.messages.length];
        String[] strongValidators = new String[current.strongValidators.length];
        String[] weakValidators = new String[current.weakValidators.length];

        for (int i = 0; i < current.messages.length; i++) {
            messageIds[i] = current.messages[i].id;
        }
        System.arraycopy(current.strongValidators, 0, strongValidators, 0, strongValidators.length);
        System.arraycopy(current.weakValidators, 0, weakValidators, 0, weakValidators.length);

        return new Header(capacity, current.occupancy, messageIds, strongValidators, weakValidators);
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

    private static byte[] copy(byte[] source) {
        byte[] result = new byte[source.length];
        System.arraycopy(source, 0, result, 0, source.length);
        return result;
    }

    public static final class Message {
        private final long id;
        private final boolean draft;
        private final byte[] content;
        private final String validator;

        private Message(long id, boolean draft, byte[] content) {
            this.id = id;
            this.draft = draft;
            this.content = content;
            this.validator = (draft ? "W-" : "S-") + id;
        }

        public long getId() {
            return id;
        }

        public boolean isDraft() {
            return draft;
        }

        public byte[] getContent() {
            return copy(content);
        }

        public String getValidator() {
            return validator;
        }
    }

    public static final class Header {
        private final long capacity;
        private final long occupancy;
        private final long[] messageIds;
        private final String[] strongValidators;
        private final String[] weakValidators;

        private Header(
                long capacity,
                long occupancy,
                long[] messageIds,
                String[] strongValidators,
                String[] weakValidators) {
            this.capacity = capacity;
            this.occupancy = occupancy;
            this.messageIds = messageIds;
            this.strongValidators = strongValidators;
            this.weakValidators = weakValidators;
        }

        public long getCapacity() {
            return capacity;
        }

        public long getOccupancy() {
            return occupancy;
        }

        public long[] getMessageIds() {
            return copy(messageIds);
        }

        public String[] getStrongValidators() {
            return copy(strongValidators);
        }

        public String[] getWeakValidators() {
            return copy(weakValidators);
        }

        private static long[] copy(long[] source) {
            long[] result = new long[source.length];
            System.arraycopy(source, 0, result, 0, source.length);
            return result;
        }

        private static String[] copy(String[] source) {
            String[] result = new String[source.length];
            System.arraycopy(source, 0, result, 0, source.length);
            return result;
        }
    }

    private static final class State {
        private final Message[] messages;
        private final long occupancy;
        private final long nextId;
        private final boolean idsExhausted;
        private final String[] strongValidators;
        private final String[] weakValidators;

        private State(Message[] messages, long occupancy, long nextId, boolean idsExhausted) {
            this.messages = messages;
            this.occupancy = occupancy;
            this.nextId = nextId;
            this.idsExhausted = idsExhausted;

            int strongCount = 0;
            int weakCount = 0;
            for (Message message : messages) {
                if (message.draft) {
                    weakCount++;
                } else {
                    strongCount++;
                }
            }

            strongValidators = new String[strongCount];
            weakValidators = new String[weakCount];
            int strongIndex = 0;
            int weakIndex = 0;
            for (Message message : messages) {
                if (message.draft) {
                    weakValidators[weakIndex++] = message.validator;
                } else {
                    strongValidators[strongIndex++] = message.validator;
                }
            }
        }
    }
}

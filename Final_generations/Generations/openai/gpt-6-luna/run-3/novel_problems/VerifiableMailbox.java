@VerifiableMailbox.ThreadSafe
public final class VerifiableMailbox {
    @interface ThreadSafe {}

    private final int capacity;

    private Message[] messages = new Message[0];
    private String[] strongValidators = new String[0];
    private String[] weakValidators = new String[0];
    private int occupancy;

    private long nextId = 1L;
    private boolean idsExhausted;

    /*
     * This monitor coordinates a readers-writer protocol. Readers may inspect
     * the immutable state concurrently; writers have exclusive access while
     * constructing and committing a complete state transition.
     */
    private final Object coordination = new Object();
    private int activeReaders;
    private int waitingWriters;
    private boolean writerActive;

    public VerifiableMailbox(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
    }

    public long receive(byte[] content, boolean draft) {
        if (content == null) {
            throw new IllegalArgumentException("content must not be null");
        }
        if (content.length == 0) {
            throw new IllegalArgumentException("content must not be empty");
        }
        if (content.length > capacity) {
            throw new IllegalArgumentException("content exceeds mailbox capacity");
        }

        byte[] retainedContent = copyBytes(content);
        acquireWrite();
        try {
            for (int i = 0; i < messages.length; i++) {
                if (bytesEqual(messages[i].content, retainedContent)) {
                    return -1L;
                }
            }

            if (idsExhausted) {
                throw new IllegalStateException("message ID space exhausted");
            }

            int evicted = 0;
            long remainingBytes = occupancy;
            while (remainingBytes + retainedContent.length > capacity) {
                remainingBytes -= messages[evicted].content.length;
                evicted++;
            }

            int newMessageCount = messages.length - evicted + 1;
            long assignedId = nextId;
            String validator = (draft ? "W-" : "S-") + assignedId;
            Message inserted = new Message(
                    assignedId, retainedContent, draft, validator);

            int newStrongCount = draft ? 0 : 1;
            int newWeakCount = draft ? 1 : 0;
            for (int i = evicted; i < messages.length; i++) {
                if (messages[i].draft) {
                    newWeakCount++;
                } else {
                    newStrongCount++;
                }
            }

            Message[] nextMessages = new Message[newMessageCount];
            String[] nextStrongValidators = new String[newStrongCount];
            String[] nextWeakValidators = new String[newWeakCount];

            int messageIndex = 0;
            int strongIndex = 0;
            int weakIndex = 0;
            for (int i = evicted; i < messages.length; i++) {
                Message message = messages[i];
                nextMessages[messageIndex++] = message;
                if (message.draft) {
                    nextWeakValidators[weakIndex++] = message.validator;
                } else {
                    nextStrongValidators[strongIndex++] = message.validator;
                }
            }

            nextMessages[messageIndex] = inserted;
            if (draft) {
                nextWeakValidators[weakIndex] = validator;
            } else {
                nextStrongValidators[strongIndex] = validator;
            }

            messages = nextMessages;
            strongValidators = nextStrongValidators;
            weakValidators = nextWeakValidators;
            occupancy = (int) (remainingBytes + retainedContent.length);

            if (assignedId == Long.MAX_VALUE) {
                idsExhausted = true;
            } else {
                nextId = assignedId + 1L;
            }
            return assignedId;
        } finally {
            releaseWrite();
        }
    }

    public Message fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0L) {
            throw new IllegalArgumentException("messageId must be positive");
        }
        if (validator == null) {
            throw new IllegalArgumentException("validator must not be null");
        }

        acquireRead();
        try {
            for (int i = 0; i < messages.length; i++) {
                Message message = messages[i];
                if (message.id == messageId && message.validator.equals(validator)) {
                    return new Message(
                            message.id,
                            copyBytes(message.content),
                            message.draft,
                            message.validator);
                }
            }
            return null;
        } finally {
            releaseRead();
        }
    }

    public int prune(long throughId) {
        if (throughId < 0L) {
            throw new IllegalArgumentException("throughId must be nonnegative");
        }

        acquireWrite();
        try {
            int removed = 0;
            while (removed < messages.length && messages[removed].id <= throughId) {
                removed++;
            }
            if (removed == 0) {
                return 0;
            }

            int remainingCount = messages.length - removed;
            int newStrongCount = 0;
            int newWeakCount = 0;
            long newOccupancy = occupancy;

            for (int i = 0; i < removed; i++) {
                newOccupancy -= messages[i].content.length;
            }
            for (int i = removed; i < messages.length; i++) {
                if (messages[i].draft) {
                    newWeakCount++;
                } else {
                    newStrongCount++;
                }
            }

            Message[] nextMessages = new Message[remainingCount];
            String[] nextStrongValidators = new String[newStrongCount];
            String[] nextWeakValidators = new String[newWeakCount];

            int strongIndex = 0;
            int weakIndex = 0;
            for (int i = removed; i < messages.length; i++) {
                Message message = messages[i];
                nextMessages[i - removed] = message;
                if (message.draft) {
                    nextWeakValidators[weakIndex++] = message.validator;
                } else {
                    nextStrongValidators[strongIndex++] = message.validator;
                }
            }

            messages = nextMessages;
            strongValidators = nextStrongValidators;
            weakValidators = nextWeakValidators;
            occupancy = (int) newOccupancy;
            return removed;
        } finally {
            releaseWrite();
        }
    }

    public Header snapshotHeader() {
        acquireRead();
        try {
            long[] ids = new long[messages.length];
            for (int i = 0; i < messages.length; i++) {
                ids[i] = messages[i].id;
            }
            return new Header(
                    capacity,
                    occupancy,
                    ids,
                    copyStrings(strongValidators),
                    copyStrings(weakValidators));
        } finally {
            releaseRead();
        }
    }

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (coordination) {
            while (writerActive || waitingWriters != 0) {
                try {
                    coordination.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            activeReaders++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseRead() {
        synchronized (coordination) {
            activeReaders--;
            if (activeReaders == 0) {
                coordination.notifyAll();
            }
        }
    }

    private void acquireWrite() {
        boolean interrupted = false;
        synchronized (coordination) {
            waitingWriters++;
            try {
                while (writerActive || activeReaders != 0) {
                    try {
                        coordination.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                writerActive = true;
            } finally {
                waitingWriters--;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseWrite() {
        synchronized (coordination) {
            writerActive = false;
            coordination.notifyAll();
        }
    }

    private static boolean bytesEqual(byte[] first, byte[] second) {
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

    public static final class Message {
        private final long id;
        private final byte[] content;
        private final boolean draft;
        private final String validator;

        private Message(long id, byte[] content, boolean draft, String validator) {
            this.id = id;
            this.content = content;
            this.draft = draft;
            this.validator = validator;
        }

        public long id() {
            return id;
        }

        public long getId() {
            return id;
        }

        public byte[] content() {
            return copyBytes(content);
        }

        public byte[] getContent() {
            return content();
        }

        public boolean draft() {
            return draft;
        }

        public boolean isDraft() {
            return draft;
        }

        public String validator() {
            return validator;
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

        public int capacity() {
            return capacity;
        }

        public int getCapacity() {
            return capacity;
        }

        public int occupancy() {
            return occupancy;
        }

        public int getOccupancy() {
            return occupancy;
        }

        public long[] messageIds() {
            return copyLongs(messageIds);
        }

        public long[] getMessageIds() {
            return messageIds();
        }

        public String[] strongValidators() {
            return copyStrings(strongValidators);
        }

        public String[] getStrongValidators() {
            return strongValidators();
        }

        public String[] weakValidators() {
            return copyStrings(weakValidators);
        }

        public String[] getWeakValidators() {
            return weakValidators();
        }

        private static long[] copyLongs(long[] source) {
            long[] copy = new long[source.length];
            for (int i = 0; i < source.length; i++) {
                copy[i] = source[i];
            }
            return copy;
        }
    }
}

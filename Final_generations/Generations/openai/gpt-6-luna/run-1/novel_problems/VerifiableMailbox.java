@VerifiableMailbox.ThreadSafe
public final class VerifiableMailbox {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 64;

    private final long capacity;
    private final Object stateLock = new Object();
    private final Object[] stripeLocks = new Object[STRIPE_COUNT];
    private final Entry[] buckets = new Entry[STRIPE_COUNT];

    private Entry head;
    private Entry tail;
    private Entry strongHead;
    private Entry strongTail;
    private Entry weakHead;
    private Entry weakTail;

    private long occupancy;
    private long nextId = 1;
    private boolean idsExhausted;

    public VerifiableMailbox(int capacity) {
        this((long) capacity);
    }

    public VerifiableMailbox(long capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = capacity;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripeLocks[i] = new Object();
        }
    }

    public long receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("Content must not be null or empty");
        }
        if ((long) content.length > capacity) {
            throw new IllegalArgumentException("Content exceeds mailbox capacity");
        }

        byte[] retainedContent = copy(content);

        synchronized (stateLock) {
            for (Entry current = head; current != null; current = current.next) {
                if (sameBytes(current.content, retainedContent)) {
                    return -1;
                }
            }

            if (idsExhausted) {
                throw new IllegalStateException("Message IDs are exhausted");
            }

            while (capacity - occupancy < retainedContent.length) {
                removeEntry(head);
            }

            long id = nextId;
            if (id == Long.MAX_VALUE) {
                idsExhausted = true;
            } else {
                nextId = id + 1;
            }

            String validator = (draft ? "W-" : "S-") + id;
            Entry entry = new Entry(id, retainedContent, draft, validator);
            appendEntry(entry);
            occupancy += retainedContent.length;
            addToBucket(entry);
            appendToValidatorList(entry);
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

        int stripe = stripeFor(messageId);
        synchronized (stripeLocks[stripe]) {
            for (Entry entry = buckets[stripe]; entry != null; entry = entry.bucketNext) {
                if (entry.id == messageId && entry.validator.equals(validator)) {
                    return new Message(entry.id, entry.content, entry.draft, entry.validator);
                }
            }
        }
        return null;
    }

    public long prune(long throughId) {
        if (throughId < 0) {
            throw new IllegalArgumentException("throughId must be nonnegative");
        }

        synchronized (stateLock) {
            long removed = 0;
            while (head != null && head.id <= throughId) {
                removeEntry(head);
                removed++;
            }
            return removed;
        }
    }

    public SnapshotHeader snapshotHeader() {
        synchronized (stateLock) {
            int messageCount = 0;
            for (Entry entry = head; entry != null; entry = entry.next) {
                messageCount++;
            }

            long[] ids = new long[messageCount];
            int index = 0;
            for (Entry entry = head; entry != null; entry = entry.next) {
                ids[index++] = entry.id;
            }

            int strongCount = 0;
            for (Entry entry = strongHead; entry != null; entry = entry.validatorNext) {
                strongCount++;
            }
            String[] strongValidators = new String[strongCount];
            index = 0;
            for (Entry entry = strongHead; entry != null; entry = entry.validatorNext) {
                strongValidators[index++] = entry.validator;
            }

            int weakCount = 0;
            for (Entry entry = weakHead; entry != null; entry = entry.validatorNext) {
                weakCount++;
            }
            String[] weakValidators = new String[weakCount];
            index = 0;
            for (Entry entry = weakHead; entry != null; entry = entry.validatorNext) {
                weakValidators[index++] = entry.validator;
            }

            return new SnapshotHeader(capacity, occupancy, ids, strongValidators, weakValidators);
        }
    }

    private void appendEntry(Entry entry) {
        entry.previous = tail;
        if (tail == null) {
            head = entry;
        } else {
            tail.next = entry;
        }
        tail = entry;
    }

    private void appendToValidatorList(Entry entry) {
        if (entry.draft) {
            entry.validatorPrevious = weakTail;
            if (weakTail == null) {
                weakHead = entry;
            } else {
                weakTail.validatorNext = entry;
            }
            weakTail = entry;
        } else {
            entry.validatorPrevious = strongTail;
            if (strongTail == null) {
                strongHead = entry;
            } else {
                strongTail.validatorNext = entry;
            }
            strongTail = entry;
        }
    }

    private void removeEntry(Entry entry) {
        if (entry == null) {
            return;
        }

        if (entry.previous == null) {
            head = entry.next;
        } else {
            entry.previous.next = entry.next;
        }
        if (entry.next == null) {
            tail = entry.previous;
        } else {
            entry.next.previous = entry.previous;
        }

        if (entry.draft) {
            if (entry.validatorPrevious == null) {
                weakHead = entry.validatorNext;
            } else {
                entry.validatorPrevious.validatorNext = entry.validatorNext;
            }
            if (entry.validatorNext == null) {
                weakTail = entry.validatorPrevious;
            } else {
                entry.validatorNext.validatorPrevious = entry.validatorPrevious;
            }
        } else {
            if (entry.validatorPrevious == null) {
                strongHead = entry.validatorNext;
            } else {
                entry.validatorPrevious.validatorNext = entry.validatorNext;
            }
            if (entry.validatorNext == null) {
                strongTail = entry.validatorPrevious;
            } else {
                entry.validatorNext.validatorPrevious = entry.validatorPrevious;
            }
        }

        int stripe = stripeFor(entry.id);
        synchronized (stripeLocks[stripe]) {
            Entry previous = null;
            Entry current = buckets[stripe];
            while (current != null && current != entry) {
                previous = current;
                current = current.bucketNext;
            }
            if (current != null) {
                if (previous == null) {
                    buckets[stripe] = current.bucketNext;
                } else {
                    previous.bucketNext = current.bucketNext;
                }
            }
        }

        occupancy -= entry.content.length;
        entry.next = null;
        entry.previous = null;
        entry.validatorNext = null;
        entry.validatorPrevious = null;
        entry.bucketNext = null;
    }

    private void addToBucket(Entry entry) {
        int stripe = stripeFor(entry.id);
        synchronized (stripeLocks[stripe]) {
            entry.bucketNext = buckets[stripe];
            buckets[stripe] = entry;
        }
    }

    private static int stripeFor(long id) {
        return (int) (id % STRIPE_COUNT);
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

    private static byte[] copy(byte[] source) {
        byte[] result = new byte[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static final class Entry {
        final long id;
        final byte[] content;
        final boolean draft;
        final String validator;

        Entry next;
        Entry previous;
        Entry validatorNext;
        Entry validatorPrevious;
        Entry bucketNext;

        Entry(long id, byte[] content, boolean draft, String validator) {
            this.id = id;
            this.content = content;
            this.draft = draft;
            this.validator = validator;
        }
    }

    public static final class Message {
        private final long id;
        private final byte[] content;
        private final boolean draft;
        private final String validator;

        private Message(long id, byte[] content, boolean draft, String validator) {
            this.id = id;
            this.content = copy(content);
            this.draft = draft;
            this.validator = validator;
        }

        public long getId() {
            return id;
        }

        public byte[] getContent() {
            return copy(content);
        }

        public boolean isDraft() {
            return draft;
        }

        public String getValidator() {
            return validator;
        }
    }

    public static final class SnapshotHeader {
        private final long capacity;
        private final long occupancy;
        private final long[] messageIds;
        private final String[] strongValidators;
        private final String[] weakValidators;

        private SnapshotHeader(long capacity, long occupancy, long[] messageIds,
                               String[] strongValidators, String[] weakValidators) {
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
            for (int i = 0; i < source.length; i++) {
                result[i] = source[i];
            }
            return result;
        }

        private static String[] copy(String[] source) {
            String[] result = new String[source.length];
            for (int i = 0; i < source.length; i++) {
                result[i] = source[i];
            }
            return result;
        }
    }
}

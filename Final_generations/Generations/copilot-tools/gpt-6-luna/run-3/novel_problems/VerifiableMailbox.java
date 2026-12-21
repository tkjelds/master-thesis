@VerifiableMailbox.ThreadSafe
public final class VerifiableMailbox {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;

    private final int capacity;
    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    private int occupancy;
    private long nextId = 1;
    private boolean idsExhausted;

    private Entry head;
    private Entry tail;

    private Entry strongHead;
    private Entry strongTail;
    private Entry weakHead;
    private Entry weakTail;
    private int strongCount;
    private int weakCount;

    private interface LockedOperation<T> {
        T run();
    }

    private static final class Stripe {
        Entry head;
        Entry tail;
    }

    private static final class Entry {
        final long id;
        final byte[] content;
        final boolean draft;
        final String validator;
        final Stripe stripe;

        Entry previous;
        Entry next;
        Entry stripePrevious;
        Entry stripeNext;
        Entry validatorPrevious;
        Entry validatorNext;

        Entry(long id, byte[] content, boolean draft, String validator, Stripe stripe) {
            this.id = id;
            this.content = content;
            this.draft = draft;
            this.validator = validator;
            this.stripe = stripe;
        }
    }

    public static final class Message {
        public final long messageId;
        public final byte[] content;
        public final boolean draft;
        public final String validator;

        private Message(long messageId, byte[] content, boolean draft, String validator) {
            this.messageId = messageId;
            this.content = content;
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
        public final int capacity;
        public final int occupancy;
        public final long[] messageIds;
        public final String[] strongValidators;
        public final String[] weakValidators;

        private Header(int capacity, int occupancy, long[] messageIds,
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

    public VerifiableMailbox(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe();
        }
    }

    public long receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("content must not be null or empty");
        }
        if (content.length > capacity) {
            throw new IllegalArgumentException("content exceeds mailbox capacity");
        }
        final byte[] retainedContent = content.clone();

        return withAllLocks(0, new LockedOperation<Long>() {
            @Override
            public Long run() {
                for (Entry entry = head; entry != null; entry = entry.next) {
                    if (sameContent(entry.content, retainedContent)) {
                        return -1L;
                    }
                }
                if (idsExhausted) {
                    throw new IllegalStateException("message ID space exhausted");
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
                Stripe stripe = stripes[(int) (id % STRIPE_COUNT)];
                Entry entry = new Entry(id, retainedContent, draft, validator, stripe);
                appendEntry(entry);
                occupancy += retainedContent.length;
                appendValidator(entry);
                return id;
            }
        });
    }

    public Message fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0) {
            throw new IllegalArgumentException("messageId must be positive");
        }
        if (validator == null) {
            throw new IllegalArgumentException("validator must not be null");
        }

        Stripe stripe = stripes[(int) (messageId % STRIPE_COUNT)];
        synchronized (stripe) {
            for (Entry entry = stripe.head; entry != null; entry = entry.stripeNext) {
                if (entry.id == messageId && entry.validator.equals(validator)) {
                    return new Message(entry.id, entry.content.clone(), entry.draft, entry.validator);
                }
            }
            return null;
        }
    }

    public int prune(long throughId) {
        if (throughId < 0) {
            throw new IllegalArgumentException("throughId must be nonnegative");
        }

        return withAllLocks(0, new LockedOperation<Integer>() {
            @Override
            public Integer run() {
                int removed = 0;
                while (head != null && head.id <= throughId) {
                    removeEntry(head);
                    removed++;
                }
                return removed;
            }
        });
    }

    public Header snapshotHeader() {
        return withAllLocks(0, new LockedOperation<Header>() {
            @Override
            public Header run() {
                int messageCount = 0;
                for (Entry entry = head; entry != null; entry = entry.next) {
                    messageCount++;
                }

                long[] messageIds = new long[messageCount];
                int index = 0;
                for (Entry entry = head; entry != null; entry = entry.next) {
                    messageIds[index++] = entry.id;
                }

                String[] strongValidators = new String[strongCount];
                index = 0;
                for (Entry entry = strongHead; entry != null; entry = entry.validatorNext) {
                    strongValidators[index++] = entry.validator;
                }

                String[] weakValidators = new String[weakCount];
                index = 0;
                for (Entry entry = weakHead; entry != null; entry = entry.validatorNext) {
                    weakValidators[index++] = entry.validator;
                }

                return new Header(capacity, occupancy, messageIds, strongValidators, weakValidators);
            }
        });
    }

    private <T> T withAllLocks(int index, LockedOperation<T> operation) {
        if (index == stripes.length) {
            return operation.run();
        }
        synchronized (stripes[index]) {
            return withAllLocks(index + 1, operation);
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

        Stripe stripe = entry.stripe;
        entry.stripePrevious = stripe.tail;
        if (stripe.tail == null) {
            stripe.head = entry;
        } else {
            stripe.tail.stripeNext = entry;
        }
        stripe.tail = entry;
    }

    private void appendValidator(Entry entry) {
        if (entry.draft) {
            entry.validatorPrevious = weakTail;
            if (weakTail == null) {
                weakHead = entry;
            } else {
                weakTail.validatorNext = entry;
            }
            weakTail = entry;
            weakCount++;
        } else {
            entry.validatorPrevious = strongTail;
            if (strongTail == null) {
                strongHead = entry;
            } else {
                strongTail.validatorNext = entry;
            }
            strongTail = entry;
            strongCount++;
        }
    }

    private void removeEntry(Entry entry) {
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

        Stripe stripe = entry.stripe;
        if (entry.stripePrevious == null) {
            stripe.head = entry.stripeNext;
        } else {
            entry.stripePrevious.stripeNext = entry.stripeNext;
        }
        if (entry.stripeNext == null) {
            stripe.tail = entry.stripePrevious;
        } else {
            entry.stripeNext.stripePrevious = entry.stripePrevious;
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
            weakCount--;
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
            strongCount--;
        }

        occupancy -= entry.content.length;
    }

    private static boolean sameContent(byte[] left, byte[] right) {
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

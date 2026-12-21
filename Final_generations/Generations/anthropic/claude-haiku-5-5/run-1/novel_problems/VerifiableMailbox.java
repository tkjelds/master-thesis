@VerifiableMailbox.ThreadSafe
public class VerifiableMailbox {
    @interface ThreadSafe {}


    /** Detached copy of a stored message returned by fetchIfMatch. */
    public static final class Message {
        private final long id;
        private final boolean draft;
        private final byte[] content;

        private Message(long id, boolean draft, byte[] content) {
            this.id = id;
            this.draft = draft;
            this.content = content;
        }

        public long getId() {
            return id;
        }

        public boolean isDraft() {
            return draft;
        }

        public byte[] getContent() {
            return content.clone();
        }

        public String getValidator() {
            return draft ? "W-" + id : "S-" + id;
        }
    }

    /** Coherent, immutable-by-copy snapshot of the mailbox header. */
    public static final class Header {
        private final long capacity;
        private final long occupancy;
        private final long[] messageIds;
        private final String[] strongValidators;
        private final String[] weakValidators;

        private Header(long capacity, long occupancy, long[] messageIds,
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
            return messageIds.clone();
        }

        public String[] getStrongValidators() {
            return strongValidators.clone();
        }

        public String[] getWeakValidators() {
            return weakValidators.clone();
        }
    }

    /** Internal stored entry. Content is a private copy owned by the mailbox. */
    private static final class Entry {
        final long id;
        final boolean draft;
        final byte[] content;

        Entry(long id, boolean draft, byte[] content) {
            this.id = id;
            this.draft = draft;
            this.content = content;
        }

        String validator() {
            return draft ? "W-" + id : "S-" + id;
        }
    }

    private final long capacity;

    // Guarded by the reader/writer monitor "rwLock".
    private final Object rwLock = new Object();
    private int activeReaders;
    private boolean writerActive;
    private int waitingWriters;

    // Mailbox state; accessed only while holding the read or write lock.
    // Entries are stored in FIFO order in slots[head .. head+count), IDs ascending.
    private Entry[] slots = new Entry[16];
    private int head;
    private int count;
    private long occupancy;
    private long nextId = 1L;
    private boolean idsExhausted;

    public VerifiableMailbox(long capacityBytes) {
        if (capacityBytes <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacityBytes;
    }

    /**
     * Stores a copy of content unless an identical payload is already stored.
     * Returns the assigned positive ID, or -1 for a duplicate (no mutation).
     * Evicts oldest messages as needed. Never waits for capacity.
     */
    public long receive(byte[] content, boolean draft) {
        if (content == null) {
            throw new IllegalArgumentException("content must not be null");
        }
        if (content.length == 0) {
            throw new IllegalArgumentException("content must not be empty");
        }
        if (content.length > capacity) {
            throw new IllegalArgumentException("content exceeds total capacity");
        }
        byte[] copy = content.clone();

        acquireWrite();
        try {
            // Duplicate check across all stored messages, regardless of draft status.
            for (int i = head; i < head + count; i++) {
                if (sameBytes(slots[i].content, copy)) {
                    return -1L;
                }
            }

            // Reject ID exhaustion before any eviction.
            if (idsExhausted) {
                throw new IllegalStateException("message ID space exhausted");
            }
            long id = nextId;
            if (nextId == Long.MAX_VALUE) {
                idsExhausted = true;
            } else {
                nextId++;
            }

            long len = copy.length;
            while (occupancy + len > capacity) {
                evictHead();
            }

            appendTail(new Entry(id, draft, copy));
            occupancy += len;
            return id;
        } finally {
            releaseWrite();
        }
    }

    /**
     * Returns a detached copy when both ID and exact validator match a stored
     * entry; otherwise null. Does not consume the message.
     */
    public Message fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0) {
            throw new IllegalArgumentException("messageId must be positive");
        }
        if (validator == null) {
            throw new IllegalArgumentException("validator must not be null");
        }

        acquireRead();
        try {
            int idx = findIndex(messageId);
            if (idx < 0) {
                return null;
            }
            Entry e = slots[idx];
            if (!e.validator().equals(validator)) {
                return null;
            }
            return new Message(e.id, e.draft, e.content.clone());
        } finally {
            releaseRead();
        }
    }

    /**
     * Atomically removes all messages with ID <= throughId, reclaiming bytes.
     * Returns the number of removed messages.
     */
    public int prune(long throughId) {
        if (throughId < 0) {
            throw new IllegalArgumentException("throughId must be nonnegative");
        }

        acquireWrite();
        try {
            int removed = 0;
            while (count > 0 && slots[head].id <= throughId) {
                evictHead();
                removed++;
            }
            return removed;
        } finally {
            releaseWrite();
        }
    }

    /**
     * Returns capacity, occupancy, ordered IDs, and copied strong/weak validator
     * arrays, all from one consistent observation.
     */
    public Header snapshotHeader() {
        acquireRead();
        try {
            long[] ids = new long[count];
            int strongCount = 0;
            int weakCount = 0;
            for (int i = 0; i < count; i++) {
                Entry e = slots[head + i];
                ids[i] = e.id;
                if (e.draft) {
                    weakCount++;
                } else {
                    strongCount++;
                }
            }
            String[] strong = new String[strongCount];
            String[] weak = new String[weakCount];
            int si = 0;
            int wi = 0;
            for (int i = 0; i < count; i++) {
                Entry e = slots[head + i];
                if (e.draft) {
                    weak[wi++] = e.validator();
                } else {
                    strong[si++] = e.validator();
                }
            }
            return new Header(capacity, occupancy, ids, strong, weak);
        } finally {
            releaseRead();
        }
    }

    // ---- Internal helpers (caller must hold the appropriate lock) ----

    private void evictHead() {
        Entry e = slots[head];
        slots[head] = null;
        head++;
        count--;
        occupancy -= e.content.length;
        if (count == 0) {
            head = 0;
        }
    }

    private void appendTail(Entry e) {
        if (head + count == slots.length) {
            if (head > 0) {
                System.arraycopy(slots, head, slots, 0, count);
                for (int i = count; i < head + count; i++) {
                    slots[i] = null;
                }
                head = 0;
            } else {
                Entry[] bigger = new Entry[slots.length * 2];
                System.arraycopy(slots, 0, bigger, 0, count);
                slots = bigger;
            }
        }
        slots[head + count] = e;
        count++;
    }

    /** Binary search over ascending IDs; returns absolute slot index or -1. */
    private int findIndex(long id) {
        int lo = head;
        int hi = head + count - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            long midId = slots[mid].id;
            if (midId < id) {
                lo = mid + 1;
            } else if (midId > id) {
                hi = mid - 1;
            } else {
                return mid;
            }
        }
        return -1;
    }

    private static boolean sameBytes(byte[] a, byte[] b) {
        if (a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                return false;
            }
        }
        return true;
    }

    // ---- Reader/writer lock built from monitors ----

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (rwLock) {
            while (writerActive || waitingWriters > 0) {
                try {
                    rwLock.wait();
                } catch (InterruptedException ex) {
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
        synchronized (rwLock) {
            activeReaders--;
            if (activeReaders == 0) {
                rwLock.notifyAll();
            }
        }
    }

    private void acquireWrite() {
        boolean interrupted = false;
        synchronized (rwLock) {
            waitingWriters++;
            while (writerActive || activeReaders > 0) {
                try {
                    rwLock.wait();
                } catch (InterruptedException ex) {
                    interrupted = true;
                }
            }
            waitingWriters--;
            writerActive = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseWrite() {
        synchronized (rwLock) {
            writerActive = false;
            rwLock.notifyAll();
        }
    }
}

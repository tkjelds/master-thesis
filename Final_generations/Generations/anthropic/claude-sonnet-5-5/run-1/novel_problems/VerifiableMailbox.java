@VerifiableMailbox.ThreadSafe
public class VerifiableMailbox {
    @interface ThreadSafe {}


    /** Detached copy of a stored message. */
    public static final class MailMessage {
        private final long id;
        private final byte[] content;
        private final boolean draft;
        private final String validator;

        MailMessage(long id, byte[] content, boolean draft, String validator) {
            this.id = id;
            this.content = content;
            this.draft = draft;
            this.validator = validator;
        }

        public long getId() { return id; }
        public byte[] getContent() { return content.clone(); }
        public boolean isDraft() { return draft; }
        public String getValidator() { return validator; }
    }

    /** Coherent snapshot of the mailbox. */
    public static final class Header {
        private final long capacity;
        private final long occupancy;
        private final long[] ids;
        private final String[] strong;
        private final String[] weak;

        Header(long capacity, long occupancy, long[] ids, String[] strong, String[] weak) {
            this.capacity = capacity;
            this.occupancy = occupancy;
            this.ids = ids;
            this.strong = strong;
            this.weak = weak;
        }

        public long getCapacity() { return capacity; }
        public long getOccupancy() { return occupancy; }
        public long[] getMessageIds() { return ids.clone(); }
        public String[] getStrongValidators() { return strong.clone(); }
        public String[] getWeakValidators() { return weak.clone(); }
    }

    private static final class Entry {
        final long id;
        final byte[] content;
        final boolean draft;
        final String validator;
        final int hash;
        Entry idNext;
        Entry hashNext;

        Entry(long id, byte[] content, boolean draft, String validator, int hash) {
            this.id = id;
            this.content = content;
            this.draft = draft;
            this.validator = validator;
            this.hash = hash;
        }
    }

    /** Insertion-ordered hash set of strings (guarded externally). */
    private static final class ValidatorSet {
        private static final class Node {
            final String v;
            Node bucketNext;
            Node prev, next;
            Node(String v) { this.v = v; }
        }

        private Node[] buckets = new Node[16];
        private Node head, tail;
        private int size;

        private static int idx(String v, int len) {
            return (v.hashCode() & 0x7fffffff) % len;
        }

        boolean contains(String v) {
            for (Node n = buckets[idx(v, buckets.length)]; n != null; n = n.bucketNext) {
                if (n.v.equals(v)) return true;
            }
            return false;
        }

        void add(String v) {
            if (contains(v)) return;
            if (size >= buckets.length * 2) resize();
            Node n = new Node(v);
            int i = idx(v, buckets.length);
            n.bucketNext = buckets[i];
            buckets[i] = n;
            n.prev = tail;
            if (tail != null) tail.next = n; else head = n;
            tail = n;
            size++;
        }

        void remove(String v) {
            int i = idx(v, buckets.length);
            Node prevB = null;
            for (Node n = buckets[i]; n != null; prevB = n, n = n.bucketNext) {
                if (n.v.equals(v)) {
                    if (prevB == null) buckets[i] = n.bucketNext; else prevB.bucketNext = n.bucketNext;
                    if (n.prev != null) n.prev.next = n.next; else head = n.next;
                    if (n.next != null) n.next.prev = n.prev; else tail = n.prev;
                    size--;
                    return;
                }
            }
        }

        private void resize() {
            Node[] nb = new Node[buckets.length * 2];
            for (Node n = head; n != null; n = n.next) {
                int i = idx(n.v, nb.length);
                n.bucketNext = nb[i];
                nb[i] = n;
            }
            buckets = nb;
        }

        String[] toArray() {
            String[] r = new String[size];
            int k = 0;
            for (Node n = head; n != null; n = n.next) r[k++] = n.v;
            return r;
        }
    }

    private final long capacity;

    // Guarded by the read/write gate: readers (fetch, snapshot) run concurrently
    // with each other; writers (receive, prune) are exclusive.
    private final Object gate = new Object();
    private int activeReaders = 0;
    private int waitingWriters = 0;
    private boolean writing = false;

    private Entry[] queue = new Entry[16];
    private int qHead = 0;
    private int qCount = 0;
    private Entry[] idIndex = new Entry[16];
    private Entry[] hashIndex = new Entry[16];
    private final ValidatorSet strongSet = new ValidatorSet();
    private final ValidatorSet weakSet = new ValidatorSet();
    private long used = 0;
    private long lastId = 0;

    public VerifiableMailbox(long capacityBytes) {
        if (capacityBytes <= 0) throw new IllegalArgumentException("capacity must be positive");
        this.capacity = capacityBytes;
    }

    // ---- gate ----

    private void beginRead() {
        boolean interrupted = false;
        synchronized (gate) {
            while (writing || waitingWriters > 0) {
                try { gate.wait(); } catch (InterruptedException e) { interrupted = true; }
            }
            activeReaders++;
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private void endRead() {
        synchronized (gate) {
            activeReaders--;
            if (activeReaders == 0) gate.notifyAll();
        }
    }

    private void beginWrite() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            while (writing || activeReaders > 0) {
                try { gate.wait(); } catch (InterruptedException e) { interrupted = true; }
            }
            waitingWriters--;
            writing = true;
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private void endWrite() {
        synchronized (gate) {
            writing = false;
            gate.notifyAll();
        }
    }

    // ---- helpers (call only with appropriate gate mode) ----

    private static int hashOf(byte[] b) {
        int h = 1;
        for (int i = 0; i < b.length; i++) h = 31 * h + b[i];
        return h;
    }

    private static boolean sameBytes(byte[] a, byte[] b) {
        if (a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return false;
        return true;
    }

    private static int slot(long id, int len) {
        return (int) ((id ^ (id >>> 32)) & 0x7fffffff) % len;
    }

    private static int slot(int h, int len) {
        return (h & 0x7fffffff) % len;
    }

    private boolean isDuplicate(byte[] content, int h) {
        for (Entry e = hashIndex[slot(h, hashIndex.length)]; e != null; e = e.hashNext) {
            if (e.hash == h && sameBytes(e.content, content)) return true;
        }
        return false;
    }

    private void growQueue() {
        Entry[] nq = new Entry[queue.length * 2];
        for (int i = 0; i < qCount; i++) nq[i] = queue[(qHead + i) % queue.length];
        queue = nq;
        qHead = 0;
    }

    private void growIndexes() {
        Entry[] ni = new Entry[idIndex.length * 2];
        Entry[] nh = new Entry[hashIndex.length * 2];
        for (int i = 0; i < qCount; i++) {
            Entry e = queue[(qHead + i) % queue.length];
            int a = slot(e.id, ni.length);
            e.idNext = ni[a];
            ni[a] = e;
            int b = slot(e.hash, nh.length);
            e.hashNext = nh[b];
            nh[b] = e;
        }
        idIndex = ni;
        hashIndex = nh;
    }

    private void insert(Entry e) {
        if (qCount == queue.length) growQueue();
        if (qCount >= idIndex.length * 2) growIndexes();
        queue[(qHead + qCount) % queue.length] = e;
        qCount++;
        int a = slot(e.id, idIndex.length);
        e.idNext = idIndex[a];
        idIndex[a] = e;
        int b = slot(e.hash, hashIndex.length);
        e.hashNext = hashIndex[b];
        hashIndex[b] = e;
        if (e.draft) weakSet.add(e.validator); else strongSet.add(e.validator);
        used += e.content.length;
    }

    private void removeHead() {
        Entry e = queue[qHead];
        queue[qHead] = null;
        qHead = (qHead + 1) % queue.length;
        qCount--;
        int a = slot(e.id, idIndex.length);
        Entry prev = null;
        for (Entry c = idIndex[a]; c != null; prev = c, c = c.idNext) {
            if (c == e) {
                if (prev == null) idIndex[a] = c.idNext; else prev.idNext = c.idNext;
                break;
            }
        }
        int b = slot(e.hash, hashIndex.length);
        prev = null;
        for (Entry c = hashIndex[b]; c != null; prev = c, c = c.hashNext) {
            if (c == e) {
                if (prev == null) hashIndex[b] = c.hashNext; else prev.hashNext = c.hashNext;
                break;
            }
        }
        if (e.draft) weakSet.remove(e.validator); else strongSet.remove(e.validator);
        used -= e.content.length;
    }

    // ---- public API ----

    public long receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("content must be non-empty");
        }
        if (content.length > capacity) {
            throw new IllegalArgumentException("content exceeds capacity");
        }
        byte[] copy = content.clone();
        int h = hashOf(copy);
        beginWrite();
        try {
            if (isDuplicate(copy, h)) return -1;
            if (lastId == Long.MAX_VALUE) {
                throw new IllegalStateException("message id space exhausted");
            }
            while (used + copy.length > capacity) removeHead();
            long id = ++lastId;
            String validator = (draft ? "W-" : "S-") + id;
            insert(new Entry(id, copy, draft, validator, h));
            return id;
        } finally {
            endWrite();
        }
    }

    public MailMessage fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0) throw new IllegalArgumentException("id must be positive");
        if (validator == null) throw new IllegalArgumentException("validator must not be null");
        beginRead();
        try {
            for (Entry e = idIndex[slot(messageId, idIndex.length)]; e != null; e = e.idNext) {
                if (e.id == messageId) {
                    if (e.validator.equals(validator)) {
                        return new MailMessage(e.id, e.content.clone(), e.draft, e.validator);
                    }
                    return null;
                }
            }
            return null;
        } finally {
            endRead();
        }
    }

    public int prune(long throughId) {
        if (throughId < 0) throw new IllegalArgumentException("throughId must be nonnegative");
        beginWrite();
        try {
            int removed = 0;
            while (qCount > 0 && queue[qHead].id <= throughId) {
                removeHead();
                removed++;
            }
            return removed;
        } finally {
            endWrite();
        }
    }

    public Header snapshotHeader() {
        beginRead();
        try {
            long[] ids = new long[qCount];
            for (int i = 0; i < qCount; i++) ids[i] = queue[(qHead + i) % queue.length].id;
            return new Header(capacity, used, ids, strongSet.toArray(), weakSet.toArray());
        } finally {
            endRead();
        }
    }
}

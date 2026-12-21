@VerifiableMailbox.ThreadSafe
public final class VerifiableMailbox {
    @interface ThreadSafe {}


    private final long capacity;
    private final Object lock = new Object();

    // Guarded by lock. FIFO ring buffer, ordered by strictly increasing message ID.
    private Node[] ring = new Node[16];
    private int head;
    private int size;

    // Guarded by lock. Chained hash table over content hashes for duplicate detection.
    private Node[] buckets = new Node[16];
    private int bucketCount;

    // Guarded by lock.
    private long occupancy;
    private long lastId;

    public VerifiableMailbox(long capacityBytes) {
        if (capacityBytes <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacityBytes;
    }

    /**
     * Stores a copy of content. Returns -1 if byte-identical content is already stored
     * (no mutation). Otherwise evicts oldest messages as needed and returns the new ID.
     * Never blocks.
     */
    public long receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("content must be non-null and non-empty");
        }
        final int len = content.length;
        if (len > capacity) {
            throw new IllegalArgumentException("content exceeds total capacity");
        }
        byte[] copy = new byte[len];
        System.arraycopy(content, 0, copy, 0, len);
        int h = hashOf(copy);

        synchronized (lock) {
            if (findDuplicate(h, copy) != null) {
                return -1L;
            }
            if (lastId == Long.MAX_VALUE) {
                throw new IllegalStateException("message ID space exhausted");
            }
            while (occupancy + len > capacity) {
                evictHead();
            }
            long id = lastId + 1;
            lastId = id;
            Node n = new Node(id, copy, draft, h);
            pushTail(n);
            bucketInsert(n);
            occupancy += len;
            return id;
        }
    }

    /**
     * Returns a detached copy of the message if id and exact validator match a stored
     * message; otherwise null. Does not consume the message. Never blocks.
     */
    public Message fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0) {
            throw new IllegalArgumentException("message ID must be positive");
        }
        if (validator == null) {
            throw new IllegalArgumentException("validator must be non-null");
        }
        Node found;
        synchronized (lock) {
            found = findById(messageId);
        }
        // Node fields are immutable once stored, so these checks are safe outside the lock.
        if (found == null || !found.validator().equals(validator)) {
            return null;
        }
        byte[] copy = new byte[found.content.length];
        System.arraycopy(found.content, 0, copy, 0, copy.length);
        return new Message(found.id, found.validator(), copy);
    }

    /**
     * Removes all messages with ID <= throughId and returns how many were removed.
     * Never blocks.
     */
    public long prune(long throughId) {
        if (throughId < 0) {
            throw new IllegalArgumentException("throughId must be nonnegative");
        }
        synchronized (lock) {
            long removed = 0;
            while (size > 0 && ring[head].id <= throughId) {
                evictHead();
                removed++;
            }
            return removed;
        }
    }

    /**
     * Returns a coherent snapshot of capacity, occupancy, ordered IDs, and the strong
     * and weak validator arrays, all taken under one lock acquisition.
     */
    public Header snapshotHeader() {
        synchronized (lock) {
            int n = size;
            long[] ids = new long[n];
            int weakCount = 0;
            for (int i = 0; i < n; i++) {
                Node node = get(i);
                ids[i] = node.id;
                if (node.draft) {
                    weakCount++;
                }
            }
            String[] strong = new String[n - weakCount];
            String[] weak = new String[weakCount];
            int si = 0;
            int wi = 0;
            for (int i = 0; i < n; i++) {
                Node node = get(i);
                if (node.draft) {
                    weak[wi++] = node.validator();
                } else {
                    strong[si++] = node.validator();
                }
            }
            return new Header(capacity, occupancy, ids, strong, weak);
        }
    }

    // ---- Lock-held helpers (caller must hold lock) ----

    private Node get(int logicalIndex) {
        return ring[(head + logicalIndex) & (ring.length - 1)];
    }

    private void pushTail(Node n) {
        if (size == ring.length) {
            growRing();
        }
        ring[(head + size) & (ring.length - 1)] = n;
        size++;
    }

    private void growRing() {
        Node[] nr = new Node[ring.length * 2];
        for (int i = 0; i < size; i++) {
            nr[i] = get(i);
        }
        ring = nr;
        head = 0;
    }

    private Node popHead() {
        Node n = ring[head];
        ring[head] = null;
        head = (head + 1) & (ring.length - 1);
        size--;
        return n;
    }

    private void evictHead() {
        Node n = popHead();
        bucketRemove(n);
        occupancy -= n.content.length;
    }

    private Node findById(long id) {
        int lo = 0;
        int hi = size - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            Node m = get(mid);
            if (m.id == id) {
                return m;
            } else if (m.id < id) {
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return null;
    }

    private Node findDuplicate(int h, byte[] content) {
        int idx = bucketIndex(h, buckets.length);
        for (Node n = buckets[idx]; n != null; n = n.bucketNext) {
            if (n.hash == h && n.content.length == content.length && sameBytes(n.content, content)) {
                return n;
            }
        }
        return null;
    }

    private void bucketInsert(Node n) {
        if (bucketCount + 1 > buckets.length) {
            resizeBuckets(buckets.length * 2);
        }
        int idx = bucketIndex(n.hash, buckets.length);
        n.bucketNext = buckets[idx];
        buckets[idx] = n;
        bucketCount++;
    }

    private void bucketRemove(Node target) {
        int idx = bucketIndex(target.hash, buckets.length);
        Node prev = null;
        Node cur = buckets[idx];
        while (cur != null && cur != target) {
            prev = cur;
            cur = cur.bucketNext;
        }
        if (cur == null) {
            throw new IllegalStateException("internal invariant violated: node not indexed");
        }
        if (prev == null) {
            buckets[idx] = cur.bucketNext;
        } else {
            prev.bucketNext = cur.bucketNext;
        }
        cur.bucketNext = null;
        bucketCount--;
    }

    private void resizeBuckets(int newLen) {
        Node[] nb = new Node[newLen];
        for (int i = 0; i < buckets.length; i++) {
            Node n = buckets[i];
            while (n != null) {
                Node next = n.bucketNext;
                int idx = bucketIndex(n.hash, newLen);
                n.bucketNext = nb[idx];
                nb[idx] = n;
                n = next;
            }
        }
        buckets = nb;
    }

    private static int bucketIndex(int h, int len) {
        return (h ^ (h >>> 16)) & (len - 1);
    }

    private static int hashOf(byte[] b) {
        int h = 0x811c9dc5;
        for (int i = 0; i < b.length; i++) {
            h ^= (b[i] & 0xff);
            h *= 16777619;
        }
        return h;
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

    // ---- Nested types ----

    private static final class Node {
        final long id;
        final byte[] content;
        final boolean draft;
        final int hash;
        Node bucketNext;

        Node(long id, byte[] content, boolean draft, int hash) {
            this.id = id;
            this.content = content;
            this.draft = draft;
            this.hash = hash;
        }

        String validator() {
            return (draft ? "W-" : "S-") + id;
        }
    }

    public static final class Message {
        private final long id;
        private final String validator;
        private final byte[] content;

        Message(long id, String validator, byte[] content) {
            this.id = id;
            this.validator = validator;
            this.content = content;
        }

        public long getId() {
            return id;
        }

        public String getValidator() {
            return validator;
        }

        public byte[] getContent() {
            byte[] c = new byte[content.length];
            System.arraycopy(content, 0, c, 0, content.length);
            return c;
        }
    }

    public static final class Header {
        private final long capacity;
        private final long occupancy;
        private final long[] messageIds;
        private final String[] strongValidators;
        private final String[] weakValidators;

        Header(long capacity, long occupancy, long[] messageIds,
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
            long[] c = new long[messageIds.length];
            System.arraycopy(messageIds, 0, c, 0, messageIds.length);
            return c;
        }

        public String[] getStrongValidators() {
            String[] c = new String[strongValidators.length];
            System.arraycopy(strongValidators, 0, c, 0, strongValidators.length);
            return c;
        }

        public String[] getWeakValidators() {
            String[] c = new String[weakValidators.length];
            System.arraycopy(weakValidators, 0, c, 0, weakValidators.length);
            return c;
        }
    }
}

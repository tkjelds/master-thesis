@TaggedCapacityBuffer.ThreadSafe
public class TaggedCapacityBuffer {
    @interface ThreadSafe {}


    private static final Object REGISTRY_LOCK = new Object();
    private static long nextMessageId = 1L;
    private static long nextBufferSeq = 1L;

    private final long bufferSeq;
    private final int capacity;

    // All fields below are guarded by "this" monitor.
    private int used;
    private boolean closed;
    private Node head;
    private Node tail;

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        synchronized (REGISTRY_LOCK) {
            this.bufferSeq = nextBufferSeq++;
        }
    }

    /** Immutable detached message. */
    public static final class Message {
        private final long id;
        private final byte[] payload;
        private final String[] tags;

        private Message(long id, byte[] payload, String[] tags) {
            this.id = id;
            this.payload = payload;
            this.tags = tags;
        }

        public long getId() {
            return id;
        }

        public byte[] getPayload() {
            return payload.clone();
        }

        public String[] getTags() {
            return tags.clone();
        }
    }

    /** Immutable coherent view of the buffer. */
    public static final class Snapshot {
        private final Message[] messages;
        private final int occupancy;
        private final int capacity;
        private final boolean closed;

        private Snapshot(Message[] messages, int occupancy, int capacity, boolean closed) {
            this.messages = messages;
            this.occupancy = occupancy;
            this.capacity = capacity;
            this.closed = closed;
        }

        public Message[] getMessages() {
            return messages.clone();
        }

        public int getOccupancy() {
            return occupancy;
        }

        public int getCapacity() {
            return capacity;
        }

        public boolean isClosed() {
            return closed;
        }
    }

    private static final class Node {
        final Message msg;
        Node prev;
        Node next;

        Node(Message msg) {
            this.msg = msg;
        }
    }

    // ---------- validation helpers ----------

    private static byte[] copyPayload(byte[] payload, int capacity) {
        if (payload == null) {
            throw new IllegalArgumentException("payload must not be null");
        }
        if (payload.length == 0) {
            throw new IllegalArgumentException("payload must not be empty");
        }
        if (payload.length > capacity) {
            throw new IllegalArgumentException("payload exceeds buffer capacity");
        }
        return payload.clone();
    }

    private static String[] copyStrings(String[] values, String what) {
        if (values == null) {
            throw new IllegalArgumentException(what + " must not be null");
        }
        String[] copy = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            if (values[i] == null) {
                throw new IllegalArgumentException(what + " must not contain null");
            }
            copy[i] = values[i];
        }
        return copy;
    }

    private static boolean sharesAny(String[] msgTags, String[] evictionTags) {
        for (String a : msgTags) {
            for (String b : evictionTags) {
                if (a.equals(b)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasTag(String[] msgTags, String tag) {
        for (String t : msgTags) {
            if (t.equals(tag)) {
                return true;
            }
        }
        return false;
    }

    private static long allocateMessageId() {
        synchronized (REGISTRY_LOCK) {
            return nextMessageId++;
        }
    }

    // ---------- intrusive FIFO list helpers (monitor of this must be held) ----------

    private void appendLocked(Message msg) {
        Node node = new Node(msg);
        if (tail == null) {
            head = node;
            tail = node;
        } else {
            node.prev = tail;
            tail.next = node;
            tail = node;
        }
        used += msg.payload.length;
    }

    private void removeLocked(Node node) {
        if (node.prev != null) {
            node.prev.next = node.next;
        } else {
            head = node.next;
        }
        if (node.next != null) {
            node.next.prev = node.prev;
        } else {
            tail = node.prev;
        }
        node.prev = null;
        node.next = null;
        used -= node.msg.payload.length;
    }

    private Node findOldestLocked(String tag) {
        Node n = head;
        while (n != null) {
            if (hasTag(n.msg.tags, tag)) {
                return n;
            }
            n = n.next;
        }
        return null;
    }

    // ---------- public API ----------

    /**
     * Nonblocking insert. Evicts oldest messages sharing an eviction tag first,
     * then oldest remaining messages, until the new message fits.
     */
    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        byte[] p = copyPayload(payload, capacity);
        String[] t = copyStrings(tags, "tags");
        String[] ev = copyStrings(evictionTags, "evictionTags");
        long id = allocateMessageId();
        Message msg = new Message(id, p, t);

        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("buffer is closed");
            }
            int len = p.length;
            // Pass 1: evict oldest messages sharing an eviction tag.
            if (used + len > capacity) {
                Node n = head;
                while (n != null && used + len > capacity) {
                    Node next = n.next;
                    if (sharesAny(n.msg.tags, ev)) {
                        removeLocked(n);
                    }
                    n = next;
                }
            }
            // Pass 2: evict oldest remaining messages.
            Node n = head;
            while (n != null && used + len > capacity) {
                Node next = n.next;
                removeLocked(n);
                n = next;
            }
            appendLocked(msg);
            notifyAll();
        }
        return id;
    }

    /** Blocks interruptibly until capacity is available; never evicts. */
    public long putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        byte[] p = copyPayload(payload, capacity);
        String[] t = copyStrings(tags, "tags");
        long id = allocateMessageId();
        Message msg = new Message(id, p, t);

        synchronized (this) {
            while (!closed && used + p.length > capacity) {
                wait();
            }
            if (closed) {
                throw new IllegalStateException("buffer is closed");
            }
            appendLocked(msg);
            notifyAll();
        }
        return id;
    }

    /**
     * Waits interruptibly for the oldest message with the exact tag, removes it,
     * and returns it. Returns null if closed and no matching message remains.
     */
    public Message takeMatching(String tag) throws InterruptedException {
        if (tag == null) {
            throw new IllegalArgumentException("tag must not be null");
        }
        synchronized (this) {
            while (true) {
                Node n = findOldestLocked(tag);
                if (n != null) {
                    removeLocked(n);
                    notifyAll();
                    return n.msg;
                }
                if (closed) {
                    return null;
                }
                wait();
            }
        }
    }

    /**
     * Atomically moves this buffer's oldest matching message to destination.
     * Returns false without mutation if no match, either buffer closed, or
     * destination lacks capacity. Never evicts or waits.
     */
    public boolean moveTo(TaggedCapacityBuffer destination, String tag) {
        if (destination == null) {
            throw new IllegalArgumentException("destination must not be null");
        }
        if (tag == null) {
            throw new IllegalArgumentException("tag must not be null");
        }
        if (destination == this) {
            throw new IllegalArgumentException("destination must differ from source");
        }

        TaggedCapacityBuffer first = this.bufferSeq < destination.bufferSeq ? this : destination;
        TaggedCapacityBuffer second = first == this ? destination : this;

        synchronized (first) {
            synchronized (second) {
                if (closed || destination.closed) {
                    return false;
                }
                Node n = findOldestLocked(tag);
                if (n == null) {
                    return false;
                }
                int len = n.msg.payload.length;
                if (destination.used + len > destination.capacity) {
                    return false;
                }
                Message msg = n.msg;
                removeLocked(n);
                destination.appendLocked(msg);
                notifyAll();
                destination.notifyAll();
                return true;
            }
        }
    }

    /** Rejects future insertions and wakes all waiters; existing messages may drain. */
    public void close() {
        synchronized (this) {
            closed = true;
            notifyAll();
        }
    }

    /** Returns a coherent detached snapshot. */
    public Snapshot snapshot() {
        synchronized (this) {
            int count = 0;
            Node n = head;
            while (n != null) {
                count++;
                n = n.next;
            }
            Message[] msgs = new Message[count];
            int i = 0;
            n = head;
            while (n != null) {
                msgs[i++] = n.msg;
                n = n.next;
            }
            return new Snapshot(msgs, used, capacity, closed);
        }
    }
}

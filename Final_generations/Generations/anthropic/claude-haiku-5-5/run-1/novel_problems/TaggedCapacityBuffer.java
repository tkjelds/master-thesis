@TaggedCapacityBuffer.ThreadSafe
public class TaggedCapacityBuffer {
    @interface ThreadSafe {}


    private static final Object ID_LOCK = new Object();
    private static long nextMessageId = 1L;

    private static final Object SEQ_LOCK = new Object();
    private static long nextBufferSeq = 1L;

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

        private boolean hasTag(String tag) {
            for (String t : tags) {
                if (t.equals(tag)) {
                    return true;
                }
            }
            return false;
        }
    }

    public static final class Snapshot {
        private final Message[] messages;
        private final long occupancy;
        private final int capacity;
        private final boolean closed;

        private Snapshot(Message[] messages, long occupancy, int capacity, boolean closed) {
            this.messages = messages;
            this.occupancy = occupancy;
            this.capacity = capacity;
            this.closed = closed;
        }

        public Message[] getMessages() {
            return messages.clone();
        }

        public long getOccupancy() {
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
        final Message message;
        Node prev;
        Node next;

        Node(Message message) {
            this.message = message;
        }
    }

    private final int capacity;
    private final long seq;
    private Node head;
    private Node tail;
    private long occupancy;
    private boolean closed;

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        synchronized (SEQ_LOCK) {
            this.seq = nextBufferSeq++;
        }
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        byte[] p = copyPayload(payload);
        String[] t = copyTags(tags);
        String[] e = copyTags(evictionTags);
        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("buffer is closed");
            }
            int len = p.length;
            if (occupancy + len > capacity) {
                // Phase 1: evict oldest messages sharing an eviction tag.
                Node n = head;
                while (n != null && occupancy + len > capacity) {
                    Node next = n.next;
                    if (sharesAnyTag(n.message, e)) {
                        unlink(n);
                    }
                    n = next;
                }
                // Phase 2: evict remaining oldest messages.
                while (occupancy + len > capacity) {
                    unlink(head);
                }
            }
            Message m = new Message(nextId(), p, t);
            appendNode(m);
            notifyAll();
            return m.id;
        }
    }

    public long putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        byte[] p = copyPayload(payload);
        String[] t = copyTags(tags);
        synchronized (this) {
            while (true) {
                if (closed) {
                    throw new IllegalStateException("buffer is closed");
                }
                if (occupancy + p.length <= capacity) {
                    break;
                }
                wait();
            }
            Message m = new Message(nextId(), p, t);
            appendNode(m);
            notifyAll();
            return m.id;
        }
    }

    public Message takeMatching(String tag) throws InterruptedException {
        requireTag(tag);
        synchronized (this) {
            while (true) {
                Node n = findOldest(tag);
                if (n != null) {
                    unlink(n);
                    notifyAll();
                    return n.message;
                }
                if (closed) {
                    return null;
                }
                wait();
            }
        }
    }

    public boolean moveTo(TaggedCapacityBuffer destination, String tag) {
        if (destination == null) {
            throw new NullPointerException("destination is null");
        }
        requireTag(tag);
        if (destination == this) {
            throw new IllegalArgumentException("cannot move a buffer to itself");
        }
        TaggedCapacityBuffer first = this.seq < destination.seq ? this : destination;
        TaggedCapacityBuffer second = first == this ? destination : this;
        synchronized (first) {
            synchronized (second) {
                if (closed || destination.closed) {
                    return false;
                }
                Node n = findOldest(tag);
                if (n == null) {
                    return false;
                }
                int len = n.message.payload.length;
                if (destination.occupancy + len > destination.capacity) {
                    return false;
                }
                unlink(n);
                destination.appendNode(n.message);
                notifyAll();
                destination.notifyAll();
                return true;
            }
        }
    }

    public void close() {
        synchronized (this) {
            closed = true;
            notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (this) {
            int count = 0;
            for (Node n = head; n != null; n = n.next) {
                count++;
            }
            Message[] msgs = new Message[count];
            int i = 0;
            for (Node n = head; n != null; n = n.next) {
                msgs[i++] = n.message;
            }
            return new Snapshot(msgs, occupancy, capacity, closed);
        }
    }

    // ----- Helpers; caller must hold this buffer's monitor -----

    private void appendNode(Message m) {
        Node n = new Node(m);
        n.prev = tail;
        if (tail != null) {
            tail.next = n;
        } else {
            head = n;
        }
        tail = n;
        occupancy += m.payload.length;
    }

    private void unlink(Node n) {
        if (n.prev != null) {
            n.prev.next = n.next;
        } else {
            head = n.next;
        }
        if (n.next != null) {
            n.next.prev = n.prev;
        } else {
            tail = n.prev;
        }
        n.prev = null;
        n.next = null;
        occupancy -= n.message.payload.length;
    }

    private Node findOldest(String tag) {
        for (Node n = head; n != null; n = n.next) {
            if (n.message.hasTag(tag)) {
                return n;
            }
        }
        return null;
    }

    private static boolean sharesAnyTag(Message m, String[] evictionTags) {
        for (String e : evictionTags) {
            if (m.hasTag(e)) {
                return true;
            }
        }
        return false;
    }

    private static long nextId() {
        synchronized (ID_LOCK) {
            return nextMessageId++;
        }
    }

    private byte[] copyPayload(byte[] payload) {
        if (payload == null) {
            throw new NullPointerException("payload is null");
        }
        if (payload.length == 0) {
            throw new IllegalArgumentException("payload must not be empty");
        }
        if (payload.length > capacity) {
            throw new IllegalArgumentException("payload exceeds buffer capacity");
        }
        return payload.clone();
    }

    private static String[] copyTags(String[] tags) {
        if (tags == null) {
            throw new NullPointerException("tags array is null");
        }
        String[] copy = new String[tags.length];
        for (int i = 0; i < tags.length; i++) {
            if (tags[i] == null) {
                throw new NullPointerException("null tag element");
            }
            copy[i] = tags[i];
        }
        return copy;
    }

    private static void requireTag(String tag) {
        if (tag == null) {
            throw new NullPointerException("tag is null");
        }
    }
}

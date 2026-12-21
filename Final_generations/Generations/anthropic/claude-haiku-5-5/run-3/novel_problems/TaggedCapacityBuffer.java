@TaggedCapacityBuffer.ThreadSafe
public final class TaggedCapacityBuffer {
    @interface ThreadSafe {}


    private static final Object ID_LOCK = new Object();
    private static long nextBufferId = 1L;
    private static long nextMessageId = 1L;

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
        final Message message;
        Node prev;
        Node next;

        Node(Message message) {
            this.message = message;
        }
    }

    private final long bufferId;
    private final int capacity;
    private int used;
    private boolean closed;
    private Node head;
    private Node tail;

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        synchronized (ID_LOCK) {
            this.bufferId = nextBufferId++;
        }
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        checkPayload(payload);
        String[] msgTags = copyTags(tags);
        String[] evTags = copyTags(evictionTags);
        byte[] data = payload.clone();
        Message m = new Message(allocateMessageId(), data, msgTags);
        int len = data.length;

        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("buffer is closed");
            }
            while (used + len > capacity) {
                Node victim = findOldestMatching(evTags);
                if (victim == null) {
                    victim = head; // non-null: used > 0 whenever message does not fit
                }
                unlink(victim);
                used -= victim.message.payload.length;
            }
            appendNode(new Node(m));
            used += len;
            notifyAll();
        }
        return m.id;
    }

    public long putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        checkPayload(payload);
        String[] msgTags = copyTags(tags);
        byte[] data = payload.clone();
        Message m = new Message(allocateMessageId(), data, msgTags);
        int len = data.length;

        synchronized (this) {
            while (true) {
                if (closed) {
                    throw new IllegalStateException("buffer is closed");
                }
                if (used + len <= capacity) {
                    break;
                }
                wait();
            }
            appendNode(new Node(m));
            used += len;
            notifyAll();
        }
        return m.id;
    }

    public Message takeMatching(String tag) throws InterruptedException {
        if (tag == null) {
            throw new NullPointerException("tag");
        }
        synchronized (this) {
            while (true) {
                Node n = findOldestWithTag(tag);
                if (n != null) {
                    unlink(n);
                    used -= n.message.payload.length;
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
            throw new NullPointerException("destination");
        }
        if (destination == this) {
            throw new IllegalArgumentException("destination must differ from source");
        }
        if (tag == null) {
            throw new NullPointerException("tag");
        }

        TaggedCapacityBuffer first = this;
        TaggedCapacityBuffer second = destination;
        if (first.bufferId > second.bufferId) {
            first = destination;
            second = this;
        }

        synchronized (first) {
            synchronized (second) {
                if (closed || destination.closed) {
                    return false;
                }
                Node n = findOldestWithTag(tag);
                if (n == null) {
                    return false;
                }
                int len = n.message.payload.length;
                if (destination.used + len > destination.capacity) {
                    return false;
                }
                unlink(n);
                used -= len;
                destination.appendNode(new Node(n.message));
                destination.used += len;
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
            Message[] arr = new Message[count];
            int i = 0;
            for (Node n = head; n != null; n = n.next) {
                arr[i++] = n.message;
            }
            return new Snapshot(arr, used, capacity, closed);
        }
    }

    // ---- helpers (callers hold the relevant monitor) ----

    private void checkPayload(byte[] payload) {
        if (payload == null) {
            throw new NullPointerException("payload");
        }
        if (payload.length == 0) {
            throw new IllegalArgumentException("payload must not be empty");
        }
        if (payload.length > capacity) {
            throw new IllegalArgumentException("payload exceeds buffer capacity");
        }
    }

    private static String[] copyTags(String[] tags) {
        if (tags == null) {
            throw new NullPointerException("tags");
        }
        String[] copy = new String[tags.length];
        for (int i = 0; i < tags.length; i++) {
            if (tags[i] == null) {
                throw new NullPointerException("tag element");
            }
            copy[i] = tags[i];
        }
        return copy;
    }

    private static long allocateMessageId() {
        synchronized (ID_LOCK) {
            return nextMessageId++;
        }
    }

    private static boolean hasAnyTag(String[] tags, String[] wanted) {
        for (String w : wanted) {
            for (String t : tags) {
                if (t.equals(w)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasTag(String[] tags, String wanted) {
        for (String t : tags) {
            if (t.equals(wanted)) {
                return true;
            }
        }
        return false;
    }

    private Node findOldestMatching(String[] evTags) {
        if (evTags.length == 0) {
            return null;
        }
        for (Node n = head; n != null; n = n.next) {
            if (hasAnyTag(n.message.tags, evTags)) {
                return n;
            }
        }
        return null;
    }

    private Node findOldestWithTag(String tag) {
        for (Node n = head; n != null; n = n.next) {
            if (hasTag(n.message.tags, tag)) {
                return n;
            }
        }
        return null;
    }

    private void appendNode(Node n) {
        n.prev = tail;
        n.next = null;
        if (tail != null) {
            tail.next = n;
        } else {
            head = n;
        }
        tail = n;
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
    }
}

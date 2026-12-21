@TaggedCapacityBuffer.ThreadSafe
public final class TaggedCapacityBuffer {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static long nextMessageId = 1L;
    private static long nextBufferOrder = 1L;
    private static boolean messageIdsExhausted;
    private static boolean bufferOrdersExhausted;

    private final int capacity;
    private final long lockOrder;
    private Node head;
    private Node tail;
    private int occupancy;
    private boolean closed;

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.lockOrder = allocateBufferOrder();
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        validatePayload(payload);
        validateTags(tags, "tags");
        validateTags(evictionTags, "evictionTags");

        byte[] payloadCopy = copy(payload);
        String[] tagsCopy = copy(tags);
        String[] evictionTagsCopy = copy(evictionTags);

        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("buffer is closed");
            }
            if (payloadCopy.length > capacity) {
                throw new IllegalArgumentException("payload exceeds capacity");
            }

            long id = allocateMessageId();
            while (payloadCopy.length > capacity - occupancy) {
                Node candidate = findOldestWithAnyTag(evictionTagsCopy);
                if (candidate == null) {
                    candidate = head;
                }
                remove(candidate);
            }

            append(new Node(new Message(id, payloadCopy, tagsCopy)));
            notifyAll();
            return id;
        }
    }

    public long putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        validatePayload(payload);
        validateTags(tags, "tags");

        byte[] payloadCopy = copy(payload);
        String[] tagsCopy = copy(tags);

        synchronized (this) {
            if (payloadCopy.length > capacity) {
                throw new IllegalArgumentException("payload exceeds capacity");
            }
            while (!closed && payloadCopy.length > capacity - occupancy) {
                wait();
            }
            if (closed) {
                throw new IllegalStateException("buffer is closed");
            }

            long id = allocateMessageId();
            append(new Node(new Message(id, payloadCopy, tagsCopy)));
            notifyAll();
            return id;
        }
    }

    public Message takeMatching(String tag) throws InterruptedException {
        if (tag == null) {
            throw new NullPointerException("tag");
        }

        synchronized (this) {
            while (true) {
                Node matching = findOldestWithTag(tag);
                if (matching != null) {
                    remove(matching);
                    notifyAll();
                    return new Message(matching.message);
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
        if (tag == null) {
            throw new NullPointerException("tag");
        }
        if (destination == this) {
            throw new IllegalArgumentException("destination must be a different buffer");
        }

        TaggedCapacityBuffer first = lockOrder < destination.lockOrder ? this : destination;
        TaggedCapacityBuffer second = first == this ? destination : this;

        synchronized (first) {
            synchronized (second) {
                if (closed || destination.closed) {
                    return false;
                }

                Node matching = findOldestWithTag(tag);
                if (matching == null || matching.message.payload.length > destination.capacity - destination.occupancy) {
                    return false;
                }

                remove(matching);
                destination.append(new Node(matching.message));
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
            Message[] messages = new Message[countMessages()];
            int index = 0;
            for (Node node = head; node != null; node = node.next) {
                messages[index++] = new Message(node.message);
            }
            return new Snapshot(messages, occupancy, capacity, closed);
        }
    }

    private static long allocateMessageId() {
        synchronized (ID_LOCK) {
            if (messageIdsExhausted) {
                throw new IllegalStateException("message ID space exhausted");
            }
            long id = nextMessageId;
            if (id == Long.MAX_VALUE) {
                messageIdsExhausted = true;
            } else {
                nextMessageId++;
            }
            return id;
        }
    }

    private static long allocateBufferOrder() {
        synchronized (ID_LOCK) {
            if (bufferOrdersExhausted) {
                throw new IllegalStateException("buffer order space exhausted");
            }
            long order = nextBufferOrder;
            if (order == Long.MAX_VALUE) {
                bufferOrdersExhausted = true;
            } else {
                nextBufferOrder++;
            }
            return order;
        }
    }

    private static void validatePayload(byte[] payload) {
        if (payload == null) {
            throw new NullPointerException("payload");
        }
        if (payload.length == 0) {
            throw new IllegalArgumentException("payload must not be empty");
        }
    }

    private static void validateTags(String[] tags, String name) {
        if (tags == null) {
            throw new NullPointerException(name);
        }
        for (String tag : tags) {
            if (tag == null) {
                throw new NullPointerException(name + " contains null");
            }
        }
    }

    private static byte[] copy(byte[] source) {
        byte[] result = new byte[source.length];
        System.arraycopy(source, 0, result, 0, source.length);
        return result;
    }

    private static String[] copy(String[] source) {
        String[] result = new String[source.length];
        System.arraycopy(source, 0, result, 0, source.length);
        return result;
    }

    private Node findOldestWithTag(String tag) {
        for (Node node = head; node != null; node = node.next) {
            if (node.message.hasTag(tag)) {
                return node;
            }
        }
        return null;
    }

    private Node findOldestWithAnyTag(String[] tags) {
        for (Node node = head; node != null; node = node.next) {
            for (String tag : tags) {
                if (node.message.hasTag(tag)) {
                    return node;
                }
            }
        }
        return null;
    }

    private void append(Node node) {
        if (tail == null) {
            head = tail = node;
        } else {
            tail.next = node;
            node.previous = tail;
            tail = node;
        }
        occupancy += node.message.payload.length;
    }

    private void remove(Node node) {
        if (node.previous == null) {
            head = node.next;
        } else {
            node.previous.next = node.next;
        }
        if (node.next == null) {
            tail = node.previous;
        } else {
            node.next.previous = node.previous;
        }
        occupancy -= node.message.payload.length;
        node.previous = null;
        node.next = null;
    }

    private int countMessages() {
        int count = 0;
        for (Node node = head; node != null; node = node.next) {
            count++;
        }
        return count;
    }

    private static final class Node {
        private final Message message;
        private Node previous;
        private Node next;

        private Node(Message message) {
            this.message = message;
        }
    }

    public static final class Message {
        private final long id;
        private final byte[] payload;
        private final String[] tags;

        private Message(long id, byte[] payload, String[] tags) {
            this.id = id;
            this.payload = copy(payload);
            this.tags = copy(tags);
        }

        private Message(Message source) {
            this(source.id, source.payload, source.tags);
        }

        public long getId() {
            return id;
        }

        public byte[] getPayload() {
            return copy(payload);
        }

        public String[] getTags() {
            return copy(tags);
        }

        private boolean hasTag(String tag) {
            for (String existing : tags) {
                if (existing.equals(tag)) {
                    return true;
                }
            }
            return false;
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
            Message[] result = new Message[messages.length];
            for (int i = 0; i < messages.length; i++) {
                result[i] = new Message(messages[i]);
            }
            return result;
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
}

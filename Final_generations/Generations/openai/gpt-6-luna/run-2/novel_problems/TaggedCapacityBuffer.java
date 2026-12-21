@TaggedCapacityBuffer.ThreadSafe
public final class TaggedCapacityBuffer {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static long nextMessageId = 1;
    private static boolean messageIdsExhausted;
    private static long nextBufferOrder = 1;
    private static boolean bufferOrdersExhausted;

    private final long capacity;
    private final long lockOrder;
    private Node head;
    private Node tail;
    private long occupancy;
    private boolean closed;

    private static final class Node {
        final Message message;
        Node previous;
        Node next;

        Node(Message message) {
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

        public long getId() {
            return id;
        }

        public byte[] getPayload() {
            return copy(payload);
        }

        public String[] getTags() {
            return copy(tags);
        }
    }

    public static final class Snapshot {
        private final Message[] messages;
        private final long occupancy;
        private final long capacity;
        private final boolean closed;

        private Snapshot(Message[] messages, long occupancy, long capacity, boolean closed) {
            this.messages = copy(messages);
            this.occupancy = occupancy;
            this.capacity = capacity;
            this.closed = closed;
        }

        public Message[] getMessages() {
            return copy(messages);
        }

        public long getOccupancy() {
            return occupancy;
        }

        public long getCapacity() {
            return capacity;
        }

        public boolean isClosed() {
            return closed;
        }
    }

    public TaggedCapacityBuffer(int capacity) {
        this((long) capacity);
    }

    public TaggedCapacityBuffer(long capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        synchronized (ID_LOCK) {
            if (bufferOrdersExhausted) {
                throw new IllegalStateException("buffer lock-order identifiers exhausted");
            }
            lockOrder = nextBufferOrder;
            if (nextBufferOrder == Long.MAX_VALUE) {
                bufferOrdersExhausted = true;
            } else {
                nextBufferOrder++;
            }
        }
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        validatePayload(payload);
        byte[] payloadCopy = copy(payload);
        String[] tagsCopy = copyAndValidateTags(tags, "tags");
        String[] evictionTagsCopy = copyAndValidateTags(evictionTags, "evictionTags");

        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("buffer is closed");
            }
            long id = allocateMessageId();
            while (occupancy + payloadCopy.length > capacity) {
                Node candidate = oldestMatchingEvictionTag(evictionTagsCopy);
                if (candidate == null) {
                    candidate = head;
                }
                remove(candidate);
            }
            append(new Message(id, payloadCopy, tagsCopy));
            notifyAll();
            return id;
        }
    }

    public long putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        validatePayload(payload);
        byte[] payloadCopy = copy(payload);
        String[] tagsCopy = copyAndValidateTags(tags, "tags");

        synchronized (this) {
            while (!closed && occupancy + payloadCopy.length > capacity) {
                wait();
            }
            if (closed) {
                throw new IllegalStateException("buffer is closed");
            }
            long id = allocateMessageId();
            append(new Message(id, payloadCopy, tagsCopy));
            notifyAll();
            return id;
        }
    }

    public Message takeMatching(String tag) throws InterruptedException {
        if (tag == null) {
            throw new IllegalArgumentException("tag must not be null");
        }
        synchronized (this) {
            while (true) {
                Node match = oldestMatchingTag(tag);
                if (match != null) {
                    Message result = match.message;
                    remove(match);
                    notifyAll();
                    return result;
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
            throw new IllegalArgumentException("destination must not be null");
        }
        if (destination == this) {
            throw new IllegalArgumentException("destination must not be this buffer");
        }
        if (tag == null) {
            throw new IllegalArgumentException("tag must not be null");
        }

        if (lockOrder < destination.lockOrder) {
            synchronized (this) {
                synchronized (destination) {
                    return moveLocked(destination, tag);
                }
            }
        } else {
            synchronized (destination) {
                synchronized (this) {
                    return moveLocked(destination, tag);
                }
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
            for (Node node = head; node != null; node = node.next) {
                count++;
            }
            Message[] messages = new Message[count];
            int index = 0;
            for (Node node = head; node != null; node = node.next) {
                Message message = node.message;
                messages[index++] = new Message(message.id, message.payload, message.tags);
            }
            return new Snapshot(messages, occupancy, capacity, closed);
        }
    }

    private boolean moveLocked(TaggedCapacityBuffer destination, String tag) {
        if (closed || destination.closed) {
            return false;
        }
        Node match = oldestMatchingTag(tag);
        if (match == null) {
            return false;
        }
        int length = match.message.payload.length;
        if (destination.occupancy + length > destination.capacity) {
            return false;
        }

        remove(match);
        destination.append(match.message);
        notifyAll();
        destination.notifyAll();
        return true;
    }

    private Node oldestMatchingTag(String tag) {
        for (Node node = head; node != null; node = node.next) {
            if (hasTag(node.message.tags, tag)) {
                return node;
            }
        }
        return null;
    }

    private Node oldestMatchingEvictionTag(String[] evictionTags) {
        if (evictionTags.length == 0) {
            return null;
        }
        for (Node node = head; node != null; node = node.next) {
            if (hasAnyTag(node.message.tags, evictionTags)) {
                return node;
            }
        }
        return null;
    }

    private void append(Message message) {
        Node node = new Node(message);
        if (tail == null) {
            head = tail = node;
        } else {
            node.previous = tail;
            tail.next = node;
            tail = node;
        }
        occupancy += message.payload.length;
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

    private static long allocateMessageId() {
        synchronized (ID_LOCK) {
            if (messageIdsExhausted) {
                throw new IllegalStateException("message identifiers exhausted");
            }
            long id = nextMessageId;
            if (nextMessageId == Long.MAX_VALUE) {
                messageIdsExhausted = true;
            } else {
                nextMessageId++;
            }
            return id;
        }
    }

    private void validatePayload(byte[] payload) {
        if (payload == null) {
            throw new IllegalArgumentException("payload must not be null");
        }
        if (payload.length == 0) {
            throw new IllegalArgumentException("payload must not be empty");
        }
        if ((long) payload.length > capacity) {
            throw new IllegalArgumentException("payload exceeds buffer capacity");
        }
    }

    private static boolean hasTag(String[] tags, String sought) {
        for (String tag : tags) {
            if (tag.equals(sought)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAnyTag(String[] tags, String[] sought) {
        for (String tag : tags) {
            for (String candidate : sought) {
                if (tag.equals(candidate)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String[] copyAndValidateTags(String[] tags, String name) {
        if (tags == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        String[] result = copy(tags);
        for (String tag : result) {
            if (tag == null) {
                throw new IllegalArgumentException(name + " must not contain null elements");
            }
        }
        return result;
    }

    private static byte[] copy(byte[] source) {
        byte[] result = new byte[source.length];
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

    private static Message[] copy(Message[] source) {
        Message[] result = new Message[source.length];
        for (int i = 0; i < source.length; i++) {
            Message message = source[i];
            result[i] = new Message(message.id, message.payload, message.tags);
        }
        return result;
    }
}

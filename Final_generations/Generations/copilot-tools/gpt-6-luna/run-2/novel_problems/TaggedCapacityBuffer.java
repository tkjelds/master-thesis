@TaggedCapacityBuffer.ThreadSafe
public final class TaggedCapacityBuffer {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static long nextMessageId = 1;
    private static boolean messageIdsExhausted;
    private static long nextBufferOrder = 1;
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
        synchronized (ID_LOCK) {
            if (bufferOrdersExhausted) {
                throw new IllegalStateException("buffer lock order space exhausted");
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
        byte[] payloadCopy = copyPayload(payload, capacity);
        String[] tagsCopy = copyTags(tags, "tags");
        String[] evictionTagsCopy = copyTags(evictionTags, "evictionTags");

        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("buffer is closed");
            }
            long id = allocateMessageId();
            Message message = new Message(id, payloadCopy, tagsCopy);
            while (occupancy > capacity - payloadCopy.length) {
                Node candidate = findOldestMatching(evictionTagsCopy);
                if (candidate == null) {
                    candidate = head;
                }
                removeNode(candidate);
            }
            append(new Node(message));
            occupancy += payloadCopy.length;
            notifyAll();
            return id;
        }
    }

    public long putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        byte[] payloadCopy = copyPayload(payload, capacity);
        String[] tagsCopy = copyTags(tags, "tags");

        synchronized (this) {
            while (!closed && occupancy > capacity - payloadCopy.length) {
                wait();
            }
            if (closed) {
                throw new IllegalStateException("buffer is closed");
            }
            long id = allocateMessageId();
            Message message = new Message(id, payloadCopy, tagsCopy);
            append(new Node(message));
            occupancy += payloadCopy.length;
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
                Node match = findOldestMatchingTag(tag);
                if (match != null) {
                    Message result = match.message.detachedCopy();
                    removeNode(match);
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
            throw new NullPointerException("destination");
        }
        if (tag == null) {
            throw new NullPointerException("tag");
        }
        if (destination == this) {
            throw new IllegalArgumentException("destination must be a different buffer");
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
            if (!closed) {
                closed = true;
                notifyAll();
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (this) {
            Message[] messages = new Message[countNodes()];
            int index = 0;
            for (Node node = head; node != null; node = node.next) {
                messages[index++] = node.message.detachedCopy();
            }
            return new Snapshot(messages, occupancy, capacity, closed);
        }
    }

    private boolean moveLocked(TaggedCapacityBuffer destination, String tag) {
        if (closed || destination.closed) {
            return false;
        }
        Node match = findOldestMatchingTag(tag);
        if (match == null) {
            return false;
        }
        int length = match.message.payload.length;
        if (destination.occupancy > destination.capacity - length) {
            return false;
        }

        unlink(match);
        occupancy -= length;
        destination.append(match);
        destination.occupancy += length;
        notifyAll();
        destination.notifyAll();
        return true;
    }

    private Node findOldestMatchingTag(String tag) {
        for (Node node = head; node != null; node = node.next) {
            if (node.message.hasTag(tag)) {
                return node;
            }
        }
        return null;
    }

    private Node findOldestMatching(String[] tags) {
        for (Node node = head; node != null; node = node.next) {
            if (node.message.hasAnyTag(tags)) {
                return node;
            }
        }
        return null;
    }

    private void append(Node node) {
        node.previous = tail;
        node.next = null;
        if (tail == null) {
            head = node;
        } else {
            tail.next = node;
        }
        tail = node;
    }

    private void removeNode(Node node) {
        unlink(node);
        occupancy -= node.message.payload.length;
    }

    private void unlink(Node node) {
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
        node.previous = null;
        node.next = null;
    }

    private int countNodes() {
        int count = 0;
        for (Node node = head; node != null; node = node.next) {
            count++;
        }
        return count;
    }

    private static long allocateMessageId() {
        synchronized (ID_LOCK) {
            if (messageIdsExhausted) {
                throw new IllegalStateException("message ID space exhausted");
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

    private static byte[] copyPayload(byte[] payload, int capacity) {
        if (payload == null) {
            throw new NullPointerException("payload");
        }
        if (payload.length == 0) {
            throw new IllegalArgumentException("payload must not be empty");
        }
        if (payload.length > capacity) {
            throw new IllegalArgumentException("payload exceeds capacity");
        }
        return payload.clone();
    }

    private static String[] copyTags(String[] tags, String name) {
        if (tags == null) {
            throw new NullPointerException(name);
        }
        String[] copy = tags.clone();
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] == null) {
                throw new NullPointerException(name + "[" + i + "]");
            }
        }
        return copy;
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
            this.payload = payload;
            this.tags = tags;
        }

        public long id() {
            return id;
        }

        public byte[] payload() {
            return payload.clone();
        }

        public String[] tags() {
            return tags.clone();
        }

        private boolean hasTag(String tag) {
            for (String messageTag : tags) {
                if (messageTag.equals(tag)) {
                    return true;
                }
            }
            return false;
        }

        private boolean hasAnyTag(String[] candidates) {
            for (String messageTag : tags) {
                for (String candidate : candidates) {
                    if (messageTag.equals(candidate)) {
                        return true;
                    }
                }
            }
            return false;
        }

        private Message detachedCopy() {
            return new Message(id, payload.clone(), tags.clone());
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

        public Message[] messages() {
            Message[] copy = new Message[messages.length];
            for (int i = 0; i < messages.length; i++) {
                copy[i] = messages[i].detachedCopy();
            }
            return copy;
        }

        public int occupancy() {
            return occupancy;
        }

        public int capacity() {
            return capacity;
        }

        public boolean closed() {
            return closed;
        }
    }
}

@TaggedCapacityBuffer.ThreadSafe
public class TaggedCapacityBuffer {
    @interface ThreadSafe {}

    public static final class Message {
        public final long id;
        public final byte[] payload;
        public final String[] tags;

        private Message(long id, byte[] payload, String[] tags) {
            this.id = id;
            this.payload = copyBytes(payload);
            this.tags = copyStrings(tags);
        }
    }

    public static final class Snapshot {
        public final Message[] messages;
        public final int occupancy;
        public final int capacity;
        public final boolean closed;

        private Snapshot(Message[] messages, int occupancy, int capacity, boolean closed) {
            this.messages = messages;
            this.occupancy = occupancy;
            this.capacity = capacity;
            this.closed = closed;
        }
    }

    private static final class Node {
        final long id;
        final byte[] payload;
        final String[] tags;
        Node next;

        Node(long id, byte[] payload, String[] tags) {
            this.id = id;
            this.payload = payload;
            this.tags = tags;
        }
    }

    private static final Object ID_LOCK = new Object();
    private static long lastMessageId;

    private static final Object ORDER_LOCK = new Object();
    private static long lastBufferOrder;

    private final Object lock = new Object();
    private final long bufferOrder;
    private final int capacity;

    private Node head;
    private Node tail;
    private int occupancy;
    private int messageCount;
    private boolean closed;

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = capacity;
        this.bufferOrder = allocateBufferOrder();
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        byte[] payloadCopy = validateAndCopyPayload(payload);
        String[] tagsCopy = validateAndCopyTags(tags);
        String[] evictionTagsCopy = validateAndCopyTags(evictionTags);

        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("Buffer is closed");
            }

            Node inserted = new Node(allocateMessageId(), payloadCopy, tagsCopy);
            int maximumExisting = capacity - payloadCopy.length;

            Node previous = null;
            Node current = head;
            while (occupancy > maximumExisting && current != null) {
                Node next = current.next;
                if (sharesAnyTag(current.tags, evictionTagsCopy)) {
                    unlink(previous, current);
                } else {
                    previous = current;
                }
                current = next;
            }

            while (occupancy > maximumExisting) {
                unlink(null, head);
            }

            append(inserted);
            lock.notifyAll();
            return inserted.id;
        }
    }

    public long putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        byte[] payloadCopy = validateAndCopyPayload(payload);
        String[] tagsCopy = validateAndCopyTags(tags);

        synchronized (lock) {
            int maximumExisting = capacity - payloadCopy.length;
            while (!closed && occupancy > maximumExisting) {
                lock.wait();
            }
            if (closed) {
                throw new IllegalStateException("Buffer is closed");
            }

            Node inserted = new Node(allocateMessageId(), payloadCopy, tagsCopy);
            append(inserted);
            lock.notifyAll();
            return inserted.id;
        }
    }

    public Message takeMatching(String tag) throws InterruptedException {
        requireTag(tag);

        synchronized (lock) {
            while (true) {
                Node previous = null;
                Node current = head;
                while (current != null && !hasTag(current.tags, tag)) {
                    previous = current;
                    current = current.next;
                }

                if (current != null) {
                    Message result = detachedMessage(current);
                    unlink(previous, current);
                    lock.notifyAll();
                    return result;
                }

                if (closed) {
                    return null;
                }
                lock.wait();
            }
        }
    }

    public boolean moveTo(TaggedCapacityBuffer destination, String tag) {
        if (destination == null) {
            throw new NullPointerException("Destination is null");
        }
        if (destination == this) {
            throw new IllegalArgumentException("Destination must differ from source");
        }
        requireTag(tag);

        TaggedCapacityBuffer first =
                bufferOrder < destination.bufferOrder ? this : destination;
        TaggedCapacityBuffer second = first == this ? destination : this;

        synchronized (first.lock) {
            synchronized (second.lock) {
                if (closed || destination.closed) {
                    return false;
                }

                Node previous = null;
                Node current = head;
                while (current != null && !hasTag(current.tags, tag)) {
                    previous = current;
                    current = current.next;
                }

                if (current == null
                        || destination.occupancy > destination.capacity - current.payload.length) {
                    return false;
                }

                unlink(previous, current);
                destination.append(current);
                lock.notifyAll();
                destination.lock.notifyAll();
                return true;
            }
        }
    }

    public void close() {
        synchronized (lock) {
            closed = true;
            lock.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            Message[] messages = new Message[messageCount];
            Node current = head;
            int index = 0;
            while (current != null) {
                messages[index++] = detachedMessage(current);
                current = current.next;
            }
            return new Snapshot(messages, occupancy, capacity, closed);
        }
    }

    private static long allocateMessageId() {
        synchronized (ID_LOCK) {
            if (lastMessageId == Long.MAX_VALUE) {
                throw new IllegalStateException("Message IDs exhausted");
            }
            return ++lastMessageId;
        }
    }

    private static long allocateBufferOrder() {
        synchronized (ORDER_LOCK) {
            if (lastBufferOrder == Long.MAX_VALUE) {
                throw new IllegalStateException("Buffer order numbers exhausted");
            }
            return ++lastBufferOrder;
        }
    }

    private byte[] validateAndCopyPayload(byte[] payload) {
        if (payload == null) {
            throw new NullPointerException("Payload is null");
        }
        if (payload.length == 0 || payload.length > capacity) {
            throw new IllegalArgumentException("Invalid payload length");
        }
        return copyBytes(payload);
    }

    private static String[] validateAndCopyTags(String[] tags) {
        if (tags == null) {
            throw new NullPointerException("Tags are null");
        }
        String[] copy = new String[tags.length];
        for (int i = 0; i < tags.length; i++) {
            requireTag(tags[i]);
            copy[i] = tags[i];
        }
        return copy;
    }

    private static void requireTag(String tag) {
        if (tag == null) {
            throw new NullPointerException("Tag is null");
        }
    }

    private static byte[] copyBytes(byte[] source) {
        byte[] copy = new byte[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static String[] copyStrings(String[] source) {
        String[] copy = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static boolean hasTag(String[] tags, String tag) {
        for (int i = 0; i < tags.length; i++) {
            if (tags[i].equals(tag)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sharesAnyTag(String[] tags, String[] otherTags) {
        for (int i = 0; i < otherTags.length; i++) {
            if (hasTag(tags, otherTags[i])) {
                return true;
            }
        }
        return false;
    }

    private static Message detachedMessage(Node node) {
        return new Message(node.id, node.payload, node.tags);
    }

    // Caller holds this buffer's lock.
    private void append(Node node) {
        node.next = null;
        if (tail == null) {
            head = node;
        } else {
            tail.next = node;
        }
        tail = node;
        occupancy += node.payload.length;
        messageCount++;
    }

    // Caller holds this buffer's lock, and node follows previous.
    private void unlink(Node previous, Node node) {
        if (previous == null) {
            head = node.next;
        } else {
            previous.next = node.next;
        }
        if (tail == node) {
            tail = previous;
        }
        node.next = null;
        occupancy -= node.payload.length;
        messageCount--;
    }
}

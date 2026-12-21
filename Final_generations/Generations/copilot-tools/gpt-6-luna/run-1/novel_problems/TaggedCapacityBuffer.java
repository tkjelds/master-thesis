@TaggedCapacityBuffer.ThreadSafe
public final class TaggedCapacityBuffer {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static long nextMessageId = 1;
    private static long nextBufferOrder = 1;

    private final int capacity;
    private final long bufferOrder;
    private Node head;
    private Node tail;
    private int occupancy;
    private boolean closed;

    public static final class Message {
        public final long id;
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
            return copyPayloadArray(payload);
        }

        public String[] getTags() {
            return copyTagsArray(tags);
        }

        private Message detachedCopy() {
            return new Message(id, copyPayloadArray(payload), copyTagsArray(tags));
        }
    }

    public static final class Snapshot {
        public final Message[] messages;
        public final int occupancy;
        public final int capacity;
        public final boolean closed;

        private Snapshot(Message[] messages, int occupancy, int capacity, boolean closed) {
            this.messages = copyMessageArray(messages);
            this.occupancy = occupancy;
            this.capacity = capacity;
            this.closed = closed;
        }

        public Message[] getMessages() {
            return copyMessageArray(messages);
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
        private final Message message;
        private Node next;

        private Node(Message message) {
            this.message = message;
        }
    }

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.bufferOrder = allocateBufferOrder();
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        byte[] payloadCopy = validatedPayloadCopy(payload, capacity);
        String[] tagsCopy = validatedTagsCopy(tags);
        String[] evictionTagsCopy = validatedTagsCopy(evictionTags);

        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("buffer is closed");
            }

            Message message = new Message(allocateMessageId(), payloadCopy, tagsCopy);
            evictFor(payloadCopy.length, evictionTagsCopy);
            append(message);
            notifyAll();
            return message.id;
        }
    }

    public long putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        byte[] payloadCopy = validatedPayloadCopy(payload, capacity);
        String[] tagsCopy = validatedTagsCopy(tags);

        synchronized (this) {
            while (true) {
                if (closed) {
                    throw new IllegalStateException("buffer is closed");
                }
                if (payloadCopy.length <= capacity - occupancy) {
                    break;
                }
                wait();
            }

            Message message = new Message(allocateMessageId(), payloadCopy, tagsCopy);
            append(message);
            notifyAll();
            return message.id;
        }
    }

    public Message takeMatching(String tag) throws InterruptedException {
        if (tag == null) {
            throw new NullPointerException("tag");
        }

        synchronized (this) {
            while (true) {
                Node previous = null;
                Node current = head;
                while (current != null) {
                    if (hasTag(current.message, tag)) {
                        Message result = current.message.detachedCopy();
                        unlink(previous, current);
                        notifyAll();
                        return result;
                    }
                    previous = current;
                    current = current.next;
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

        TaggedCapacityBuffer first = bufferOrder < destination.bufferOrder ? this : destination;
        TaggedCapacityBuffer second = first == this ? destination : this;

        synchronized (first) {
            synchronized (second) {
                if (closed || destination.closed) {
                    return false;
                }

                Node previous = null;
                Node current = head;
                while (current != null && !hasTag(current.message, tag)) {
                    previous = current;
                    current = current.next;
                }
                if (current == null) {
                    return false;
                }

                int length = current.message.payload.length;
                if (length > destination.capacity - destination.occupancy) {
                    return false;
                }

                Message moved = current.message.detachedCopy();
                unlink(previous, current);
                destination.append(moved);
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
            for (Node current = head; current != null; current = current.next) {
                count++;
            }

            Message[] messages = new Message[count];
            int index = 0;
            for (Node current = head; current != null; current = current.next) {
                messages[index++] = current.message.detachedCopy();
            }
            return new Snapshot(messages, occupancy, capacity, closed);
        }
    }

    private void evictFor(int incomingLength, String[] evictionTags) {
        Node previous = null;
        Node current = head;

        while (current != null && incomingLength > capacity - occupancy) {
            Node next = current.next;
            if (hasAnyTag(current.message, evictionTags)) {
                unlink(previous, current);
            } else {
                previous = current;
            }
            current = next;
        }

        previous = null;
        current = head;
        while (current != null && incomingLength > capacity - occupancy) {
            Node next = current.next;
            unlink(previous, current);
            current = next;
        }
    }

    private void append(Message message) {
        Node node = new Node(message);
        if (tail == null) {
            head = node;
        } else {
            tail.next = node;
        }
        tail = node;
        occupancy += message.payload.length;
    }

    private void unlink(Node previous, Node current) {
        if (previous == null) {
            head = current.next;
        } else {
            previous.next = current.next;
        }
        if (tail == current) {
            tail = previous;
        }
        occupancy -= current.message.payload.length;
    }

    private static boolean hasTag(Message message, String tag) {
        for (String messageTag : message.tags) {
            if (messageTag.equals(tag)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAnyTag(Message message, String[] tags) {
        for (String tag : tags) {
            if (hasTag(message, tag)) {
                return true;
            }
        }
        return false;
    }

    private static byte[] validatedPayloadCopy(byte[] payload, int capacity) {
        if (payload == null) {
            throw new NullPointerException("payload");
        }
        if (payload.length == 0) {
            throw new IllegalArgumentException("payload must not be empty");
        }
        if (payload.length > capacity) {
            throw new IllegalArgumentException("payload exceeds capacity");
        }
        return copyPayloadArray(payload);
    }

    private static String[] validatedTagsCopy(String[] tags) {
        if (tags == null) {
            throw new NullPointerException("tags");
        }
        String[] copy = copyTagsArray(tags);
        for (String tag : copy) {
            if (tag == null) {
                throw new NullPointerException("tag element");
            }
        }
        return copy;
    }

    private static byte[] copyPayloadArray(byte[] source) {
        byte[] copy = new byte[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static String[] copyTagsArray(String[] source) {
        String[] copy = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static Message[] copyMessageArray(Message[] source) {
        Message[] copy = new Message[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static long allocateMessageId() {
        synchronized (ID_LOCK) {
            if (nextMessageId <= 0) {
                throw new IllegalStateException("message ID space exhausted");
            }
            return nextMessageId++;
        }
    }

    private static long allocateBufferOrder() {
        synchronized (ID_LOCK) {
            if (nextBufferOrder <= 0) {
                throw new IllegalStateException("buffer order space exhausted");
            }
            return nextBufferOrder++;
        }
    }
}

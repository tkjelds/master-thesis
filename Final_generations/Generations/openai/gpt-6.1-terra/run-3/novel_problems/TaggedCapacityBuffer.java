@TaggedCapacityBuffer.ThreadSafe
public final class TaggedCapacityBuffer {
    @interface ThreadSafe {}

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
    private int count;
    private boolean closed;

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

    public static final class Message {
        private final long id;
        private final byte[] payload;
        private final String[] tags;

        private Message(Node node) {
            id = node.id;
            payload = node.payload.clone();
            tags = node.tags.clone();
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

        private Snapshot(Message[] messages, int occupancy,
                         int capacity, boolean closed) {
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

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = capacity;
        synchronized (ORDER_LOCK) {
            if (lastBufferOrder == 9223372036854775807L) {
                throw new IllegalStateException("Buffer order exhausted");
            }
            bufferOrder = ++lastBufferOrder;
        }
    }

    private static long nextMessageId() {
        synchronized (ID_LOCK) {
            if (lastMessageId == 9223372036854775807L) {
                throw new IllegalStateException("Message IDs exhausted");
            }
            return ++lastMessageId;
        }
    }

    private byte[] copyPayload(byte[] payload) {
        if (payload == null || payload.length == 0 || payload.length > capacity) {
            throw new IllegalArgumentException("Invalid payload");
        }
        return payload.clone();
    }

    private static String[] copyTags(String[] tags) {
        if (tags == null) {
            throw new IllegalArgumentException("Tags must not be null");
        }
        String[] copy = tags.clone();
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] == null) {
                throw new IllegalArgumentException("Tags must not contain null");
            }
        }
        return copy;
    }

    private static void requireTag(String tag) {
        if (tag == null) {
            throw new IllegalArgumentException("Tag must not be null");
        }
    }

    private static boolean hasTag(Node node, String tag) {
        for (int i = 0; i < node.tags.length; i++) {
            if (node.tags[i].equals(tag)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sharesTag(Node node, String[] tags) {
        for (int i = 0; i < node.tags.length; i++) {
            for (int j = 0; j < tags.length; j++) {
                if (node.tags[i].equals(tags[j])) {
                    return true;
                }
            }
        }
        return false;
    }

    // The caller holds this buffer's lock.
    private void append(Node node) {
        node.next = null;
        if (tail == null) {
            head = node;
        } else {
            tail.next = node;
        }
        tail = node;
        occupancy += node.payload.length;
        count++;
    }

    // The caller holds this buffer's lock.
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
        count--;
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        byte[] payloadCopy = copyPayload(payload);
        String[] tagsCopy = copyTags(tags);
        String[] evictionCopy = copyTags(evictionTags);

        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("Buffer is closed");
            }

            Node inserted = new Node(nextMessageId(), payloadCopy, tagsCopy);

            Node previous = null;
            Node current = head;
            while (current != null && payloadCopy.length > capacity - occupancy) {
                Node next = current.next;
                if (sharesTag(current, evictionCopy)) {
                    unlink(previous, current);
                } else {
                    previous = current;
                }
                current = next;
            }

            while (payloadCopy.length > capacity - occupancy) {
                unlink(null, head);
            }

            append(inserted);
            lock.notifyAll();
            return inserted.id;
        }
    }

    public long putBlocking(byte[] payload, String[] tags)
            throws InterruptedException {
        byte[] payloadCopy = copyPayload(payload);
        String[] tagsCopy = copyTags(tags);

        synchronized (lock) {
            while (!closed && payloadCopy.length > capacity - occupancy) {
                lock.wait();
            }
            if (closed) {
                throw new IllegalStateException("Buffer is closed");
            }

            Node inserted = new Node(nextMessageId(), payloadCopy, tagsCopy);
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
                while (current != null && !hasTag(current, tag)) {
                    previous = current;
                    current = current.next;
                }

                if (current != null) {
                    Message result = new Message(current);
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
            throw new IllegalArgumentException("Destination must not be null");
        }
        if (destination == this) {
            throw new IllegalArgumentException("Destination must be different");
        }
        requireTag(tag);

        TaggedCapacityBuffer first =
                bufferOrder < destination.bufferOrder ? this : destination;
        TaggedCapacityBuffer second =
                first == this ? destination : this;

        synchronized (first.lock) {
            synchronized (second.lock) {
                if (closed || destination.closed) {
                    return false;
                }

                Node previous = null;
                Node current = head;
                while (current != null && !hasTag(current, tag)) {
                    previous = current;
                    current = current.next;
                }

                if (current == null
                        || current.payload.length
                        > destination.capacity - destination.occupancy) {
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
            Message[] messages = new Message[count];
            Node current = head;
            int index = 0;
            while (current != null) {
                messages[index++] = new Message(current);
                current = current.next;
            }
            return new Snapshot(messages, occupancy, capacity, closed);
        }
    }
}

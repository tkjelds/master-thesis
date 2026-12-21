@TaggedCapacityBuffer.ThreadSafe
public final class TaggedCapacityBuffer {
    @interface ThreadSafe {}

    public static final class Message {
        public final long id;
        public final byte[] payload;
        public final String[] tags;

        private Message(long id, byte[] payload, String[] tags) {
            this.id = id;
            this.payload = payload.clone();
            this.tags = tags.clone();
        }

        public byte[] getPayload() {
            return payload.clone();
        }

        public String[] getTags() {
            return tags.clone();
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

    private static final Object ID_LOCK = new Object();
    private static long lastId;
    private static long lastLockOrder;

    private static long nextId() {
        synchronized (ID_LOCK) {
            if (lastId == Long.MAX_VALUE) {
                throw new IllegalStateException("Message ID space exhausted");
            }
            return ++lastId;
        }
    }

    private static long nextLockOrder() {
        synchronized (ID_LOCK) {
            if (lastLockOrder == Long.MAX_VALUE) {
                throw new IllegalStateException("Buffer lock-order space exhausted");
            }
            return ++lastLockOrder;
        }
    }

    private static final class Node {
        final Message message;
        Node next;

        Node(Message message) {
            this.message = message;
        }
    }

    private final Object monitor = new Object();
    private final long lockOrder;
    private final int capacity;

    private Node head;
    private Node tail;
    private int occupancy;
    private boolean closed;

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = capacity;
        this.lockOrder = nextLockOrder();
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        validatePayload(payload);
        validateTags(tags, "tags");
        validateTags(evictionTags, "evictionTags");
        if (payload.length > capacity) {
            throw new IllegalArgumentException("Payload exceeds buffer capacity");
        }

        byte[] payloadCopy = payload.clone();
        String[] tagsCopy = tags.clone();
        String[] evictionCopy = evictionTags.clone();

        synchronized (monitor) {
            if (closed) {
                throw new IllegalStateException("Buffer is closed");
            }

            long id = nextId();
            while (occupancy > capacity - payloadCopy.length) {
                Node current = head;
                while (current != null && occupancy > capacity - payloadCopy.length) {
                    Node next = current.next;
                    if (sharesAnyTag(current.message.tags, evictionCopy)) {
                        removeNode(current);
                    }
                    current = next;
                }
                break;
            }

            while (occupancy > capacity - payloadCopy.length) {
                removeNode(head);
            }

            append(new Message(id, payloadCopy, tagsCopy));
            monitor.notifyAll();
            return id;
        }
    }

    public long putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        validatePayload(payload);
        validateTags(tags, "tags");
        if (payload.length > capacity) {
            throw new IllegalArgumentException("Payload exceeds buffer capacity");
        }

        byte[] payloadCopy = payload.clone();
        String[] tagsCopy = tags.clone();

        synchronized (monitor) {
            while (true) {
                if (closed) {
                    throw new IllegalStateException("Buffer is closed");
                }
                if (payloadCopy.length <= capacity - occupancy) {
                    long id = nextId();
                    append(new Message(id, payloadCopy, tagsCopy));
                    monitor.notifyAll();
                    return id;
                }
                monitor.wait();
            }
        }
    }

    public Message takeMatching(String tag) throws InterruptedException {
        if (tag == null) {
            throw new IllegalArgumentException("tag must not be null");
        }

        synchronized (monitor) {
            while (true) {
                Node previous = null;
                Node current = head;
                while (current != null) {
                    if (hasTag(current.message.tags, tag)) {
                        Message result = new Message(
                                current.message.id,
                                current.message.payload,
                                current.message.tags);
                        unlink(previous, current);
                        monitor.notifyAll();
                        return result;
                    }
                    previous = current;
                    current = current.next;
                }

                if (closed) {
                    return null;
                }
                monitor.wait();
            }
        }
    }

    public boolean moveTo(TaggedCapacityBuffer destination, String tag) {
        if (destination == null) {
            throw new IllegalArgumentException("destination must not be null");
        }
        if (destination == this) {
            throw new IllegalArgumentException("Cannot move a message to the same buffer");
        }
        if (tag == null) {
            throw new IllegalArgumentException("tag must not be null");
        }

        TaggedCapacityBuffer first = lockOrder < destination.lockOrder ? this : destination;
        TaggedCapacityBuffer second = first == this ? destination : this;

        synchronized (first.monitor) {
            synchronized (second.monitor) {
                if (closed || destination.closed) {
                    return false;
                }

                Node previous = null;
                Node current = head;
                while (current != null && !hasTag(current.message.tags, tag)) {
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

                unlink(previous, current);
                destination.append(current.message);
                monitor.notifyAll();
                destination.monitor.notifyAll();
                return true;
            }
        }
    }

    public void close() {
        synchronized (monitor) {
            if (!closed) {
                closed = true;
                monitor.notifyAll();
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            int count = 0;
            for (Node current = head; current != null; current = current.next) {
                count++;
            }

            Message[] messages = new Message[count];
            int index = 0;
            for (Node current = head; current != null; current = current.next) {
                Message message = current.message;
                messages[index++] = new Message(message.id, message.payload, message.tags);
            }
            return new Snapshot(messages, occupancy, capacity, closed);
        }
    }

    private void append(Message message) {
        Node node = new Node(message);
        if (tail == null) {
            head = node;
            tail = node;
        } else {
            tail.next = node;
            tail = node;
        }
        occupancy += message.payload.length;
    }

    private void removeNode(Node target) {
        Node previous = null;
        Node current = head;
        while (current != null && current != target) {
            previous = current;
            current = current.next;
        }
        if (current != null) {
            unlink(previous, current);
        }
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
        current.next = null;
    }

    private static boolean hasTag(String[] tags, String sought) {
        for (String tag : tags) {
            if (tag.equals(sought)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sharesAnyTag(String[] messageTags, String[] soughtTags) {
        for (String messageTag : messageTags) {
            for (String soughtTag : soughtTags) {
                if (messageTag.equals(soughtTag)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void validatePayload(byte[] payload) {
        if (payload == null) {
            throw new IllegalArgumentException("payload must not be null");
        }
        if (payload.length == 0) {
            throw new IllegalArgumentException("payload must not be empty");
        }
    }

    private static void validateTags(String[] tags, String name) {
        if (tags == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        for (String tag : tags) {
            if (tag == null) {
                throw new IllegalArgumentException(name + " must not contain null elements");
            }
        }
    }
}

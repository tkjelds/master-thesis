@TaggedCapacityBuffer.ThreadSafe
public final class TaggedCapacityBuffer {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static final Object ORDER_LOCK = new Object();
    private static long lastId;
    private static long lastOrder;

    private final Object monitor = new Object();
    private final int capacity;
    private final long order;
    private Node head;
    private Node tail;
    private int occupancy;
    private boolean closed;

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = capacity;
        synchronized (ORDER_LOCK) {
            if (lastOrder == Long.MAX_VALUE) {
                throw new IllegalStateException("Buffer order exhausted");
            }
            this.order = ++lastOrder;
        }
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        byte[] payloadCopy = copyPayload(payload);
        String[] tagsCopy = copyTags(tags);
        String[] evictionTagsCopy = copyTags(evictionTags);

        synchronized (monitor) {
            ensureOpen();
            Node inserted = new Node(nextId(), payloadCopy, tagsCopy);

            Node previous = null;
            Node current = head;
            while (!fits(payloadCopy.length) && current != null) {
                Node next = current.next;
                if (sharesTag(current.tags, evictionTagsCopy)) {
                    remove(previous, current);
                } else {
                    previous = current;
                }
                current = next;
            }
            while (!fits(payloadCopy.length)) {
                remove(null, head);
            }

            append(inserted);
            monitor.notifyAll();
            return inserted.id;
        }
    }

    public long putBlocking(byte[] payload, String[] tags)
            throws InterruptedException {
        byte[] payloadCopy = copyPayload(payload);
        String[] tagsCopy = copyTags(tags);

        synchronized (monitor) {
            while (!closed && !fits(payloadCopy.length)) {
                monitor.wait();
            }
            ensureOpen();
            Node inserted = new Node(nextId(), payloadCopy, tagsCopy);
            append(inserted);
            monitor.notifyAll();
            return inserted.id;
        }
    }

    public Message takeMatching(String tag) throws InterruptedException {
        requireTag(tag);

        synchronized (monitor) {
            while (true) {
                Node previous = null;
                Node current = head;
                while (current != null && !hasTag(current.tags, tag)) {
                    previous = current;
                    current = current.next;
                }
                if (current != null) {
                    Message result = new Message(current);
                    remove(previous, current);
                    monitor.notifyAll();
                    return result;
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
            throw new NullPointerException("destination");
        }
        requireTag(tag);
        if (destination == this) {
            throw new IllegalArgumentException("Destination must differ");
        }

        TaggedCapacityBuffer first = order < destination.order ? this : destination;
        TaggedCapacityBuffer second = first == this ? destination : this;
        synchronized (first.monitor) {
            synchronized (second.monitor) {
                if (closed || destination.closed) {
                    return false;
                }

                Node previous = null;
                Node current = head;
                while (current != null && !hasTag(current.tags, tag)) {
                    previous = current;
                    current = current.next;
                }
                if (current == null || !destination.fits(current.payload.length)) {
                    return false;
                }

                remove(previous, current);
                destination.append(current);
                monitor.notifyAll();
                destination.monitor.notifyAll();
                return true;
            }
        }
    }

    public void close() {
        synchronized (monitor) {
            closed = true;
            monitor.notifyAll();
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
                messages[index++] = new Message(current);
            }
            return new Snapshot(messages, occupancy, capacity, closed);
        }
    }

    private byte[] copyPayload(byte[] payload) {
        if (payload == null) {
            throw new NullPointerException("payload");
        }
        if (payload.length == 0 || payload.length > capacity) {
            throw new IllegalArgumentException("Invalid payload length");
        }
        return copyBytes(payload);
    }

    private static byte[] copyBytes(byte[] source) {
        byte[] copy = new byte[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static String[] copyTags(String[] tags) {
        if (tags == null) {
            throw new NullPointerException("tags");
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
            throw new NullPointerException("tag");
        }
    }

    private static long nextId() {
        synchronized (ID_LOCK) {
            if (lastId == Long.MAX_VALUE) {
                throw new IllegalStateException("Message IDs exhausted");
            }
            return ++lastId;
        }
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Buffer is closed");
        }
    }

    private boolean fits(int length) {
        return length <= capacity - occupancy;
    }

    private void append(Node node) {
        node.next = null;
        if (tail == null) {
            head = node;
        } else {
            tail.next = node;
        }
        tail = node;
        occupancy += node.payload.length;
    }

    private void remove(Node previous, Node node) {
        if (previous == null) {
            head = node.next;
        } else {
            previous.next = node.next;
        }
        if (tail == node) {
            tail = previous;
        }
        occupancy -= node.payload.length;
        node.next = null;
    }

    private static boolean hasTag(String[] tags, String tag) {
        for (int i = 0; i < tags.length; i++) {
            if (tags[i].equals(tag)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sharesTag(String[] tags, String[] candidates) {
        for (int i = 0; i < candidates.length; i++) {
            if (hasTag(tags, candidates[i])) {
                return true;
            }
        }
        return false;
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

    public static final class Message {
        private final long id;
        private final byte[] payload;
        private final String[] tags;

        private Message(Node node) {
            id = node.id;
            payload = copyBytes(node.payload);
            tags = copyTags(node.tags);
        }

        public long getId() {
            return id;
        }

        public byte[] getPayload() {
            return copyBytes(payload);
        }

        public String[] getTags() {
            return copyTags(tags);
        }
    }

    public static final class Snapshot {
        private final Message[] messages;
        private final int occupancy;
        private final int capacity;
        private final boolean closed;

        private Snapshot(Message[] messages, int occupancy, int capacity,
                         boolean closed) {
            this.messages = messages;
            this.occupancy = occupancy;
            this.capacity = capacity;
            this.closed = closed;
        }

        public Message[] getMessages() {
            Message[] copy = new Message[messages.length];
            for (int i = 0; i < messages.length; i++) {
                copy[i] = messages[i];
            }
            return copy;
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

@TaggedCapacityBuffer.ThreadSafe
public final class TaggedCapacityBuffer {
    @interface ThreadSafe {}

    private static final Object COUNTER_LOCK = new Object();
    private static long nextMessageId = 1;
    private static long nextBufferOrder = 1;

    private final Object lock = new Object();
    private final long order;
    private final int capacity;
    private int occupancy;
    private boolean closed;
    private Node head;
    private Node tail;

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
            tags = copyStrings(node.tags);
        }

        public long getId() {
            return id;
        }

        public byte[] getPayload() {
            return copyBytes(payload);
        }

        public String[] getTags() {
            return copyStrings(tags);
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
                result[i] = messages[i];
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

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        synchronized (COUNTER_LOCK) {
            if (nextBufferOrder == 0) {
                throw new IllegalStateException("buffer ordering exhausted");
            }
            order = nextBufferOrder;
            nextBufferOrder = advanceCounter(nextBufferOrder);
        }
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        byte[] payloadCopy = validatedPayload(payload);
        String[] tagsCopy = validatedTags(tags);
        String[] evictionTagsCopy = validatedTags(evictionTags);

        synchronized (lock) {
            ensureOpen();
            Node inserted = new Node(allocateMessageId(), payloadCopy, tagsCopy);

            Node previous = null;
            Node current = head;
            while (current != null && !fits(payloadCopy.length)) {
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
            lock.notifyAll();
            return inserted.id;
        }
    }

    public long putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        byte[] payloadCopy = validatedPayload(payload);
        String[] tagsCopy = validatedTags(tags);

        synchronized (lock) {
            while (!closed && !fits(payloadCopy.length)) {
                lock.wait();
            }
            ensureOpen();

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
                    Message result = new Message(current);
                    remove(previous, current);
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
            throw new NullPointerException("destination");
        }
        requireTag(tag);
        if (destination == this) {
            throw new IllegalArgumentException("destination must be different");
        }

        TaggedCapacityBuffer first = order < destination.order ? this : destination;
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

                if (current == null || !destination.fits(current.payload.length)) {
                    return false;
                }

                remove(previous, current);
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
            int count = 0;
            for (Node node = head; node != null; node = node.next) {
                count++;
            }

            Message[] messages = new Message[count];
            int index = 0;
            for (Node node = head; node != null; node = node.next) {
                messages[index++] = new Message(node);
            }
            return new Snapshot(messages, occupancy, capacity, closed);
        }
    }

    private byte[] validatedPayload(byte[] payload) {
        if (payload == null) {
            throw new NullPointerException("payload");
        }
        if (payload.length == 0 || payload.length > capacity) {
            throw new IllegalArgumentException("invalid payload length");
        }
        return copyBytes(payload);
    }

    private static String[] validatedTags(String[] tags) {
        if (tags == null) {
            throw new NullPointerException("tags");
        }
        String[] result = copyStrings(tags);
        for (int i = 0; i < result.length; i++) {
            requireTag(result[i]);
        }
        return result;
    }

    private static void requireTag(String tag) {
        if (tag == null) {
            throw new NullPointerException("tag");
        }
    }

    private static byte[] copyBytes(byte[] source) {
        byte[] result = new byte[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static String[] copyStrings(String[] source) {
        String[] result = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static boolean hasTag(String[] tags, String tag) {
        for (int i = 0; i < tags.length; i++) {
            if (tags[i].equals(tag)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sharesTag(String[] tags, String[] otherTags) {
        for (int i = 0; i < otherTags.length; i++) {
            if (hasTag(tags, otherTags[i])) {
                return true;
            }
        }
        return false;
    }

    private boolean fits(int length) {
        return length <= capacity - occupancy;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("buffer is closed");
        }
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

    private static long allocateMessageId() {
        synchronized (COUNTER_LOCK) {
            if (nextMessageId == 0) {
                throw new IllegalStateException("message IDs exhausted");
            }
            long id = nextMessageId;
            nextMessageId = advanceCounter(nextMessageId);
            return id;
        }
    }

    private static long advanceCounter(long value) {
        return value == 9223372036854775807L ? 0 : value + 1;
    }
}

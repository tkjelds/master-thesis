@TaggedCapacityBuffer.ThreadSafe
public final class TaggedCapacityBuffer {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static final Object ORDER_LOCK = new Object();
    private static long nextId = 1;
    private static long nextOrder = 1;

    private final Object lock = new Object();
    private final long lockOrder;
    private final int capacity;

    private Node head;
    private Node tail;
    private int occupancy;
    private boolean closed;

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        synchronized (ORDER_LOCK) {
            this.lockOrder = nextOrder++;
        }
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        validatePayload(payload);
        String[] copiedTags = copyTags(tags);
        String[] copiedEvictionTags = copyTags(evictionTags);

        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("buffer is closed");
            }

            Node node = new Node(payload.clone(), copiedTags, nextMessageId());
            evictMatchingUntilFits(node.payload.length, copiedEvictionTags);
            while (occupancy > capacity - node.payload.length) {
                removeHead();
            }
            append(node);
            lock.notifyAll();
            return node.id;
        }
    }

    public long putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        validatePayload(payload);
        String[] copiedTags = copyTags(tags);
        byte[] copiedPayload = payload.clone();

        synchronized (lock) {
            while (!closed && occupancy > capacity - copiedPayload.length) {
                lock.wait();
            }
            if (closed) {
                throw new IllegalStateException("buffer is closed");
            }

            Node node = new Node(copiedPayload, copiedTags, nextMessageId());
            append(node);
            lock.notifyAll();
            return node.id;
        }
    }

    public Message takeMatching(String tag) throws InterruptedException {
        if (tag == null) {
            throw new NullPointerException("tag");
        }

        synchronized (lock) {
            while (true) {
                Node previous = null;
                Node current = head;
                while (current != null && !contains(current.tags, tag)) {
                    previous = current;
                    current = current.next;
                }

                if (current != null) {
                    unlink(previous, current);
                    occupancy -= current.payload.length;
                    lock.notifyAll();
                    return new Message(current.id, current.payload, current.tags);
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
        if (destination == this) {
            throw new IllegalArgumentException("destination must differ from source");
        }
        if (tag == null) {
            throw new NullPointerException("tag");
        }

        TaggedCapacityBuffer first = lockOrder < destination.lockOrder ? this : destination;
        TaggedCapacityBuffer second = first == this ? destination : this;

        synchronized (first.lock) {
            synchronized (second.lock) {
                if (closed || destination.closed) {
                    return false;
                }

                Node previous = null;
                Node current = head;
                while (current != null && !contains(current.tags, tag)) {
                    previous = current;
                    current = current.next;
                }

                if (current == null
                        || destination.occupancy > destination.capacity - current.payload.length) {
                    return false;
                }

                unlink(previous, current);
                occupancy -= current.payload.length;
                destination.append(current);

                lock.notifyAll();
                destination.lock.notifyAll();
                return true;
            }
        }
    }

    public void close() {
        synchronized (lock) {
            if (!closed) {
                closed = true;
                lock.notifyAll();
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            int count = 0;
            for (Node current = head; current != null; current = current.next) {
                count++;
            }

            Message[] messages = new Message[count];
            int index = 0;
            for (Node current = head; current != null; current = current.next) {
                messages[index++] = new Message(current.id, current.payload, current.tags);
            }
            return new Snapshot(messages, occupancy, capacity, closed);
        }
    }

    private void append(Node node) {
        node.next = null;
        if (tail == null) {
            head = node;
            tail = node;
        } else {
            tail.next = node;
            tail = node;
        }
        occupancy += node.payload.length;
    }

    private Node removeHead() {
        Node removed = head;
        if (removed != null) {
            unlink(null, removed);
            occupancy -= removed.payload.length;
        }
        return removed;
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
        current.next = null;
    }

    private void evictMatchingUntilFits(int incomingLength, String[] evictionTags) {
        Node previous = null;
        Node current = head;

        while (current != null && occupancy > capacity - incomingLength) {
            Node next = current.next;
            if (sharesAnyTag(current.tags, evictionTags)) {
                unlink(previous, current);
                occupancy -= current.payload.length;
            } else {
                previous = current;
            }
            current = next;
        }
    }

    private static long nextMessageId() {
        synchronized (ID_LOCK) {
            return nextId++;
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

    private void validatePayloadCapacity(byte[] payload) {
        validatePayload(payload);
        if (payload.length > capacity) {
            throw new IllegalArgumentException("payload exceeds buffer capacity");
        }
    }

    private static String[] copyTags(String[] tags) {
        if (tags == null) {
            throw new NullPointerException("tags");
        }
        String[] copy = tags.clone();
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] == null) {
                throw new NullPointerException("tag element");
            }
        }
        return copy;
    }

    private static boolean contains(String[] tags, String tag) {
        for (int i = 0; i < tags.length; i++) {
            if (tags[i].equals(tag)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sharesAnyTag(String[] tags, String[] candidates) {
        for (int i = 0; i < tags.length; i++) {
            for (int j = 0; j < candidates.length; j++) {
                if (tags[i].equals(candidates[j])) {
                    return true;
                }
            }
        }
        return false;
    }

    private static final class Node {
        final long id;
        final byte[] payload;
        final String[] tags;
        Node next;

        Node(byte[] payload, String[] tags, long id) {
            this.payload = payload;
            this.tags = tags;
            this.id = id;
        }
    }

    public static final class Message {
        public final long id;
        public final byte[] payload;
        public final String[] tags;

        private Message(long id, byte[] payload, String[] tags) {
            this.id = id;
            this.payload = payload.clone();
            this.tags = tags.clone();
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

        public Message[] getMessages() {
            Message[] copy = new Message[messages.length];
            for (int i = 0; i < messages.length; i++) {
                copy[i] = new Message(messages[i].id, messages[i].payload, messages[i].tags);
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

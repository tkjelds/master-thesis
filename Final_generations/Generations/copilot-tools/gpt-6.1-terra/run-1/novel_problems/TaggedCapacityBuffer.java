@TaggedCapacityBuffer.ThreadSafe
public final class TaggedCapacityBuffer {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static final Object MOVE_TIE_LOCK = new Object();
    private static long nextId = 1;
    private static boolean idsExhausted;

    private final Object lock = new Object();
    private final int capacity;
    private Node head;
    private Node tail;
    private int size;
    private int occupancy;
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
        public final long id;
        public final byte[] payload;
        public final String[] tags;

        private Message(Node node) {
            id = node.id;
            payload = node.payload.clone();
            tags = node.tags.clone();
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

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
    }

    private static long allocateId() {
        synchronized (ID_LOCK) {
            if (idsExhausted) {
                throw new IllegalStateException("message IDs exhausted");
            }
            long id = nextId;
            if (nextId == Long.MAX_VALUE) {
                idsExhausted = true;
            } else {
                nextId++;
            }
            return id;
        }
    }

    private static String[] copyTags(String[] tags) {
        if (tags == null) {
            throw new IllegalArgumentException("tags must not be null");
        }
        String[] copy = tags.clone();
        for (String tag : copy) {
            if (tag == null) {
                throw new IllegalArgumentException("tag must not be null");
            }
        }
        return copy;
    }

    private byte[] copyPayload(byte[] payload) {
        if (payload == null || payload.length == 0 || payload.length > capacity) {
            throw new IllegalArgumentException("invalid payload");
        }
        return payload.clone();
    }

    private static boolean hasTag(Node node, String tag) {
        for (String candidate : node.tags) {
            if (candidate.equals(tag)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAnyTag(Node node, String[] tags) {
        for (String tag : tags) {
            if (hasTag(node, tag)) {
                return true;
            }
        }
        return false;
    }

    private void append(Node node) {
        if (tail == null) {
            head = node;
        } else {
            tail.next = node;
        }
        tail = node;
        size++;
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
        node.next = null;
        size--;
        occupancy -= node.payload.length;
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        byte[] payloadCopy = copyPayload(payload);
        String[] tagsCopy = copyTags(tags);
        String[] evictionTagsCopy = copyTags(evictionTags);
        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("buffer is closed");
            }
            Node inserted = new Node(allocateId(), payloadCopy, tagsCopy);
            Node previous = null;
            Node current = head;
            while (current != null && occupancy > capacity - payloadCopy.length) {
                Node next = current.next;
                if (hasAnyTag(current, evictionTagsCopy)) {
                    remove(previous, current);
                } else {
                    previous = current;
                }
                current = next;
            }
            while (occupancy > capacity - payloadCopy.length) {
                remove(null, head);
            }
            append(inserted);
            lock.notifyAll();
            return inserted.id;
        }
    }

    public long putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        byte[] payloadCopy = copyPayload(payload);
        String[] tagsCopy = copyTags(tags);
        synchronized (lock) {
            while (!closed && occupancy > capacity - payloadCopy.length) {
                lock.wait();
            }
            if (closed) {
                throw new IllegalStateException("buffer is closed");
            }
            Node inserted = new Node(allocateId(), payloadCopy, tagsCopy);
            append(inserted);
            lock.notifyAll();
            return inserted.id;
        }
    }

    public Message takeMatching(String tag) throws InterruptedException {
        if (tag == null) {
            throw new IllegalArgumentException("tag must not be null");
        }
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
        if (destination == null || tag == null) {
            throw new IllegalArgumentException("destination and tag must not be null");
        }
        if (destination == this) {
            throw new IllegalArgumentException("destination must be different");
        }
        int sourceHash = System.identityHashCode(this);
        int destinationHash = System.identityHashCode(destination);
        if (sourceHash < destinationHash) {
            synchronized (lock) {
                synchronized (destination.lock) {
                    return moveLocked(destination, tag);
                }
            }
        }
        if (sourceHash > destinationHash) {
            synchronized (destination.lock) {
                synchronized (lock) {
                    return moveLocked(destination, tag);
                }
            }
        }
        synchronized (MOVE_TIE_LOCK) {
            synchronized (lock) {
                synchronized (destination.lock) {
                    return moveLocked(destination, tag);
                }
            }
        }
    }

    private boolean moveLocked(TaggedCapacityBuffer destination, String tag) {
        if (closed || destination.closed) {
            return false;
        }
        Node previous = null;
        Node current = head;
        while (current != null && !hasTag(current, tag)) {
            previous = current;
            current = current.next;
        }
        if (current == null || current.payload.length > destination.capacity - destination.occupancy) {
            return false;
        }
        remove(previous, current);
        destination.append(current);
        lock.notifyAll();
        destination.lock.notifyAll();
        return true;
    }

    public void close() {
        synchronized (lock) {
            closed = true;
            lock.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            Message[] messages = new Message[size];
            Node current = head;
            for (int i = 0; i < messages.length; i++) {
                messages[i] = new Message(current);
                current = current.next;
            }
            return new Snapshot(messages, occupancy, capacity, closed);
        }
    }
}

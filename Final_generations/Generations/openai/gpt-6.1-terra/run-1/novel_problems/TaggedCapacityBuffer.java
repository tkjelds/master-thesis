@TaggedCapacityBuffer.ThreadSafe
public final class TaggedCapacityBuffer {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static long nextMessageId = 1;

    private static final Object ORDER_LOCK = new Object();
    private static long nextBufferOrder = 1;

    private final Object lock = new Object();
    private final int capacity;
    private final long lockOrder;

    private int occupancy;
    private boolean closed;
    private Entry head;
    private Entry tail;

    private static final class Entry {
        final long id;
        final byte[] payload;
        final String[] tags;
        Entry previous;
        Entry next;

        Entry(long id, byte[] payload, String[] tags) {
            this.id = id;
            this.payload = payload;
            this.tags = tags;
        }
    }

    public static final class Message {
        private final long id;
        private final byte[] payload;
        private final String[] tags;

        private Message(Entry entry) {
            this.id = entry.id;
            this.payload = entry.payload.clone();
            this.tags = entry.tags.clone();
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

        private Snapshot(Message[] messages, int occupancy, int capacity,
                         boolean closed) {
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
        this.lockOrder = allocateBufferOrder();
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        byte[] payloadCopy = copyPayload(payload);
        String[] tagsCopy = copyTags(tags);
        String[] evictionTagsCopy = copyTags(evictionTags);

        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("Buffer is closed");
            }

            long id = allocateMessageId();
            Entry entry = new Entry(id, payloadCopy, tagsCopy);

            Entry current = head;
            while (payloadCopy.length > capacity - occupancy && current != null) {
                Entry next = current.next;
                if (sharesAnyTag(current.tags, evictionTagsCopy)) {
                    unlink(current);
                }
                current = next;
            }

            while (payloadCopy.length > capacity - occupancy) {
                unlink(head);
            }

            append(entry);
            lock.notifyAll();
            return id;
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

            long id = allocateMessageId();
            Entry entry = new Entry(id, payloadCopy, tagsCopy);
            append(entry);
            lock.notifyAll();
            return id;
        }
    }

    public Message takeMatching(String tag) throws InterruptedException {
        if (tag == null) {
            throw new NullPointerException("tag");
        }

        synchronized (lock) {
            while (true) {
                Entry entry = findMatching(tag);
                if (entry != null) {
                    Message result = new Message(entry);
                    unlink(entry);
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
        if (tag == null) {
            throw new NullPointerException("tag");
        }
        if (destination == this) {
            throw new IllegalArgumentException("Destination must be different");
        }

        TaggedCapacityBuffer first = this;
        TaggedCapacityBuffer second = destination;
        if (first.lockOrder > second.lockOrder) {
            first = destination;
            second = this;
        }

        synchronized (first.lock) {
            synchronized (second.lock) {
                if (closed || destination.closed) {
                    return false;
                }

                Entry entry = findMatching(tag);
                if (entry == null ||
                        entry.payload.length > destination.capacity - destination.occupancy) {
                    return false;
                }

                unlink(entry);
                destination.append(entry);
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
            for (Entry entry = head; entry != null; entry = entry.next) {
                count++;
            }

            Message[] messages = new Message[count];
            int index = 0;
            for (Entry entry = head; entry != null; entry = entry.next) {
                messages[index++] = new Message(entry);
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
        return payload.clone();
    }

    private static String[] copyTags(String[] tags) {
        if (tags == null) {
            throw new NullPointerException("tags");
        }
        String[] copy = tags.clone();
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] == null) {
                throw new NullPointerException("Null tag");
            }
        }
        return copy;
    }

    private static long allocateMessageId() {
        synchronized (ID_LOCK) {
            if (nextMessageId == 0) {
                throw new IllegalStateException("Message IDs exhausted");
            }
            long id = nextMessageId;
            nextMessageId = id == 9223372036854775807L ? 0 : id + 1;
            return id;
        }
    }

    private static long allocateBufferOrder() {
        synchronized (ORDER_LOCK) {
            if (nextBufferOrder == 0) {
                throw new IllegalStateException("Buffer ordering IDs exhausted");
            }
            long order = nextBufferOrder;
            nextBufferOrder = order == 9223372036854775807L ? 0 : order + 1;
            return order;
        }
    }

    private Entry findMatching(String tag) {
        for (Entry entry = head; entry != null; entry = entry.next) {
            if (containsTag(entry.tags, tag)) {
                return entry;
            }
        }
        return null;
    }

    private static boolean containsTag(String[] tags, String tag) {
        for (int i = 0; i < tags.length; i++) {
            if (tags[i].equals(tag)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sharesAnyTag(String[] tags, String[] otherTags) {
        for (int i = 0; i < otherTags.length; i++) {
            if (containsTag(tags, otherTags[i])) {
                return true;
            }
        }
        return false;
    }

    private void append(Entry entry) {
        entry.previous = tail;
        entry.next = null;
        if (tail == null) {
            head = entry;
        } else {
            tail.next = entry;
        }
        tail = entry;
        occupancy += entry.payload.length;
    }

    private void unlink(Entry entry) {
        if (entry.previous == null) {
            head = entry.next;
        } else {
            entry.previous.next = entry.next;
        }

        if (entry.next == null) {
            tail = entry.previous;
        } else {
            entry.next.previous = entry.previous;
        }

        occupancy -= entry.payload.length;
        entry.previous = null;
        entry.next = null;
    }
}

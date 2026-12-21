import java.lang.*;

@TaggedCapacityBuffer.ThreadSafe
public class TaggedCapacityBuffer {
    @interface ThreadSafe {}


    /** Immutable message; accessors return detached copies. */
    public static final class Message {
        private final long id;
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
            return payload.clone();
        }

        public String[] getTags() {
            return tags.clone();
        }

        public int size() {
            return payload.length;
        }

        private boolean hasTag(String tag) {
            for (int i = 0; i < tags.length; i++) {
                if (tags[i].equals(tag)) {
                    return true;
                }
            }
            return false;
        }

        private boolean sharesAny(String[] others) {
            for (int i = 0; i < others.length; i++) {
                if (hasTag(others[i])) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Coherent immutable view of a buffer. */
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

    private static final Object ID_LOCK = new Object();
    private static int nextBufferId = 1;

    private final Object lock = new Object();
    private final int bufferId;
    private final int capacity;
    private Message[] items = new Message[8];
    private int size = 0;
    private int occupancy = 0;
    private boolean closed = false;
    private long seq = 0;

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        synchronized (ID_LOCK) {
            this.bufferId = nextBufferId++;
        }
    }

    private static String[] copyTags(String[] tags) {
        if (tags == null) {
            throw new NullPointerException("tags");
        }
        String[] c = tags.clone();
        for (int i = 0; i < c.length; i++) {
            if (c[i] == null) {
                throw new NullPointerException("tag element");
            }
        }
        return c;
    }

    private byte[] checkPayload(byte[] payload) {
        if (payload == null) {
            throw new NullPointerException("payload");
        }
        if (payload.length == 0) {
            throw new IllegalArgumentException("empty payload");
        }
        if (payload.length > capacity) {
            throw new IllegalArgumentException("payload exceeds capacity");
        }
        return payload.clone();
    }

    // ---- helpers; caller holds lock ----
    private void append(Message m) {
        if (size == items.length) {
            Message[] n = new Message[items.length * 2];
            System.arraycopy(items, 0, n, 0, size);
            items = n;
        }
        items[size++] = m;
        occupancy += m.payload.length;
    }

    private Message removeAt(int idx) {
        Message m = items[idx];
        System.arraycopy(items, idx + 1, items, idx, size - idx - 1);
        items[--size] = null;
        occupancy -= m.payload.length;
        return m;
    }

    private int indexOfTag(String tag) {
        for (int i = 0; i < size; i++) {
            if (items[i].hasTag(tag)) {
                return i;
            }
        }
        return -1;
    }

    private Message newMessage(byte[] p, String[] t) {
        long id = (((long) bufferId) << 32) | (seq++ & 0xFFFFFFFFL);
        return new Message(id, p, t);
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        byte[] p = checkPayload(payload);
        String[] t = copyTags(tags);
        String[] ev = copyTags(evictionTags);
        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("closed");
            }
            int i = 0;
            while (capacity - occupancy < p.length && i < size) {
                if (items[i].sharesAny(ev)) {
                    removeAt(i);
                } else {
                    i++;
                }
            }
            while (capacity - occupancy < p.length && size > 0) {
                removeAt(0);
            }
            Message m = newMessage(p, t);
            append(m);
            lock.notifyAll();
            return m.id;
        }
    }

    public long putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        byte[] p = checkPayload(payload);
        String[] t = copyTags(tags);
        synchronized (lock) {
            while (!closed && capacity - occupancy < p.length) {
                lock.wait();
            }
            if (closed) {
                throw new IllegalStateException("closed");
            }
            Message m = newMessage(p, t);
            append(m);
            lock.notifyAll();
            return m.id;
        }
    }

    public Message takeMatching(String tag) throws InterruptedException {
        if (tag == null) {
            throw new NullPointerException("tag");
        }
        synchronized (lock) {
            while (true) {
                int idx = indexOfTag(tag);
                if (idx >= 0) {
                    Message m = removeAt(idx);
                    lock.notifyAll();
                    return m;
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
            throw new NullPointerException();
        }
        if (destination == this) {
            throw new IllegalArgumentException("destination must differ");
        }
        TaggedCapacityBuffer first = this.bufferId < destination.bufferId ? this : destination;
        TaggedCapacityBuffer second = first == this ? destination : this;
        synchronized (first.lock) {
            synchronized (second.lock) {
                if (closed || destination.closed) {
                    return false;
                }
                int idx = indexOfTag(tag);
                if (idx < 0) {
                    return false;
                }
                Message m = items[idx];
                if (destination.capacity - destination.occupancy < m.payload.length) {
                    return false;
                }
                removeAt(idx);
                destination.append(m);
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
            Message[] copy = new Message[size];
            System.arraycopy(items, 0, copy, 0, size);
            return new Snapshot(copy, occupancy, capacity, closed);
        }
    }
}

import java.lang.*;

@TaggedCapacityBuffer.ThreadSafe
public class TaggedCapacityBuffer {
    @interface ThreadSafe {}


    private static final Object ID_LOCK = new Object();
    private static long nextMessageId = 1;
    private static long nextBufferSeq = 1;

    private static long newMessageId() {
        synchronized (ID_LOCK) {
            return nextMessageId++;
        }
    }

    private static long newBufferSeq() {
        synchronized (ID_LOCK) {
            return nextBufferSeq++;
        }
    }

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

        public boolean hasTag(String tag) {
            for (int i = 0; i < tags.length; i++) {
                if (tags[i].equals(tag)) {
                    return true;
                }
            }
            return false;
        }

        private Message copy() {
            return new Message(id, payload.clone(), tags.clone());
        }
    }

    public static final class Snapshot {
        private final Message[] messages;
        private final long occupancy;
        private final int capacity;
        private final boolean closed;

        private Snapshot(Message[] messages, long occupancy, int capacity, boolean closed) {
            this.messages = messages;
            this.occupancy = occupancy;
            this.capacity = capacity;
            this.closed = closed;
        }

        public Message[] getMessages() {
            Message[] r = new Message[messages.length];
            for (int i = 0; i < r.length; i++) {
                r[i] = messages[i].copy();
            }
            return r;
        }

        public long getOccupancy() {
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
        final Message msg;
        Node prev;
        Node next;

        Node(Message msg) {
            this.msg = msg;
        }
    }

    private final Object lock = new Object();
    private final long seq;
    private final int capacity;
    private Node head;
    private Node tail;
    private int count;
    private long used;
    private boolean closed;

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.seq = newBufferSeq();
    }

    // ---- helpers; callers must hold lock ----

    private void unlink(Node n) {
        if (n.prev == null) {
            head = n.next;
        } else {
            n.prev.next = n.next;
        }
        if (n.next == null) {
            tail = n.prev;
        } else {
            n.next.prev = n.prev;
        }
        n.prev = null;
        n.next = null;
        count--;
        used -= n.msg.payload.length;
    }

    private void append(Message m) {
        Node n = new Node(m);
        n.prev = tail;
        if (tail == null) {
            head = n;
        } else {
            tail.next = n;
        }
        tail = n;
        count++;
        used += m.payload.length;
    }

    private Node findOldest(String tag) {
        for (Node n = head; n != null; n = n.next) {
            if (n.msg.hasTag(tag)) {
                return n;
            }
        }
        return null;
    }

    private static void checkTags(String[] tags) {
        if (tags == null) {
            throw new NullPointerException("tags");
        }
        for (int i = 0; i < tags.length; i++) {
            if (tags[i] == null) {
                throw new NullPointerException("null tag");
            }
        }
    }

    private Message buildMessage(byte[] payload, String[] tags) {
        if (payload == null) {
            throw new NullPointerException("payload");
        }
        checkTags(tags);
        if (payload.length == 0) {
            throw new IllegalArgumentException("empty payload");
        }
        if (payload.length > capacity) {
            throw new IllegalArgumentException("payload larger than capacity");
        }
        return new Message(newMessageId(), payload.clone(), tags.clone());
    }

    private static boolean sharesAny(Message m, String[] evictionTags) {
        for (int i = 0; i < evictionTags.length; i++) {
            if (m.hasTag(evictionTags[i])) {
                return true;
            }
        }
        return false;
    }

    // ---- public API ----

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        if (evictionTags == null) {
            throw new NullPointerException("evictionTags");
        }
        checkTags(evictionTags);
        Message m = buildMessage(payload, tags);
        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("closed");
            }
            long len = m.payload.length;
            boolean evicted = false;
            if (used + len > capacity && evictionTags.length > 0) {
                Node n = head;
                while (n != null && used + len > capacity) {
                    Node next = n.next;
                    if (sharesAny(n.msg, evictionTags)) {
                        unlink(n);
                        evicted = true;
                    }
                    n = next;
                }
            }
            while (used + len > capacity && head != null) {
                unlink(head);
                evicted = true;
            }
            append(m);
            lock.notifyAll();
            return m.id;
        }
    }

    public long putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        Message m = buildMessage(payload, tags);
        synchronized (lock) {
            while (true) {
                if (closed) {
                    throw new IllegalStateException("closed");
                }
                if (used + m.payload.length <= capacity) {
                    break;
                }
                lock.wait();
            }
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
                Node n = findOldest(tag);
                if (n != null) {
                    unlink(n);
                    lock.notifyAll();
                    return n.msg.copy();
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
            throw new IllegalArgumentException("destination is this");
        }
        TaggedCapacityBuffer first = this.seq < destination.seq ? this : destination;
        TaggedCapacityBuffer second = first == this ? destination : this;
        synchronized (first.lock) {
            synchronized (second.lock) {
                if (this.closed || destination.closed) {
                    return false;
                }
                Node n = findOldest(tag);
                if (n == null) {
                    return false;
                }
                if (destination.used + n.msg.payload.length > destination.capacity) {
                    return false;
                }
                unlink(n);
                destination.append(n.msg);
                this.lock.notifyAll();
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
            Message[] arr = new Message[count];
            int i = 0;
            for (Node n = head; n != null; n = n.next) {
                arr[i++] = n.msg.copy();
            }
            return new Snapshot(arr, used, capacity, closed);
        }
    }
}

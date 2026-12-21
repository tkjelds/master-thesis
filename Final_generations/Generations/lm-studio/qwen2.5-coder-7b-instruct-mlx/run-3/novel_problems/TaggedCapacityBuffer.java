import java.nio.ByteBuffer;

@TaggedCapacityBuffer.ThreadSafe
public class TaggedCapacityBuffer {
    @interface ThreadSafe {}

    private final byte[] buffer;
    private final ByteBuffer payloadBuffer;
    private final String[] tagBuffer;
    private int head = 0;
    private int tail = 0;
    private int count = 0;
    private final Object lock = new Object();

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        buffer = new byte[capacity];
        payloadBuffer = ByteBuffer.wrap(buffer);
        tagBuffer = new String[capacity / 4]; // Assuming average tag length of 3
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        synchronized (lock) {
            ensureCapacity(payload.length);
            int id = head;
            while (count > 0) {
                if (anySharedTag(tags, evictionTags)) {
                    shiftHead();
                } else {
                    moveEvicting(id);
                    break;
                }
            }
            insert(payload, tags);
            return id;
        }
    }

    public void putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        synchronized (lock) {
            while (count == buffer.length) {
                lock.wait();
            }
            insert(payload, tags);
        }
    }

    public byte[] takeMatching(String tag) throws InterruptedException {
        synchronized (lock) {
            while (count == 0) {
                lock.wait();
            }
            for (int i = head; i != tail; ) {
                if (tagBuffer[i] != null && tagBuffer[i].equals(tag)) {
                    byte[] result = extract(i);
                    return result;
                }
                shiftHead();
            }
        }
    }

    public boolean moveTo(TaggedCapacityBuffer destination, String tag) {
        synchronized (lock) {
            if (this == destination || destination.count + count > buffer.length) {
                return false;
            }
            int i = head;
            while (i != tail) {
                if (tagBuffer[i] != null && tagBuffer[i].equals(tag)) {
                    move(i, destination);
                    return true;
                }
                shiftHead();
            }
        }
    }

    public void close() {
        synchronized (lock) {
            count = 0;
            head = tail = 0;
            lock.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            int[] tags = new String[count].clone();
            System.arraycopy(tagBuffer, head, tags, 0, count);
            return new Snapshot(count, tags, buffer.length, head == tail);
        }
    }

    private boolean anySharedTag(String[] tags1, String[] tags2) {
        for (String tag1 : tags1) {
            for (String tag2 : tags2) {
                if (tag1.equals(tag2)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void ensureCapacity(int payloadSize) {
        while (count + payloadSize > buffer.length) {
            shiftHead();
        }
    }

    private void moveEvicting(int id) {
        int i = head;
        shiftHead();
    }

    private void insert(byte[] payload, String[] tags) {
        payloadBuffer.position(0);
        payloadBuffer.put(payload);
        tagBuffer[tail] = String.join(",", tags);
        tail = (tail + 1) % buffer.length;
        count++;
        lock.notifyAll();
    }

    private byte[] extract(int i) {
        payloadBuffer.position(0);
        byte[] result = new byte[buffer.length];
        payloadBuffer.get(result, i * buffer.length / count, Math.min(buffer.length, (i + 1) * buffer.length / count - i * buffer.length / count));
        tagBuffer[i] = null;
        shiftHead();
        return result;
    }

    private void move(int i, TaggedCapacityBuffer destination) {
        payloadBuffer.position(i * buffer.length / count);
        byte[] payload = new byte[Math.min(buffer.length, (i + 1) * buffer.length / count - i * buffer.length / count)];
        payloadBuffer.get(payload);
        destination.payloadBuffer.put(payload);
        destination.tagBuffer[destination.tail] = tagBuffer[i];
        destination.tail = (destination.tail + 1) % buffer.length;
        tagBuffer[i] = null;
        shiftHead();
    }

    private void shiftHead() {
        payloadBuffer.position(head * buffer.length / count);
        byte[] temp = new byte[Math.min(buffer.length, (head + 1) * buffer.length / count - head * buffer.length / count)];
        payloadBuffer.get(temp);
        tail = (tail + 1) % buffer.length;
        head = (head + 1) % buffer.length;
        count--;
    }

    public static class Snapshot {
        private final int count;
        private final String[] tags;
        private final int capacity;
        private final boolean closed;

        public Snapshot(int count, String[] tags, int capacity, boolean closed) {
            this.count = count;
            this.tags = tags.clone();
            this.capacity = capacity;
            this.closed = closed;
        }

        public int getCount() {
            return count;
        }

        public String[] getTags() {
            return tags.clone();
        }

        public int getCapacity() {
            return capacity;
        }

        public boolean isClosed() {
            return closed;
        }
    }
}

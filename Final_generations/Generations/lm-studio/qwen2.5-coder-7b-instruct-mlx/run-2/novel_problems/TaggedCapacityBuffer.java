import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

@Message.ThreadSafe
class Message {
    @interface ThreadSafe {}

    String id;
    byte[] payload;
    String[] tags;
    int size;

    Message(String id, byte[] payload, String[] tags) {
        this.id = id;
        this.payload = payload;
        this.tags = tags;
        this.size = payload.length;
    }

    @Override
    public String toString() {
        return "Message{id='" + id + "', size=" + size + "}";
    }
}

@TaggedCapacityBuffer.ThreadSafe
class TaggedCapacityBuffer {
    @interface ThreadSafe {}

    private final byte[] buffer;
    private final int capacity;
    private volatile int occupancy = 0;
    private int head = 0;
    private final AtomicInteger nextId = new AtomicInteger(1);
    private final Object lock = new Object();

    TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("Capacity must be positive");
        this.capacity = capacity;
        this.buffer = new byte[capacity];
    }

    public synchronized int offer(byte[] payload, String[] tags) {
        if (payload == null || payload.length == 0) throw new IllegalArgumentException("Payload must not be empty");
        if (tags == null) throw new IllegalArgumentException("Tags must not be null");

        while (true) {
            synchronized (lock) {
                if (isFull()) {
                    evictOldestMessages();
                    continue;
                }
                break;
            }

            int id = nextId.getAndIncrement();
            Message message = new Message(String.valueOf(id), payload, tags);
            int tail = (head + occupancy) % capacity;
            insert(message, tail);

            return id;
        }
    }

    private synchronized void evictOldestMessages() {
        while (head < capacity && buffer[head] == 0) head = (head + 1) % capacity;
    }

    private synchronized boolean isFull() {
        return occupancy == capacity;
    }

    private void insert(Message message, int index) {
        System.arraycopy(message.payload, 0, buffer, index * 16, message.size);
        occupancy++;
        lock.notifyAll();
    }

    public synchronized void putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        while (true) {
            synchronized (lock) {
                if (!isFull()) break;
            }
            lock.wait();
        }

        offer(payload, tags);
    }

    public synchronized Message takeMatching(String tag) throws InterruptedException {
        while (true) {
            synchronized (lock) {
                if (head == capacity || buffer[head] != 0) break;
            }
            lock.wait();
        }

        int index = head / 16;
        Message message = new Message("M" + index, Arrays.copyOfRange(buffer, index * 16, (index + 1) * 16), null);
        buffer[index * 16] = 0;
        occupancy--;
        return message;
    }

    public synchronized boolean moveTo(TaggedCapacityBuffer destination, String tag) throws InterruptedException {
        if (this == destination) throw new IllegalArgumentException("Cannot move to the same buffer");

        while (true) {
            synchronized (lock) {
                if (head == capacity || buffer[head] != 0) break;
            }
            lock.wait();
        }

        int index = head / 16;
        Message message = new Message("M" + index, Arrays.copyOfRange(buffer, index * 16, (index + 1) * 16), null);
        buffer[index * 16] = 0;
        occupancy--;
        return destination.offer(message.payload, message.tags) != -1;
    }

    public synchronized void close() throws InterruptedException {
        while (occupancy > 0) lock.wait();
    }

    public synchronized Object[] snapshot() {
        return new Object[]{head, capacity, occupancy};
    }
}

@TaggedCapacityBuffer.ThreadSafe
public class TaggedCapacityBuffer {
    @interface ThreadSafe {}

    private final byte[] buffer;
    private final String[][] tagBuffer;
    private int head, tail, size, capacity;
    private boolean closed;

    public TaggedCapacityBuffer(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("Capacity must be positive");
        this.capacity = capacity;
        buffer = new byte[capacity];
        tagBuffer = new String[capacity][];
        head = tail = size = 0;
    }

    public long offer(byte[] payload, String[] tags, String[] evictionTags) {
        if (closed) throw new IllegalStateException("Buffer closed");
        if (payload == null || tags == null || payload.length != capacity) throw new IllegalArgumentException("Invalid input");
        long id = Math.abs(hash(payload));
        synchronized (this) {
            while (size == capacity && !evict(evictionTags)) {}
            if (closed) throw new IllegalStateException("Buffer closed");
            insert(id, payload, tags);
        }
        return id;
    }

    public void putBlocking(byte[] payload, String[] tags) throws InterruptedException {
        while (true) {
            try {
                offer(payload, tags, new String[0]);
                break;
            } catch (IllegalStateException e) {
                Thread.currentThread().wait();
                if (closed) throw new IllegalStateException("Buffer closed");
            }
        }
    }

    public byte[] takeMatching(String tag) throws InterruptedException {
        if (closed) return null;
        synchronized (this) {
            while (size == 0 && !Thread.currentThread().isInterrupted()) {
                wait();
            }
            if (closed) return null;
        }
        byte[] result = null;
        synchronized (this) {
            for (int i = head; i != tail; i = (i + 1) % capacity) {
                int index = (head + ((i - head + size) & (capacity - 1))) % capacity;
                if (hasTag(tagBuffer[index], tag)) {
                    result = buffer.clone();
                    System.arraycopy(buffer, index * capacity, result, 0, capacity);
                    remove(index);
                    return result;
                }
            }
        }
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        return null;
    }

    public boolean moveTo(TaggedCapacityBuffer destination, String tag) throws InterruptedException {
        if (closed || destination == this) return false;
        synchronized (this) {
            while (size > 0 && !Thread.currentThread().isInterrupted()) {
                wait();
            }
        }
        if (closed) return false;
        synchronized (this) {
            for (int i = head; i != tail; i = (i + 1) % capacity) {
                int index = (head + ((i - head + size) & (capacity - 1))) % capacity;
                if (hasTag(tagBuffer[index], tag)) {
                    byte[] payload = buffer.clone();
                    System.arraycopy(buffer, index * capacity, payload, 0, capacity);
                    remove(index);
                    synchronized (destination) {
                        destination.insert(Math.abs(hash(payload)), payload, tagBuffer[index]);
                    }
                    return true;
                }
            }
        }
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        return false;
    }

    public void close() {
        synchronized (this) {
            closed = true;
            notifyAll();
        }
    }

    public byte[] snapshot() {
        synchronized (this) {
            if (closed) return null;
            byte[][] result = new byte[size][];
            for (int i = head; i != tail; i = (i + 1) % capacity) {
                int index = (head + ((i - head + size) & (capacity - 1))) % capacity;
                result[i - head] = buffer.clone();
                System.arraycopy(buffer, index * capacity, result[i - head], 0, capacity);
            }
            return result;
        }
    }

    private boolean evict(String[] evictionTags) {
        for (int i = head; i != tail; i = (i + 1) % capacity) {
            int index = (head + ((i - head + size) & (capacity - 1))) % capacity;
            if (intersects(evictionTags, tagBuffer[index])) {
                remove(index);
                return true;
            }
        }
        return false;
    }

    private void insert(long id, byte[] payload, String[] tags) {
        buffer[tail * capacity] = (byte) (id & 0xFF);
        buffer[(tail + 1) * capacity] = (byte) ((id >> 8) & 0xFF);
        buffer[(tail + 2) * capacity] = (byte) ((id >> 16) & 0xFF);
        buffer[(tail + 3) * capacity] = (byte) ((id >> 24) & 0xFF);
        System.arraycopy(payload, 0, buffer, (tail + 4) * capacity, capacity);
        tagBuffer[tail] = tags.clone();
        tail = (tail + 1) % capacity;
        size++;
    }

    private void remove(int index) {
        System.arraycopy(buffer, (index + 1) * capacity, buffer, index * capacity, capacity);
        System.arraycopy(tagBuffer, index + 1, tagBuffer, index, tagBuffer.length - (index + 1));
        buffer[(head + size) * capacity] = 0;
        tagBuffer[head + size] = null;
        head++;
        size--;
        notifyAll();
    }

    private boolean hasTag(String[] tags, String tag) {
        return Arrays.asList(tags).contains(tag);
    }

    private boolean intersects(String[] tags1, String[] tags2) {
        for (String tag : tags1) {
            if (Arrays.asList(tags2).contains(tag)) return true;
        }
        return false;
    }

    private long hash(byte[] data) {
        long h = 0;
        for (byte b : data) {
            h = 31 * h + b;
        }
        return h;
    }
}

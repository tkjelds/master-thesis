@VerifiableMailbox.ThreadSafe
public class VerifiableMailbox {
    @interface ThreadSafe {}

    private final byte[] capacity;
    private final byte[][] messages;
    private final String[] strongValidators;
    private final String[] weakValidators;
    private volatile int head;
    private volatile int tail;
    private volatile long messageId;

    public VerifiableMailbox(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = new byte[capacity];
        this.messages = new byte[capacity][];
        this.strongValidators = new String[capacity];
        this.weakValidators = new String[capacity];
        this.head = 0;
        this.tail = 0;
        this.messageId = 0;
    }

    public long receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0 || content.length > capacity.length) {
            throw new IllegalArgumentException("Invalid content");
        }
        synchronized (this) {
            while (true) {
                byte[] existing = search(content);
                if (existing != null) {
                    return -1;
                }
                ensureCapacity(content.length);
                insert(content, draft);
                return messageId++;
            }
        }
    }

    private byte[] search(byte[] content) {
        for (int i = head; i != tail; i = (i + 1) % capacity.length) {
            if (messages[i] != null && Arrays.equals(content, messages[i])) {
                return messages[i];
            }
        }
        return null;
    }

    private void ensureCapacity(int required) {
        int remaining = capacity.length - (tail - head + capacity.length) % capacity.length;
        while (remaining < required) {
            pruneTail();
            remaining = capacity.length - (tail - head + capacity.length) % capacity.length;
        }
    }

    private void insert(byte[] content, boolean draft) {
        messages[tail] = Arrays.copyOf(content, content.length);
        strongValidators[tail] = draft ? "W-" + messageId : "S-" + messageId;
        weakValidators[tail] = draft ? "W-" + messageId : "S-" + messageId;
        tail = (tail + 1) % capacity.length;
    }

    private void pruneTail() {
        if (head == tail) {
            return;
        }
        messages[head] = null;
        strongValidators[head] = null;
        weakValidators[head] = null;
        head = (head + 1) % capacity.length;
    }

    public byte[] fetchIfMatch(long messageId, String validator) {
        if (messageId <= 0 || validator == null) {
            throw new IllegalArgumentException("Invalid messageId or validator");
        }
        synchronized (this) {
            for (int i = head; i != tail; i = (i + 1) % capacity.length) {
                if (this.messageId == messageId && (strongValidators[i].equals(validator) || weakValidators[i].equals(validator))) {
                    byte[] message = Arrays.copyOf(messages[i], messages[i].length);
                    return message;
                }
            }
            return null;
        }
    }

    public int prune(long throughId) {
        if (throughId < 0) {
            throw new IllegalArgumentException("Invalid throughId");
        }
        synchronized (this) {
            int count = 0;
            while ((head + count) % capacity.length != tail && this.messageId <= throughId) {
                int index = (head + count) % capacity.length;
                messages[index] = null;
                strongValidators[index] = null;
                weakValidators[index] = null;
                count++;
            }
            head = (head + count) % capacity.length;
            return count;
        }
    }

    public Object[] snapshotHeader() {
        synchronized (this) {
            int count = 0;
            for (int i = head; i != tail; i = (i + 1) % capacity.length) {
                if (messages[i] != null) {
                    count++;
                }
            }
            byte[][] snapshotMessages = new byte[count][];
            String[] snapshotStrongValidators = new String[count];
            String[] snapshotWeakValidators = new String[count];
            int j = 0;
            for (int i = head; i != tail; i = (i + 1) % capacity.length) {
                if (messages[i] != null) {
                    snapshotMessages[j] = Arrays.copyOf(messages[i], messages[i].length);
                    snapshotStrongValidators[j] = strongValidators[i];
                    snapshotWeakValidators[j] = weakValidators[i];
                    j++;
                }
            }
            return new Object[]{capacity.length, count, Arrays.copyOfRange(messages, head, tail), snapshotStrongValidators, snapshotWeakValidators};
        }
    }
}

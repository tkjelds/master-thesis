@VerifiableMailbox.ThreadSafe
public class VerifiableMailbox {
    @interface ThreadSafe {}

    private final byte[] storage;
    private final int capacity;
    private int occupancy = 0;
    private long nextId = 1;
    private final Object lock = new Object();

    public VerifiableMailbox(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("Capacity must be positive");
        this.capacity = capacity;
        storage = new byte[capacity];
    }

    public long receive(byte[] content, boolean draft) {
        synchronized (lock) {
            if (content == null || content.length == 0 || content.length > capacity) return -1;

            for (int i = 0, j = 0, k; i < capacity; ) {
                for (k = storage[i]; j < content.length && k == content[j]; i++, k = storage[i], j++);
                if (j == content.length) return -1;
            }

            while (storage[0] > 0 && storage[0] + content.length > capacity) {
                for (int i = 1, j = 0; i < storage.length; i++) {
                    if (storage[i] > 0) {
                        System.arraycopy(storage, j + 1, storage, j, i - j);
                        j = i;
                    }
                }
                occupancy -= storage[0];
            }

            if (nextId >= Integer.MAX_VALUE) throw new IllegalStateException("ID exhaustion");
            long messageId = nextId++;

            if (draft) {
                for (int i = 0; i < content.length; i++) storage[i] = content[i];
                occupancy += content.length;
            } else {
                for (int i = 0; i < content.length; i++) storage[i] = (byte) (content[i] ^ 1);
                occupancy += content.length;
            }

            return messageId;
        }
    }

    public byte[] fetchIfMatch(long messageId, String validator) {
        synchronized (lock) {
            if (messageId <= 0 || validator == null) return null;

            for (int i = 0, j; i < capacity; ) {
                for (j = storage[i]; j > 0; i++, j--) {
                    if ((draft && validator.equals("W-" + messageId)) || (!draft && validator.equals("S-" + messageId))) {
                        byte[] message = new byte[storage[i]];
                        System.arraycopy(storage, i + 1, message, 0, storage[i]);
                        return message;
                    }
                }
            }

            return null;
        }
    }

    public int prune(long throughId) {
        synchronized (lock) {
            if (throughId < 0) return 0;

            int removed = 0;
            for (int i = 0, j; i < capacity; ) {
                for (j = storage[i]; j > 0; i++, j--) {
                    if (storage[0] <= throughId) {
                        removed += storage[i];
                        storage[i] = 0;
                    } else break;
                }
            }

            occupancy -= removed;
            return removed;
        }
    }

    public Object[] snapshotHeader() {
        synchronized (lock) {
            byte[] header = new byte[1];
            header[0] = 0;
            return new Object[]{
                capacity,
                occupancy,
                header.clone(),
                header.clone()
            };
        }
    }
}

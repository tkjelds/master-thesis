@ThermostaticCircuitStream.ThreadSafe
public class ThermostaticCircuitStream {
    @interface ThreadSafe {}

    public enum Mode {
        NOMINAL,
        OVERHEATED,
        CLOSED
    }

    public static final class Snapshot {
        public final byte[] storage;
        public final int cursor;
        public final long heat;
        public final long threshold;
        public final Mode mode;

        private Snapshot(byte[] storage, int cursor, long heat, long threshold, Mode mode) {
            this.storage = storage;
            this.cursor = cursor;
            this.heat = heat;
            this.threshold = threshold;
            this.mode = mode;
        }
    }

    private final Object lock = new Object();
    private byte[] storage = new byte[0];
    private int size;
    private int cursor;
    private long heat;
    private long threshold;
    private Mode mode = Mode.NOMINAL;

    public ThermostaticCircuitStream(long heatThreshold) {
        if (heatThreshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }
        threshold = heatThreshold;
    }

    public void writeWhenCool(byte[] data) throws InterruptedException {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("data must not be null or empty");
        }

        byte[] payload = new byte[data.length];
        for (int i = 0; i < data.length; i++) {
            payload[i] = data[i];
        }

        synchronized (lock) {
            while (true) {
                if (mode == Mode.CLOSED) {
                    throw new IllegalStateException("stream is closed");
                }
                if ((long) payload.length > threshold) {
                    throw new IllegalArgumentException("payload exceeds threshold");
                }
                if (mode == Mode.NOMINAL && heat <= threshold - payload.length) {
                    append(payload);
                    heat += payload.length;
                    updateMode();
                    lock.notifyAll();
                    return;
                }
                lock.wait();
            }
        }
    }

    public byte[] readWhenReady(int maxBytes) throws InterruptedException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }

        synchronized (lock) {
            while (true) {
                boolean hasUnreadBytes = cursor < size;
                if (hasUnreadBytes && (mode == Mode.NOMINAL || mode == Mode.CLOSED)) {
                    int count = size - cursor;
                    if (count > maxBytes) {
                        count = maxBytes;
                    }
                    byte[] result = new byte[count];
                    for (int i = 0; i < count; i++) {
                        result[i] = storage[cursor + i];
                    }
                    cursor += count;
                    return result;
                }
                if (mode == Mode.CLOSED) {
                    return null;
                }
                lock.wait();
            }
        }
    }

    public void cool(long amount) {
        synchronized (lock) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("stream is closed");
            }
            if (amount < 0) {
                throw new IllegalArgumentException("cooling amount must not be negative");
            }
            heat = amount >= heat ? 0 : heat - amount;
            updateMode();
            lock.notifyAll();
        }
    }

    public void setThreshold(long newThreshold) {
        synchronized (lock) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("stream is closed");
            }
            if (newThreshold <= 0) {
                throw new IllegalArgumentException("threshold must be positive");
            }
            threshold = newThreshold;
            updateMode();
            lock.notifyAll();
        }
    }

    public void close() {
        synchronized (lock) {
            mode = Mode.CLOSED;
            lock.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            byte[] copy = new byte[size];
            for (int i = 0; i < size; i++) {
                copy[i] = storage[i];
            }
            return new Snapshot(copy, cursor, heat, threshold, mode);
        }
    }

    private void append(byte[] payload) {
        long requiredLong = (long) size + payload.length;
        if (requiredLong > Integer.MAX_VALUE) {
            throw new OutOfMemoryError("stream storage capacity exceeded");
        }
        int required = (int) requiredLong;

        if (required > storage.length) {
            int newCapacity = storage.length == 0 ? 1 : storage.length;
            while (newCapacity < required) {
                if (newCapacity > Integer.MAX_VALUE / 2) {
                    newCapacity = Integer.MAX_VALUE;
                } else {
                    newCapacity *= 2;
                }
            }
            byte[] expanded = new byte[newCapacity];
            for (int i = 0; i < size; i++) {
                expanded[i] = storage[i];
            }
            storage = expanded;
        }

        for (int i = 0; i < payload.length; i++) {
            storage[size + i] = payload[i];
        }
        size = required;
    }

    private void updateMode() {
        if (mode != Mode.CLOSED) {
            mode = heat >= threshold ? Mode.OVERHEATED : Mode.NOMINAL;
        }
    }
}

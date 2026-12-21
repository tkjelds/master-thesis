@ThermostaticCircuitStream.ThreadSafe
public final class ThermostaticCircuitStream {
    @interface ThreadSafe {}

    public enum Mode {
        NOMINAL,
        OVERHEATED,
        CLOSED
    }

    public static final class Snapshot {
        public final byte[] storage;
        public final long cursor;
        public final long heat;
        public final long threshold;
        public final Mode mode;

        private Snapshot(byte[] storage, long cursor, long heat, long threshold, Mode mode) {
            this.storage = storage;
            this.cursor = cursor;
            this.heat = heat;
            this.threshold = threshold;
            this.mode = mode;
        }
    }

    private byte[] storage = new byte[0];
    private int storageLength;
    private int readCursor;
    private long heat;
    private long threshold;
    private Mode mode = Mode.NOMINAL;

    public ThermostaticCircuitStream(long heatThreshold) {
        if (heatThreshold <= 0) {
            throw new IllegalArgumentException("Threshold must be positive");
        }
        threshold = heatThreshold;
    }

    public void writeWhenCool(byte[] data) throws InterruptedException {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("Data must not be null or empty");
        }

        byte[] copy = new byte[data.length];
        for (int i = 0; i < data.length; i++) {
            copy[i] = data[i];
        }

        synchronized (this) {
            while (true) {
                if (mode == Mode.CLOSED) {
                    throw new IllegalStateException("Stream is closed");
                }
                if (copy.length > threshold) {
                    throw new IllegalArgumentException("Payload exceeds threshold");
                }
                if (mode == Mode.NOMINAL && copy.length <= threshold - heat) {
                    append(copy);
                    heat += copy.length;
                    updateMode();
                    notifyAll();
                    return;
                }
                wait();
            }
        }
    }

    public byte[] readWhenReady(int maxBytes) throws InterruptedException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }

        synchronized (this) {
            while (true) {
                int unread = storageLength - readCursor;
                if (unread > 0 && (mode == Mode.CLOSED || mode == Mode.NOMINAL)) {
                    int count = unread < maxBytes ? unread : maxBytes;
                    byte[] result = new byte[count];
                    for (int i = 0; i < count; i++) {
                        result[i] = storage[readCursor + i];
                    }
                    readCursor += count;
                    return result;
                }
                if (mode == Mode.CLOSED) {
                    return null;
                }
                wait();
            }
        }
    }

    public void cool(long amount) {
        synchronized (this) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("Stream is closed");
            }
            if (amount < 0) {
                throw new IllegalArgumentException("Cooling amount must not be negative");
            }
            heat = amount >= heat ? 0 : heat - amount;
            updateMode();
            notifyAll();
        }
    }

    public void setThreshold(long newThreshold) {
        synchronized (this) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("Stream is closed");
            }
            if (newThreshold <= 0) {
                throw new IllegalArgumentException("Threshold must be positive");
            }
            threshold = newThreshold;
            updateMode();
            notifyAll();
        }
    }

    public void close() {
        synchronized (this) {
            if (mode != Mode.CLOSED) {
                mode = Mode.CLOSED;
                notifyAll();
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (this) {
            byte[] copy = new byte[storageLength];
            for (int i = 0; i < storageLength; i++) {
                copy[i] = storage[i];
            }
            return new Snapshot(copy, readCursor, heat, threshold, mode);
        }
    }

    private void append(byte[] data) {
        long required = (long) storageLength + data.length;
        if (required > Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Stream storage is too large");
        }

        if (required > storage.length) {
            long capacity = storage.length == 0 ? 1 : storage.length;
            while (capacity < required) {
                capacity = capacity > Integer.MAX_VALUE / 2L
                        ? Integer.MAX_VALUE
                        : capacity * 2;
            }
            byte[] expanded = new byte[(int) capacity];
            for (int i = 0; i < storageLength; i++) {
                expanded[i] = storage[i];
            }
            for (int i = 0; i < data.length; i++) {
                expanded[storageLength + i] = data[i];
            }
            storage = expanded;
        } else {
            for (int i = 0; i < data.length; i++) {
                storage[storageLength + i] = data[i];
            }
        }
        storageLength += data.length;
    }

    private void updateMode() {
        mode = heat >= threshold ? Mode.OVERHEATED : Mode.NOMINAL;
    }
}

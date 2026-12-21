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

    private byte[] storage = new byte[0];
    private int size;
    private int cursor;
    private long heat;
    private long threshold;
    private Mode mode = Mode.NOMINAL;

    public ThermostaticCircuitStream(long threshold) {
        if (threshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }
        this.threshold = threshold;
    }

    public void writeWhenCool(byte[] data) throws InterruptedException {
        if (data == null) {
            throw new IllegalArgumentException("data must not be null");
        }
        if (data.length == 0) {
            throw new IllegalArgumentException("data must not be empty");
        }

        byte[] copy = data.clone();

        synchronized (this) {
            while (true) {
                if (mode == Mode.CLOSED) {
                    throw new IllegalStateException("stream is closed");
                }
                if ((long) copy.length > threshold) {
                    throw new IllegalArgumentException("payload exceeds threshold");
                }
                if (heat < threshold && (long) copy.length <= threshold - heat) {
                    ensureCapacity(copy.length);
                    System.arraycopy(copy, 0, storage, size, copy.length);
                    size += copy.length;
                    heat += copy.length;
                    recomputeMode();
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
                if (cursor < size && (mode == Mode.CLOSED || mode == Mode.NOMINAL)) {
                    int count = Math.min(maxBytes, size - cursor);
                    byte[] result = new byte[count];
                    System.arraycopy(storage, cursor, result, 0, count);
                    cursor += count;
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
                throw new IllegalStateException("stream is closed");
            }
            if (amount < 0) {
                throw new IllegalArgumentException("cooling amount must not be negative");
            }
            heat = amount >= heat ? 0 : heat - amount;
            recomputeMode();
            notifyAll();
        }
    }

    public void setThreshold(long threshold) {
        synchronized (this) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("stream is closed");
            }
            if (threshold <= 0) {
                throw new IllegalArgumentException("threshold must be positive");
            }
            this.threshold = threshold;
            recomputeMode();
            notifyAll();
        }
    }

    public void close() {
        synchronized (this) {
            mode = Mode.CLOSED;
            notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (this) {
            byte[] copy = new byte[size];
            System.arraycopy(storage, 0, copy, 0, size);
            return new Snapshot(copy, cursor, heat, threshold, mode);
        }
    }

    private void recomputeMode() {
        mode = heat >= threshold ? Mode.OVERHEATED : Mode.NOMINAL;
    }

    private void ensureCapacity(int additionalBytes) {
        if (additionalBytes > Integer.MAX_VALUE - size) {
            throw new OutOfMemoryError("stream storage exceeds maximum array size");
        }

        int required = size + additionalBytes;
        if (required <= storage.length) {
            return;
        }

        int capacity = storage.length == 0 ? 16 : storage.length;
        while (capacity < required) {
            if (capacity > Integer.MAX_VALUE / 2) {
                capacity = required;
                break;
            }
            capacity *= 2;
        }

        byte[] expanded = new byte[capacity];
        System.arraycopy(storage, 0, expanded, 0, size);
        storage = expanded;
    }
}

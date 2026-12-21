@ThermostaticCircuitStream.ThreadSafe
public final class ThermostaticCircuitStream {
    @interface ThreadSafe {}

    public enum Mode {
        NOMINAL,
        OVERHEATED,
        CLOSED
    }

    public static final class Snapshot {
        private final byte[] storage;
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

        public byte[] getStorage() {
            return copyOf(storage, storage.length);
        }

        public int getCursor() {
            return cursor;
        }

        public long getHeat() {
            return heat;
        }

        public long getThreshold() {
            return threshold;
        }

        public Mode getMode() {
            return mode;
        }
    }

    private final Object state = new Object();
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
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("data must not be null or empty");
        }

        byte[] payload = copyOf(data, data.length);

        synchronized (state) {
            while (true) {
                if (mode == Mode.CLOSED) {
                    throw new IllegalStateException("stream is closed");
                }
                if ((long) payload.length > threshold) {
                    throw new IllegalArgumentException("payload exceeds threshold");
                }

                if (mode == Mode.NOMINAL
                        && (long) payload.length <= threshold - heat) {
                    append(payload);
                    heat += payload.length;
                    recomputeMode();
                    state.notifyAll();
                    return;
                }

                state.wait();
            }
        }
    }

    public byte[] readWhenReady(int maxBytes) throws InterruptedException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }

        synchronized (state) {
            while (true) {
                int unread = size - cursor;

                if (mode == Mode.CLOSED) {
                    if (unread == 0) {
                        return null;
                    }
                    return consume(maxBytes, unread);
                }

                if (unread > 0 && mode == Mode.NOMINAL) {
                    return consume(maxBytes, unread);
                }

                state.wait();
            }
        }
    }

    public void cool(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("cooling amount must not be negative");
        }

        synchronized (state) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("stream is closed");
            }
            heat = amount >= heat ? 0 : heat - amount;
            recomputeMode();
            state.notifyAll();
        }
    }

    public void setThreshold(long threshold) {
        if (threshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }

        synchronized (state) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("stream is closed");
            }
            this.threshold = threshold;
            recomputeMode();
            state.notifyAll();
        }
    }

    public void close() {
        synchronized (state) {
            mode = Mode.CLOSED;
            state.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (state) {
            return new Snapshot(copyOf(storage, size), cursor, heat, threshold, mode);
        }
    }

    private void append(byte[] payload) {
        long requiredLong = (long) size + payload.length;
        if (requiredLong > Integer.MAX_VALUE) {
            throw new OutOfMemoryError("stream storage is too large");
        }

        int required = (int) requiredLong;
        if (required > storage.length) {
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
            System.arraycopy(payload, 0, expanded, size, payload.length);
            storage = expanded;
        } else {
            System.arraycopy(payload, 0, storage, size, payload.length);
        }
        size = required;
    }

    private byte[] consume(int maxBytes, int unread) {
        int count = Math.min(maxBytes, unread);
        byte[] result = copyOf(storage, cursor, count);
        cursor += count;
        state.notifyAll();
        return result;
    }

    private void recomputeMode() {
        mode = heat >= threshold ? Mode.OVERHEATED : Mode.NOMINAL;
    }

    private static byte[] copyOf(byte[] source, int length) {
        byte[] result = new byte[length];
        System.arraycopy(source, 0, result, 0, length);
        return result;
    }

    private static byte[] copyOf(byte[] source, int offset, int length) {
        byte[] result = new byte[length];
        System.arraycopy(source, offset, result, 0, length);
        return result;
    }
}

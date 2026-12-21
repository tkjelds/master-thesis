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

        private Snapshot(byte[] storage, int cursor, long heat,
                         long threshold, Mode mode) {
            this.storage = storage;
            this.cursor = cursor;
            this.heat = heat;
            this.threshold = threshold;
            this.mode = mode;
        }
    }

    private final Object monitor = new Object();
    private byte[] storage = new byte[0];
    private int size;
    private int cursor;
    private long heat;
    private long threshold;
    private Mode mode = Mode.NOMINAL;

    public ThermostaticCircuitStream(long threshold) {
        if (threshold <= 0) {
            throw new IllegalArgumentException("Threshold must be positive");
        }
        this.threshold = threshold;
    }

    public void writeWhenCool(byte[] data) throws InterruptedException {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("Data must be nonempty");
        }

        byte[] copy = new byte[data.length];
        for (int i = 0; i < data.length; i++) {
            copy[i] = data[i];
        }

        synchronized (monitor) {
            while (true) {
                if (mode == Mode.CLOSED) {
                    throw new IllegalStateException("Stream is closed");
                }
                if ((long) copy.length > threshold) {
                    throw new IllegalArgumentException(
                            "Payload exceeds the current threshold");
                }
                if (mode == Mode.NOMINAL
                        && (long) copy.length <= threshold - heat) {
                    break;
                }
                monitor.wait();
            }

            long required = (long) size + copy.length;
            if (required > 2147483647L) {
                throw new OutOfMemoryError("Storage exceeds array capacity");
            }

            if (required > storage.length) {
                long capacity = (long) storage.length * 2;
                if (capacity < 16) {
                    capacity = 16;
                }
                if (capacity < required) {
                    capacity = required;
                }
                if (capacity > 2147483647L) {
                    capacity = 2147483647L;
                }

                byte[] expanded = new byte[(int) capacity];
                for (int i = 0; i < size; i++) {
                    expanded[i] = storage[i];
                }
                for (int i = 0; i < copy.length; i++) {
                    expanded[size + i] = copy[i];
                }
                storage = expanded;
            } else {
                for (int i = 0; i < copy.length; i++) {
                    storage[size + i] = copy[i];
                }
            }

            size = (int) required;
            heat += copy.length;
            recomputeMode();
            monitor.notifyAll();
        }
    }

    public byte[] readWhenReady(int maxBytes) throws InterruptedException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }

        synchronized (monitor) {
            while (true) {
                if (mode == Mode.CLOSED) {
                    if (cursor == size) {
                        return null;
                    }
                    break;
                }
                if (cursor < size && mode == Mode.NOMINAL) {
                    break;
                }
                monitor.wait();
            }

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
    }

    public void cool(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Cooling amount cannot be negative");
        }

        synchronized (monitor) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("Stream is closed");
            }
            heat = amount >= heat ? 0 : heat - amount;
            recomputeMode();
            monitor.notifyAll();
        }
    }

    public void setThreshold(long threshold) {
        if (threshold <= 0) {
            throw new IllegalArgumentException("Threshold must be positive");
        }

        synchronized (monitor) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("Stream is closed");
            }
            this.threshold = threshold;
            recomputeMode();
            monitor.notifyAll();
        }
    }

    public void close() {
        synchronized (monitor) {
            mode = Mode.CLOSED;
            monitor.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            byte[] copy = new byte[size];
            for (int i = 0; i < size; i++) {
                copy[i] = storage[i];
            }
            return new Snapshot(copy, cursor, heat, threshold, mode);
        }
    }

    private void recomputeMode() {
        mode = heat >= threshold ? Mode.OVERHEATED : Mode.NOMINAL;
    }
}

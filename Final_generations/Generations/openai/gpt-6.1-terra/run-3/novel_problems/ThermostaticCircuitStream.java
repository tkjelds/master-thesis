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
            throw new IllegalArgumentException("threshold must be positive");
        }
        this.threshold = threshold;
    }

    public void writeWhenCool(byte[] data) throws InterruptedException {
        synchronized (monitor) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("stream is closed");
            }
            if (data == null || data.length == 0) {
                throw new IllegalArgumentException("data must be nonempty");
            }
            if ((long) data.length > threshold) {
                throw new IllegalArgumentException("payload exceeds threshold");
            }
        }

        byte[] copy = new byte[data.length];
        System.arraycopy(data, 0, copy, 0, data.length);

        synchronized (monitor) {
            while (true) {
                if (mode == Mode.CLOSED) {
                    throw new IllegalStateException("stream is closed");
                }
                if ((long) copy.length > threshold) {
                    throw new IllegalArgumentException("payload exceeds threshold");
                }
                if (mode == Mode.NOMINAL
                        && (long) copy.length <= threshold - heat) {
                    break;
                }
                monitor.wait();
            }

            long required = (long) size + copy.length;
            if (required > Integer.MAX_VALUE) {
                throw new OutOfMemoryError("stream storage is too large");
            }

            if (required > storage.length) {
                long expanded = storage.length == 0
                        ? 16L : (long) storage.length * 2L;
                if (expanded < required) {
                    expanded = required;
                }
                if (expanded > Integer.MAX_VALUE) {
                    expanded = Integer.MAX_VALUE;
                }
                byte[] replacement = new byte[(int) expanded];
                System.arraycopy(storage, 0, replacement, 0, size);
                System.arraycopy(copy, 0, replacement, size, copy.length);
                storage = replacement;
            } else {
                System.arraycopy(copy, 0, storage, size, copy.length);
            }

            size = (int) required;
            heat += copy.length;
            mode = heat >= threshold ? Mode.OVERHEATED : Mode.NOMINAL;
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
                if (mode == Mode.NOMINAL && cursor < size) {
                    break;
                }
                monitor.wait();
            }

            int available = size - cursor;
            int count = available < maxBytes ? available : maxBytes;
            byte[] result = new byte[count];
            System.arraycopy(storage, cursor, result, 0, count);
            cursor += count;
            return result;
        }
    }

    public void cool(long amount) {
        synchronized (monitor) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("stream is closed");
            }
            if (amount < 0) {
                throw new IllegalArgumentException("amount must be nonnegative");
            }
            heat = amount >= heat ? 0 : heat - amount;
            mode = heat >= threshold ? Mode.OVERHEATED : Mode.NOMINAL;
            monitor.notifyAll();
        }
    }

    public void setThreshold(long threshold) {
        synchronized (monitor) {
            if (mode == Mode.CLOSED) {
                throw new IllegalStateException("stream is closed");
            }
            if (threshold <= 0) {
                throw new IllegalArgumentException("threshold must be positive");
            }
            this.threshold = threshold;
            mode = heat >= threshold ? Mode.OVERHEATED : Mode.NOMINAL;
            monitor.notifyAll();
        }
    }

    public void close() {
        synchronized (monitor) {
            if (mode != Mode.CLOSED) {
                mode = Mode.CLOSED;
                monitor.notifyAll();
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            byte[] copy = new byte[size];
            System.arraycopy(storage, 0, copy, 0, size);
            return new Snapshot(copy, cursor, heat, threshold, mode);
        }
    }
}

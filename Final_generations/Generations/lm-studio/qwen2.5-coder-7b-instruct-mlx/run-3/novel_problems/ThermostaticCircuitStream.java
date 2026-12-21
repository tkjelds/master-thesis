@ThermostaticCircuitStream.ThreadSafe
public class ThermostaticCircuitStream {
    @interface ThreadSafe {}

    private byte[] storage;
    private int cursor;
    private long heat;
    private long threshold;
    private Mode mode;

    public enum Mode {
        NOMINAL, OVERHEATED, CLOSED
    }

    public ThermostaticCircuitStream(long initialThreshold) {
        if (initialThreshold <= 0) throw new IllegalArgumentException("Threshold must be positive");
        this.threshold = initialThreshold;
        this.storage = new byte[1024]; // Initial capacity
        this.cursor = 0;
        this.heat = 0;
        this.mode = Mode.NOMINAL;
    }

    public synchronized void writeWhenCool(byte[] data) throws InterruptedException {
        while (mode == Mode.OVERHEATED || (heat + data.length > threshold)) {
            wait();
        }
        if (mode == Mode.CLOSED) throw new IllegalStateException("Stream is closed");
        byte[] newData = new byte[data.length];
        System.arraycopy(data, 0, newData, 0, data.length);
        int newLength = heat + newData.length;
        if (newLength > storage.length) {
            byte[] newStorage = new byte[Math.max(storage.length * 2, newLength)];
            System.arraycopy(storage, 0, newStorage, 0, cursor);
            storage = newStorage;
        }
        System.arraycopy(newData, 0, storage, cursor, newData.length);
        cursor += newData.length;
        heat = newLength;
        if (heat >= threshold) mode = Mode.OVERHEATED;
        notifyAll();
    }

    public synchronized byte[] readWhenReady(int maxBytes) throws InterruptedException {
        while (cursor == 0 || mode != Mode.NOMINAL) {
            wait();
        }
        if (mode == Mode.CLOSED) return null;
        int bytesRead = Math.min(maxBytes, cursor);
        byte[] result = new byte[bytesRead];
        System.arraycopy(storage, 0, result, 0, bytesRead);
        System.arraycopy(storage, bytesRead, storage, 0, cursor - bytesRead);
        cursor -= bytesRead;
        return result;
    }

    public synchronized void cool(long amount) {
        if (amount < 0 || mode == Mode.CLOSED) return;
        heat -= amount;
        if (heat < 0) heat = 0;
        mode = heat >= threshold ? Mode.OVERHEATED : Mode.NOMINAL;
        notifyAll();
    }

    public synchronized void setThreshold(long threshold) {
        if (threshold <= 0 || mode == Mode.CLOSED) return;
        this.threshold = threshold;
        mode = heat >= threshold ? Mode.OVERHEATED : Mode.NOMINAL;
        notifyAll();
    }

    public synchronized void close() {
        mode = Mode.CLOSED;
        notifyAll();
    }

    public synchronized Snapshot snapshot() {
        return new Snapshot(storage, cursor, heat, threshold, mode);
    }

    public static class Snapshot {
        private final byte[] storage;
        private final int cursor;
        private final long heat;
        private final long threshold;
        private final Mode mode;

        public Snapshot(byte[] storage, int cursor, long heat, long threshold, Mode mode) {
            this.storage = storage;
            this.cursor = cursor;
            this.heat = heat;
            this.threshold = threshold;
            this.mode = mode;
        }

        public byte[] getStorage() {
            return storage;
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
}

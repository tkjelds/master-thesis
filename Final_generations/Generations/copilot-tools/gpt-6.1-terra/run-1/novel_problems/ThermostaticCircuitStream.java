@ThermostaticCircuitStream.ThreadSafe
public class ThermostaticCircuitStream {
    @interface ThreadSafe {}

    public enum Mode {
        NOMINAL, OVERHEATED, CLOSED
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

    private static final class Node {
        final byte[] data;
        volatile Node next;

        Node(byte[] data) {
            this.data = data;
        }
    }

    private static final class State {
        final Node head;
        final Node tail;
        final int size;
        final long heat;
        final long threshold;
        final Mode mode;

        State(Node head, Node tail, int size, long heat,
              long threshold, Mode mode) {
            this.head = head;
            this.tail = tail;
            this.size = size;
            this.heat = heat;
            this.threshold = threshold;
            this.mode = mode;
        }
    }

    private final Object writeMonitor = new Object();
    private final Object readMonitor = new Object();
    private volatile State state;

    // These fields are guarded by readMonitor.
    private int cursor;
    private Node cursorNode;
    private int cursorOffset;

    public ThermostaticCircuitStream(long threshold) {
        if (threshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }
        state = new State(null, null, 0, 0, threshold, Mode.NOMINAL);
    }

    public void writeWhenCool(byte[] data) throws InterruptedException {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("data must not be null or empty");
        }

        Node node = new Node(data.clone());
        synchronized (writeMonitor) {
            State current;
            while (true) {
                current = state;
                if (current.mode == Mode.CLOSED) {
                    throw new IllegalStateException("stream is closed");
                }
                if ((long) node.data.length > current.threshold) {
                    throw new IllegalArgumentException("payload exceeds threshold");
                }
                if (current.mode == Mode.NOMINAL
                        && current.heat <= current.threshold - node.data.length) {
                    break;
                }
                writeMonitor.wait();
            }

            if (node.data.length > Integer.MAX_VALUE - current.size) {
                throw new IllegalStateException("storage exceeds array size limit");
            }

            long newHeat = current.heat + node.data.length;
            Mode newMode = newHeat >= current.threshold
                    ? Mode.OVERHEATED : Mode.NOMINAL;
            State updated = new State(
                    current.head == null ? node : current.head,
                    node,
                    current.size + node.data.length,
                    newHeat,
                    current.threshold,
                    newMode);

            if (current.tail != null) {
                current.tail.next = node;
            }
            state = updated;
            notifyReaders();
        }
    }

    public byte[] readWhenReady(int maxBytes) throws InterruptedException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }

        synchronized (readMonitor) {
            State current;
            while (true) {
                current = state;
                if (cursor < current.size
                        && (current.mode == Mode.NOMINAL
                            || current.mode == Mode.CLOSED)) {
                    break;
                }
                if (current.mode == Mode.CLOSED) {
                    return null;
                }
                readMonitor.wait();
            }

            int count = current.size - cursor;
            if (count > maxBytes) {
                count = maxBytes;
            }
            byte[] result = new byte[count];
            Node node = cursorNode == null ? current.head : cursorNode;
            int offset = cursorOffset;
            int copied = 0;

            while (copied < count) {
                if (offset == node.data.length) {
                    node = node.next;
                    offset = 0;
                }
                int part = node.data.length - offset;
                if (part > count - copied) {
                    part = count - copied;
                }
                System.arraycopy(node.data, offset, result, copied, part);
                copied += part;
                offset += part;
            }

            cursor += count;
            cursorNode = node;
            cursorOffset = offset;
            return result;
        }
    }

    public void cool(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("amount must not be negative");
        }

        synchronized (writeMonitor) {
            State current = state;
            if (current.mode == Mode.CLOSED) {
                throw new IllegalStateException("stream is closed");
            }
            long newHeat = amount >= current.heat ? 0 : current.heat - amount;
            Mode newMode = newHeat >= current.threshold
                    ? Mode.OVERHEATED : Mode.NOMINAL;
            state = new State(current.head, current.tail, current.size,
                    newHeat, current.threshold, newMode);
            writeMonitor.notifyAll();
            notifyReaders();
        }
    }

    public void setThreshold(long threshold) {
        if (threshold <= 0) {
            throw new IllegalArgumentException("threshold must be positive");
        }

        synchronized (writeMonitor) {
            State current = state;
            if (current.mode == Mode.CLOSED) {
                throw new IllegalStateException("stream is closed");
            }
            Mode newMode = current.heat >= threshold
                    ? Mode.OVERHEATED : Mode.NOMINAL;
            state = new State(current.head, current.tail, current.size,
                    current.heat, threshold, newMode);
            writeMonitor.notifyAll();
            notifyReaders();
        }
    }

    public void close() {
        synchronized (writeMonitor) {
            State current = state;
            if (current.mode != Mode.CLOSED) {
                state = new State(current.head, current.tail, current.size,
                        current.heat, current.threshold, Mode.CLOSED);
                writeMonitor.notifyAll();
                notifyReaders();
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (readMonitor) {
            State current = state;
            byte[] copy = new byte[current.size];
            Node node = current.head;
            int offset = 0;
            while (offset < copy.length) {
                int count = node.data.length;
                if (count > copy.length - offset) {
                    count = copy.length - offset;
                }
                System.arraycopy(node.data, 0, copy, offset, count);
                offset += count;
                node = node.next;
            }
            return new Snapshot(copy, cursor, current.heat,
                    current.threshold, current.mode);
        }
    }

    private void notifyReaders() {
        synchronized (readMonitor) {
            readMonitor.notifyAll();
        }
    }
}

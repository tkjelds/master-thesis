interface ChunkSource {
    byte[] read();
    void close();
}

interface CompletionListener {
    void complete(HarmonicBufferedStream.Result result);
}

@HarmonicBufferedStream.ThreadSafe
public class HarmonicBufferedStream {
    @interface ThreadSafe {}

    public enum State {
        OPEN,
        READING,
        COMPLETING,
        CLOSED,
        FAILED
    }

    public static final class Snapshot {
        private final byte[] buffer;
        private final long byteCount;
        private final int phase;
        private final State state;

        private Snapshot(byte[] buffer, long byteCount, int phase, State state) {
            this.buffer = buffer;
            this.byteCount = byteCount;
            this.phase = phase;
            this.state = state;
        }

        public byte[] buffer() {
            return copyOf(buffer);
        }

        public byte[] getBuffer() {
            return buffer();
        }

        public long byteCount() {
            return byteCount;
        }

        public long getByteCount() {
            return byteCount;
        }

        public int phase() {
            return phase;
        }

        public int getPhase() {
            return phase;
        }

        public State state() {
            return state;
        }

        public State getState() {
            return state;
        }
    }

    public static final class Result {
        private final byte[] buffer;
        private final long byteCount;
        private final int phase;
        private final RuntimeException failure;

        private Result(byte[] buffer, long byteCount, int phase, RuntimeException failure) {
            this.buffer = buffer;
            this.byteCount = byteCount;
            this.phase = phase;
            this.failure = failure;
        }

        public byte[] buffer() {
            return copyOf(buffer);
        }

        public byte[] getBuffer() {
            return buffer();
        }

        public long byteCount() {
            return byteCount;
        }

        public long getByteCount() {
            return byteCount;
        }

        public int phase() {
            return phase;
        }

        public int getPhase() {
            return phase;
        }

        public RuntimeException failure() {
            return failure;
        }

        public RuntimeException getFailure() {
            return failure;
        }
    }

    private final Object stateMonitor = new Object();

    private ChunkSource source;
    private CompletionListener listener;

    private byte[] buffer = new byte[0];
    private long byteCount;
    private int phase;
    private State state = State.OPEN;
    private boolean closeRequested;
    private RuntimeException failure;

    public HarmonicBufferedStream(ChunkSource source, CompletionListener listener) {
        if (source == null) {
            throw new NullPointerException("source");
        }
        if (listener == null) {
            throw new NullPointerException("listener");
        }
        this.source = source;
        this.listener = listener;
    }

    public byte[] readChunk() throws InterruptedException {
        synchronized (stateMonitor) {
            while (state == State.READING) {
                stateMonitor.wait();
            }
            if (state != State.OPEN) {
                return null;
            }
            state = State.READING;
        }

        byte[] returnedChunk = null;
        boolean hasChunk = false;
        RuntimeException readFailure = null;

        try {
            byte[] sourceChunk = source.read();
            if (sourceChunk != null) {
                returnedChunk = copyOf(sourceChunk);
                hasChunk = true;
            }
        } catch (RuntimeException ex) {
            readFailure = ex;
        }

        boolean complete = false;

        synchronized (stateMonitor) {
            if (readFailure != null) {
                addFailure(readFailure);
                state = State.COMPLETING;
                complete = true;
            } else if (hasChunk) {
                try {
                    append(returnedChunk);
                } catch (RuntimeException ex) {
                    addFailure(ex);
                    state = State.COMPLETING;
                    complete = true;
                }

                if (!complete) {
                    if (closeRequested) {
                        state = State.COMPLETING;
                        complete = true;
                    } else {
                        state = State.OPEN;
                    }
                }
            } else {
                state = State.COMPLETING;
                complete = true;
            }
            stateMonitor.notifyAll();
        }

        if (complete) {
            completeClaimed();
        }
        return returnedChunk;
    }

    public void close() {
        boolean complete = false;

        synchronized (stateMonitor) {
            if (state == State.COMPLETING ||
                state == State.CLOSED ||
                state == State.FAILED) {
                return;
            }

            closeRequested = true;
            if (state == State.OPEN) {
                state = State.COMPLETING;
                complete = true;
                stateMonitor.notifyAll();
            }
        }

        if (complete) {
            completeClaimed();
        }
    }

    public Snapshot snapshot() {
        synchronized (stateMonitor) {
            return new Snapshot(copyOf(buffer), byteCount, phase, state);
        }
    }

    private void append(byte[] chunk) {
        long newLength = (long) buffer.length + chunk.length;
        if (newLength > Integer.MAX_VALUE) {
            throw new IllegalStateException("Buffered data exceeds maximum array size");
        }

        int required = (int) newLength;
        if (required > buffer.length) {
            int capacity = buffer.length == 0 ? 16 : buffer.length;
            while (capacity < required) {
                int grown = capacity <= Integer.MAX_VALUE / 2
                    ? capacity * 2
                    : Integer.MAX_VALUE;
                if (grown == capacity) {
                    capacity = required;
                    break;
                }
                capacity = grown;
            }
            byte[] expanded = new byte[capacity];
            System.arraycopy(buffer, 0, expanded, 0, buffer.length);
            buffer = expanded;
        }

        System.arraycopy(chunk, 0, buffer, (int) byteCount, chunk.length);
        byteCount += chunk.length;

        for (int i = 0; i < chunk.length; i++) {
            phase = (phase + (chunk[i] & 0xff)) % 360;
        }
    }

    private void addFailure(RuntimeException next) {
        if (failure == null) {
            failure = next;
        } else if (failure != next) {
            failure.addSuppressed(next);
        }
    }

    private void completeClaimed() {
        ChunkSource claimedSource;
        CompletionListener claimedListener;
        byte[] completedBuffer;
        long completedByteCount;
        int completedPhase;
        RuntimeException completionFailure;

        synchronized (stateMonitor) {
            claimedSource = source;
            claimedListener = listener;
            completedBuffer = copyOf(buffer);
            completedByteCount = byteCount;
            completedPhase = phase;
            completionFailure = failure;
        }

        try {
            claimedSource.close();
        } catch (RuntimeException ex) {
            completionFailure = combineFailures(completionFailure, ex);
        }

        Result result = new Result(
            completedBuffer,
            completedByteCount,
            completedPhase,
            completionFailure
        );

        try {
            claimedListener.complete(result);
        } catch (RuntimeException ex) {
            completionFailure = combineFailures(completionFailure, ex);
        }

        synchronized (stateMonitor) {
            failure = completionFailure;
            state = completionFailure == null ? State.CLOSED : State.FAILED;
            source = null;
            listener = null;
            stateMonitor.notifyAll();
        }

        if (completionFailure != null) {
            throw completionFailure;
        }
    }

    private static RuntimeException combineFailures(RuntimeException earlier,
                                                    RuntimeException later) {
        if (earlier == null) {
            return later;
        }
        if (earlier != later) {
            earlier.addSuppressed(later);
        }
        return earlier;
    }

    private static byte[] copyOf(byte[] original) {
        byte[] copy = new byte[original.length];
        System.arraycopy(original, 0, copy, 0, original.length);
        return copy;
    }
}

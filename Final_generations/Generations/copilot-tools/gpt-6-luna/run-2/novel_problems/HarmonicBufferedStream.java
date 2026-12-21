@HarmonicBufferedStream.ThreadSafe
public final class HarmonicBufferedStream {
    @interface ThreadSafe {}

    public interface ChunkSource {
        byte[] read();
        void close();
    }

    public interface CompletionListener {
        void complete(Result result);
    }

    public enum State {
        OPEN, READING, COMPLETING, CLOSED, FAILED
    }

    public static final class Snapshot {
        public final byte[] bytes;
        public final long byteCount;
        public final int phase;
        public final State state;

        private Snapshot(byte[] bytes, long byteCount, int phase, State state) {
            this.bytes = bytes;
            this.byteCount = byteCount;
            this.phase = phase;
            this.state = state;
        }
    }

    public static final class Result {
        public final byte[] bytes;
        public final long byteCount;
        public final int phase;
        public final RuntimeException failure;

        private Result(byte[] bytes, long byteCount, int phase, RuntimeException failure) {
            this.bytes = bytes;
            this.byteCount = byteCount;
            this.phase = phase;
            this.failure = failure;
        }
    }

    private final Object stateLock = new Object();
    private ChunkSource source;
    private CompletionListener listener;
    private byte[] buffer = new byte[0];
    private int bufferLength;
    private long byteCount;
    private int phase;
    private State state = State.OPEN;
    private boolean closeRequested;

    public HarmonicBufferedStream(ChunkSource source, CompletionListener listener) {
        if (source == null || listener == null) {
            throw new IllegalArgumentException("source and listener must not be null");
        }
        this.source = source;
        this.listener = listener;
    }

    public byte[] readChunk() throws InterruptedException {
        ChunkSource currentSource;

        synchronized (stateLock) {
            while (state == State.READING) {
                stateLock.wait();
            }
            if (state != State.OPEN) {
                return null;
            }
            state = State.READING;
            currentSource = source;
        }

        byte[] chunk = null;
        RuntimeException readFailure = null;
        try {
            byte[] supplied = currentSource.read();
            if (supplied != null) {
                chunk = copy(supplied);
            }
        } catch (RuntimeException error) {
            readFailure = error;
        }

        boolean complete;
        synchronized (stateLock) {
            if (readFailure == null && chunk != null) {
                append(chunk);
            }
            complete = readFailure != null || chunk == null || closeRequested;
            state = complete ? State.COMPLETING : State.OPEN;
            stateLock.notifyAll();
        }

        if (complete) {
            finish(readFailure);
        }
        return chunk;
    }

    public void close() {
        boolean complete = false;
        synchronized (stateLock) {
            if (state == State.COMPLETING || state == State.CLOSED || state == State.FAILED) {
                return;
            }
            closeRequested = true;
            if (state == State.OPEN) {
                state = State.COMPLETING;
                complete = true;
            }
        }
        if (complete) {
            finish(null);
        }
    }

    public Snapshot snapshot() {
        synchronized (stateLock) {
            return new Snapshot(copy(buffer, bufferLength), byteCount, phase, state);
        }
    }

    private void append(byte[] chunk) {
        int needed = bufferLength + chunk.length;
        if (needed > buffer.length) {
            int newCapacity = buffer.length == 0 ? 16 : buffer.length;
            while (newCapacity < needed) {
                int nextCapacity = newCapacity <= Integer.MAX_VALUE / 2
                        ? newCapacity * 2 : Integer.MAX_VALUE;
                if (nextCapacity == newCapacity) {
                    throw new OutOfMemoryError("Buffered stream is too large");
                }
                newCapacity = nextCapacity;
            }
            byte[] expanded = new byte[newCapacity];
            System.arraycopy(buffer, 0, expanded, 0, bufferLength);
            buffer = expanded;
        }

        System.arraycopy(chunk, 0, buffer, bufferLength, chunk.length);
        bufferLength = needed;
        byteCount += chunk.length;
        for (int i = 0; i < chunk.length; i++) {
            phase = (phase + (chunk[i] & 0xff)) % 360;
        }
    }

    private void finish(RuntimeException failure) {
        ChunkSource currentSource;
        CompletionListener currentListener;
        byte[] completedBytes;
        long completedByteCount;
        int completedPhase;

        synchronized (stateLock) {
            currentSource = source;
            currentListener = listener;
            completedBytes = copy(buffer, bufferLength);
            completedByteCount = byteCount;
            completedPhase = phase;
        }

        RuntimeException error = failure;
        try {
            try {
                currentSource.close();
            } catch (RuntimeException closeFailure) {
                error = combine(error, closeFailure);
            }

            Result result = new Result(
                    completedBytes, completedByteCount, completedPhase, error);
            try {
                currentListener.complete(result);
            } catch (RuntimeException listenerFailure) {
                error = combine(error, listenerFailure);
            }
        } finally {
            synchronized (stateLock) {
                state = error == null ? State.CLOSED : State.FAILED;
                source = null;
                listener = null;
                stateLock.notifyAll();
            }
        }

        if (error != null) {
            throw error;
        }
    }

    private static RuntimeException combine(
            RuntimeException earlier, RuntimeException later) {
        if (earlier == null) {
            return later;
        }
        if (earlier != later) {
            earlier.addSuppressed(later);
        }
        return earlier;
    }

    private static byte[] copy(byte[] bytes) {
        return copy(bytes, bytes.length);
    }

    private static byte[] copy(byte[] bytes, int length) {
        byte[] result = new byte[length];
        System.arraycopy(bytes, 0, result, 0, length);
        return result;
    }
}

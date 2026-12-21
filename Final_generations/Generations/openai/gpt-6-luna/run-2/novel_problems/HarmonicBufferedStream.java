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
        OPEN,
        READING,
        COMPLETING,
        CLOSED,
        FAILED
    }

    public static final class Snapshot {
        public final byte[] bytes;
        public final long byteCount;
        public final int phase;
        public final State state;

        private Snapshot(byte[] bytes, long byteCount, int phase, State state) {
            this.bytes = copy(bytes);
            this.byteCount = byteCount;
            this.phase = phase;
            this.state = state;
        }

        public byte[] getBytes() {
            return copy(bytes);
        }

        public long getByteCount() {
            return byteCount;
        }

        public int getPhase() {
            return phase;
        }

        public State getState() {
            return state;
        }
    }

    public static final class Result {
        public final byte[] bytes;
        public final long byteCount;
        public final int phase;
        public final RuntimeException failure;

        private Result(byte[] bytes, long byteCount, int phase, RuntimeException failure) {
            this.bytes = copy(bytes);
            this.byteCount = byteCount;
            this.phase = phase;
            this.failure = failure;
        }

        public byte[] getBytes() {
            return copy(bytes);
        }

        public long getByteCount() {
            return byteCount;
        }

        public int getPhase() {
            return phase;
        }

        public RuntimeException getFailure() {
            return failure;
        }
    }

    private final Object lock = new Object();
    private ChunkSource source;
    private CompletionListener listener;
    private State state = State.OPEN;
    private boolean closeRequested;
    private byte[] buffer = new byte[16];
    private int bufferLength;
    private long byteCount;
    private int phase;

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
        ChunkSource activeSource;

        synchronized (lock) {
            while (state == State.READING) {
                lock.wait();
            }
            if (state != State.OPEN) {
                return null;
            }
            state = State.READING;
            activeSource = source;
        }

        byte[] supplied = null;
        RuntimeException readFailure = null;
        try {
            supplied = activeSource.read();
        } catch (RuntimeException ex) {
            readFailure = ex;
        }

        byte[] detachedChunk = supplied == null ? null : copy(supplied);
        boolean complete;

        synchronized (lock) {
            if (detachedChunk != null) {
                appendLocked(detachedChunk);
            }

            complete = readFailure != null || supplied == null || closeRequested;
            if (complete) {
                state = State.COMPLETING;
            } else {
                state = State.OPEN;
            }
            lock.notifyAll();
        }

        if (complete) {
            RuntimeException failure = completeClaim(readFailure);
            if (failure != null) {
                throw failure;
            }
        }

        return detachedChunk;
    }

    public void close() {
        boolean complete = false;

        synchronized (lock) {
            if (state == State.OPEN) {
                closeRequested = true;
                state = State.COMPLETING;
                complete = true;
            } else if (state == State.READING) {
                closeRequested = true;
            } else {
                return;
            }
        }

        if (complete) {
            RuntimeException failure = completeClaim(null);
            if (failure != null) {
                throw failure;
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            byte[] current = new byte[bufferLength];
            copyInto(buffer, current, bufferLength);
            return new Snapshot(current, byteCount, phase, state);
        }
    }

    private void appendLocked(byte[] chunk) {
        int needed = bufferLength + chunk.length;
        if (needed > buffer.length) {
            int newLength = buffer.length;
            while (newLength < needed) {
                int grown = newLength * 2;
                if (grown <= newLength) {
                    newLength = needed;
                    break;
                }
                newLength = grown;
            }
            byte[] replacement = new byte[newLength];
            copyInto(buffer, replacement, bufferLength);
            buffer = replacement;
        }

        copyInto(chunk, buffer, chunk.length, bufferLength);
        bufferLength = needed;
        byteCount += chunk.length;

        for (int i = 0; i < chunk.length; i++) {
            phase = (phase + (chunk[i] & 0xff)) % 360;
        }
    }

    private RuntimeException completeClaim(RuntimeException failure) {
        ChunkSource closingSource;
        CompletionListener completionListener;

        synchronized (lock) {
            closingSource = source;
            completionListener = listener;
        }

        try {
            try {
                closingSource.close();
            } catch (RuntimeException ex) {
                failure = merge(failure, ex);
            }

            Result result;
            synchronized (lock) {
                byte[] current = new byte[bufferLength];
                copyInto(buffer, current, bufferLength);
                result = new Result(current, byteCount, phase, failure);
            }

            try {
                completionListener.complete(result);
            } catch (RuntimeException ex) {
                failure = merge(failure, ex);
            }
        } finally {
            synchronized (lock) {
                source = null;
                listener = null;
                state = failure == null ? State.CLOSED : State.FAILED;
                lock.notifyAll();
            }
        }

        return failure;
    }

    private static RuntimeException merge(RuntimeException earlier, RuntimeException later) {
        if (earlier == null) {
            return later;
        }
        if (earlier != later) {
            earlier.addSuppressed(later);
        }
        return earlier;
    }

    private static byte[] copy(byte[] source) {
        byte[] result = new byte[source.length];
        copyInto(source, result, source.length);
        return result;
    }

    private static void copyInto(byte[] source, byte[] destination, int length) {
        copyInto(source, destination, length, 0);
    }

    private static void copyInto(byte[] source, byte[] destination, int length, int destinationOffset) {
        for (int i = 0; i < length; i++) {
            destination[destinationOffset + i] = source[i];
        }
    }
}

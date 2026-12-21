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
        private final byte[] bytes;
        private final long byteCount;
        private final int phase;
        private final State state;

        private Snapshot(byte[] bytes, long byteCount, int phase, State state) {
            this.bytes = bytes;
            this.byteCount = byteCount;
            this.phase = phase;
            this.state = state;
        }

        public byte[] getBytes() {
            return copyOf(bytes);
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
        private final byte[] bytes;
        private final long byteCount;
        private final int phase;
        private Throwable failure;

        private Result(byte[] bytes, long byteCount, int phase, Throwable failure) {
            this.bytes = bytes;
            this.byteCount = byteCount;
            this.phase = phase;
            this.failure = failure;
        }

        public byte[] getBytes() {
            return copyOf(bytes);
        }

        public long getByteCount() {
            return byteCount;
        }

        public int getPhase() {
            return phase;
        }

        public Throwable getFailure() {
            return failure;
        }
    }

    private final Object lock = new Object();
    private ChunkSource source;
    private CompletionListener listener;
    private byte[] buffer = new byte[0];
    private int bufferLength;
    private long byteCount;
    private int phase;
    private State state = State.OPEN;
    private boolean closeRequested;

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
        ChunkSource currentSource;

        synchronized (lock) {
            while (state == State.READING) {
                lock.wait();
            }
            if (state != State.OPEN) {
                return null;
            }
            state = State.READING;
            currentSource = source;
        }

        byte[] chunk = null;
        Throwable failure = null;
        try {
            byte[] read = currentSource.read();
            if (read != null) {
                chunk = copyOf(read);
            }
        } catch (Throwable error) {
            failure = error;
        }

        boolean complete;
        synchronized (lock) {
            if (chunk != null && failure == null) {
                try {
                    appendLocked(chunk);
                } catch (Throwable error) {
                    failure = combine(failure, error);
                }
            }

            complete = failure != null || chunk == null || closeRequested;
            state = complete ? State.COMPLETING : State.OPEN;
            closeRequested = false;
            lock.notifyAll();
        }

        if (complete) {
            finishCompletion(failure);
        }
        return chunk;
    }

    public void close() {
        boolean complete = false;

        synchronized (lock) {
            if (state == State.READING) {
                closeRequested = true;
                return;
            }
            if (state != State.OPEN) {
                return;
            }
            state = State.COMPLETING;
            complete = true;
            lock.notifyAll();
        }

        if (complete) {
            finishCompletion(null);
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            return new Snapshot(copyBufferLocked(), byteCount, phase, state);
        }
    }

    private void appendLocked(byte[] chunk) {
        if (byteCount > Long.MAX_VALUE - chunk.length) {
            throw new ArithmeticException("byte count overflow");
        }

        int requiredLength = bufferLength + chunk.length;
        if (requiredLength < 0) {
            throw new OutOfMemoryError("buffer too large");
        }

        if (requiredLength > buffer.length) {
            int capacity = buffer.length == 0 ? 16 : buffer.length;
            while (capacity < requiredLength) {
                if (capacity > Integer.MAX_VALUE / 2) {
                    capacity = requiredLength;
                    break;
                }
                capacity *= 2;
            }
            byte[] expanded = new byte[capacity];
            System.arraycopy(buffer, 0, expanded, 0, bufferLength);
            System.arraycopy(chunk, 0, expanded, bufferLength, chunk.length);
            buffer = expanded;
        } else {
            System.arraycopy(chunk, 0, buffer, bufferLength, chunk.length);
        }

        bufferLength = requiredLength;
        byteCount += chunk.length;
        for (byte value : chunk) {
            phase = (phase + (value & 0xff)) % 360;
        }
    }

    private byte[] copyBufferLocked() {
        byte[] result = new byte[bufferLength];
        System.arraycopy(buffer, 0, result, 0, bufferLength);
        return result;
    }

    private void finishCompletion(Throwable failure) {
        ChunkSource sourceToClose;
        CompletionListener listenerToCall;
        Result result;

        synchronized (lock) {
            sourceToClose = source;
            listenerToCall = listener;
            result = new Result(copyBufferLocked(), byteCount, phase, failure);
        }

        try {
            try {
                sourceToClose.close();
            } catch (Throwable error) {
                failure = combine(failure, error);
            }

            result.failure = failure;
            try {
                listenerToCall.complete(result);
            } catch (Throwable error) {
                failure = combine(failure, error);
            }
        } finally {
            synchronized (lock) {
                source = null;
                listener = null;
                state = failure == null ? State.CLOSED : State.FAILED;
                lock.notifyAll();
            }
        }

        if (failure != null) {
            rethrow(failure);
        }
    }

    private static Throwable combine(Throwable earlier, Throwable later) {
        if (earlier == null) {
            return later;
        }
        if (earlier != later) {
            earlier.addSuppressed(later);
        }
        return earlier;
    }

    private static void rethrow(Throwable failure) {
        if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        }
        if (failure instanceof Error) {
            throw (Error) failure;
        }
        throw new AssertionError(failure);
    }

    private static byte[] copyOf(byte[] bytes) {
        byte[] copy = new byte[bytes.length];
        System.arraycopy(bytes, 0, copy, 0, bytes.length);
        return copy;
    }
}

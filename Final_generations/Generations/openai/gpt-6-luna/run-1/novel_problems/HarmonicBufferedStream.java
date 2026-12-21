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
        OPEN, READING, COMPLETING, CLOSED, FAILED
    }

    public static final class Snapshot {
        private final byte[] bytes;
        private final long byteCount;
        private final int phase;
        private final State state;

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
        private final byte[] bytes;
        private final long byteCount;
        private final int phase;
        private final RuntimeException failure;

        private Result(byte[] bytes, long byteCount, int phase,
                       RuntimeException failure) {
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

    private final Object monitor = new Object();

    private ChunkSource source;
    private CompletionListener listener;

    private byte[] buffer = new byte[0];
    private int bufferLength;
    private long byteCount;
    private int phase;

    private State state = State.OPEN;
    private boolean closeRequested;

    public HarmonicBufferedStream(ChunkSource source,
                                  CompletionListener listener) {
        this.source = source;
        this.listener = listener;
    }

    public byte[] readChunk() throws InterruptedException {
        synchronized (monitor) {
            while (state == State.READING) {
                monitor.wait();
            }

            if (state != State.OPEN) {
                return null;
            }

            state = State.READING;
        }

        byte[] chunk = null;
        RuntimeException readFailure = null;

        try {
            byte[] supplied = source.read();
            if (supplied != null) {
                chunk = copy(supplied);
            }
        } catch (RuntimeException failure) {
            readFailure = failure;
        }

        boolean complete;
        synchronized (monitor) {
            if (chunk != null) {
                append(chunk);
            }

            complete = readFailure != null || chunk == null || closeRequested;
            if (complete) {
                state = State.COMPLETING;
            } else {
                state = State.OPEN;
            }
            monitor.notifyAll();
        }

        if (complete) {
            finishCompletion(readFailure);
        }

        return chunk;
    }

    public void close() {
        boolean completeHere = false;

        synchronized (monitor) {
            if (state == State.READING) {
                closeRequested = true;
                return;
            }

            if (state != State.OPEN) {
                return;
            }

            closeRequested = true;
            state = State.COMPLETING;
            completeHere = true;
            monitor.notifyAll();
        }

        if (completeHere) {
            finishCompletion(null);
        }
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            byte[] current = new byte[bufferLength];
            System.arraycopy(buffer, 0, current, 0, bufferLength);
            return new Snapshot(current, byteCount, phase, state);
        }
    }

    private void append(byte[] chunk) {
        int required = bufferLength + chunk.length;
        if (required < 0) {
            throw new OutOfMemoryError("Buffered stream is too large");
        }

        if (required > buffer.length) {
            int newLength = buffer.length == 0 ? 16 : buffer.length;
            while (newLength < required) {
                int grown = newLength << 1;
                if (grown <= newLength) {
                    newLength = required;
                    break;
                }
                newLength = grown;
            }

            byte[] grownBuffer = new byte[newLength];
            System.arraycopy(buffer, 0, grownBuffer, 0, bufferLength);
            buffer = grownBuffer;
        }

        System.arraycopy(chunk, 0, buffer, bufferLength, chunk.length);
        bufferLength = required;

        for (int i = 0; i < chunk.length; i++) {
            phase = (phase + (chunk[i] & 0xff)) % 360;
        }
        byteCount += chunk.length;
    }

    private void finishCompletion(RuntimeException initialFailure) {
        ChunkSource sourceRef;
        CompletionListener listenerRef;
        byte[] completedBytes;
        long completedCount;
        int completedPhase;

        synchronized (monitor) {
            sourceRef = source;
            listenerRef = listener;
            completedBytes = new byte[bufferLength];
            System.arraycopy(buffer, 0, completedBytes, 0, bufferLength);
            completedCount = byteCount;
            completedPhase = phase;
        }

        RuntimeException failure = initialFailure;

        try {
            try {
                sourceRef.close();
            } catch (RuntimeException closeFailure) {
                failure = combine(failure, closeFailure);
            }

            Result result = new Result(
                    completedBytes, completedCount, completedPhase, failure);

            try {
                listenerRef.complete(result);
            } catch (RuntimeException listenerFailure) {
                failure = combine(failure, listenerFailure);
            }
        } finally {
            synchronized (monitor) {
                source = null;
                listener = null;
                state = failure == null ? State.CLOSED : State.FAILED;
                monitor.notifyAll();
            }
        }

        if (failure != null) {
            throw failure;
        }
    }

    private static RuntimeException combine(RuntimeException earlier,
                                            RuntimeException later) {
        if (earlier == null) {
            return later;
        }
        if (earlier != later) {
            earlier.addSuppressed(later);
        }
        return earlier;
    }

    private static byte[] copy(byte[] bytes) {
        byte[] result = new byte[bytes.length];
        System.arraycopy(bytes, 0, result, 0, bytes.length);
        return result;
    }
}

interface ChunkSource {
    byte[] read();
    void close();
}

interface CompletionListener {
    void complete(HarmonicBufferedStream.Result result);
}

@HarmonicBufferedStream.ThreadSafe
public final class HarmonicBufferedStream {
    @interface ThreadSafe {}

    public enum State {
        OPEN, READING, COMPLETING, CLOSED, FAILED
    }

    public static final class Result {
        private final byte[] bytes;
        private final long byteCount;
        private final int phase;
        private final Throwable failure;

        private Result(byte[] bytes, long byteCount, int phase, Throwable failure) {
            this.bytes = bytes;
            this.byteCount = byteCount;
            this.phase = phase;
            this.failure = failure;
        }

        public byte[] getBytes() {
            return bytes.clone();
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

        public byte[] getBuffer() {
            return buffer.clone();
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

    private final Object monitor = new Object();
    private ChunkSource source;
    private CompletionListener listener;
    private State state = State.OPEN;
    private boolean closeRequested;
    private byte[] buffer = new byte[0];
    private int size;
    private int phase;

    public HarmonicBufferedStream(ChunkSource source, CompletionListener listener) {
        if (source == null || listener == null) {
            throw new NullPointerException();
        }
        this.source = source;
        this.listener = listener;
    }

    public byte[] readChunk() throws InterruptedException {
        ChunkSource currentSource;
        synchronized (monitor) {
            while (state == State.READING) {
                monitor.wait();
            }
            if (state != State.OPEN) {
                return null;
            }
            state = State.READING;
            currentSource = source;
        }

        byte[] chunk = null;
        int chunkPhase = 0;
        Throwable failure = null;
        try {
            byte[] incoming = currentSource.read();
            if (incoming != null) {
                chunk = incoming.clone();
                for (int i = 0; i < chunk.length; i++) {
                    chunkPhase = (chunkPhase + (chunk[i] & 255)) % 360;
                }
            }
        } catch (Throwable t) {
            failure = t;
        }

        boolean complete;
        synchronized (monitor) {
            if (failure == null && chunk != null) {
                try {
                    append(chunk, chunkPhase);
                } catch (Throwable t) {
                    failure = t;
                }
            }
            complete = failure != null || chunk == null || closeRequested;
            state = complete ? State.COMPLETING : State.OPEN;
            monitor.notifyAll();
        }

        if (complete) {
            finishCompletion(failure);
        }
        return chunk;
    }

    public void close() {
        synchronized (monitor) {
            if (state == State.READING) {
                closeRequested = true;
                return;
            }
            if (state != State.OPEN) {
                return;
            }
            state = State.COMPLETING;
            monitor.notifyAll();
        }
        finishCompletion(null);
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            return new Snapshot(copyBuffer(), size, phase, state);
        }
    }

    private void append(byte[] chunk, int chunkPhase) {
        long required = (long) size + chunk.length;
        if (required > Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Stream buffer exceeds maximum array size");
        }
        if (required > buffer.length) {
            long capacity = buffer.length == 0 ? 1 : (long) buffer.length * 2;
            if (capacity < required) {
                capacity = required;
            }
            if (capacity > Integer.MAX_VALUE) {
                capacity = Integer.MAX_VALUE;
            }
            byte[] expanded = new byte[(int) capacity];
            System.arraycopy(buffer, 0, expanded, 0, size);
            buffer = expanded;
        }
        System.arraycopy(chunk, 0, buffer, size, chunk.length);
        size += chunk.length;
        phase = (phase + chunkPhase) % 360;
    }

    private byte[] copyBuffer() {
        byte[] copy = new byte[size];
        System.arraycopy(buffer, 0, copy, 0, size);
        return copy;
    }

    private void finishCompletion(Throwable initialFailure) {
        ChunkSource currentSource;
        CompletionListener currentListener;
        synchronized (monitor) {
            currentSource = source;
            currentListener = listener;
        }

        Throwable failure = initialFailure;
        try {
            try {
                currentSource.close();
            } catch (Throwable t) {
                failure = combine(failure, t);
            }

            try {
                Result result;
                synchronized (monitor) {
                    result = new Result(copyBuffer(), size, phase, failure);
                }
                currentListener.complete(result);
            } catch (Throwable t) {
                failure = combine(failure, t);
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
            HarmonicBufferedStream.<RuntimeException>throwUnchecked(failure);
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

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void throwUnchecked(Throwable failure) throws T {
        throw (T) failure;
    }
}

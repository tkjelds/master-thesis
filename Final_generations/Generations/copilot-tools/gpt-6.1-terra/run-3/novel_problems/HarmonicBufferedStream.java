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
            return copy(bytes);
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
        long contribution = 0;
        Throwable failure = null;
        try {
            byte[] received = currentSource.read();
            if (received != null) {
                chunk = copy(received);
                for (int i = 0; i < chunk.length; i++) {
                    contribution += chunk[i] & 0xff;
                }
            }
        } catch (RuntimeException | Error e) {
            failure = e;
        }

        boolean complete;
        synchronized (monitor) {
            if (failure == null && chunk != null) {
                try {
                    append(chunk, contribution);
                } catch (RuntimeException | Error e) {
                    failure = e;
                }
            }
            complete = failure != null || chunk == null || closeRequested;
            state = complete ? State.COMPLETING : State.OPEN;
            monitor.notifyAll();
        }

        if (complete) {
            complete(failure);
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
            closeRequested = true;
            state = State.COMPLETING;
            monitor.notifyAll();
        }
        complete(null);
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            return new Snapshot(bufferCopy(), size, phase, state);
        }
    }

    private void append(byte[] chunk, long contribution) {
        if (chunk.length > Integer.MAX_VALUE - size) {
            throw new IllegalStateException("Buffer exceeds maximum array size");
        }
        int newSize = size + chunk.length;
        if (newSize > buffer.length) {
            long grown = (long) buffer.length * 2;
            if (grown < newSize) {
                grown = newSize;
            }
            if (grown > Integer.MAX_VALUE) {
                grown = Integer.MAX_VALUE;
            }
            byte[] expanded = new byte[(int) grown];
            System.arraycopy(buffer, 0, expanded, 0, size);
            System.arraycopy(chunk, 0, expanded, size, chunk.length);
            buffer = expanded;
        } else {
            System.arraycopy(chunk, 0, buffer, size, chunk.length);
        }
        size = newSize;
        phase = (int) ((phase + contribution) % 360);
    }

    private void complete(Throwable initialFailure) {
        Throwable failure = initialFailure;
        try {
            try {
                source.close();
            } catch (RuntimeException | Error e) {
                failure = combine(failure, e);
            }

            Result result;
            synchronized (monitor) {
                result = new Result(bufferCopy(), size, phase, failure);
            }

            try {
                listener.complete(result);
            } catch (RuntimeException | Error e) {
                failure = combine(failure, e);
            }
        } catch (RuntimeException | Error e) {
            failure = combine(failure, e);
        } finally {
            synchronized (monitor) {
                state = failure == null ? State.CLOSED : State.FAILED;
                source = null;
                listener = null;
                monitor.notifyAll();
            }
        }

        if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        }
        if (failure instanceof Error) {
            throw (Error) failure;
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

    private byte[] bufferCopy() {
        byte[] result = new byte[size];
        System.arraycopy(buffer, 0, result, 0, size);
        return result;
    }

    private static byte[] copy(byte[] bytes) {
        byte[] result = new byte[bytes.length];
        System.arraycopy(bytes, 0, result, 0, bytes.length);
        return result;
    }
}

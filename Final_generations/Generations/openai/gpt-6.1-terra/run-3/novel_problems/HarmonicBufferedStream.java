@HarmonicBufferedStream.ThreadSafe
public class HarmonicBufferedStream {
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

    public static final class Result {
        public final byte[] buffer;
        public final long byteCount;
        public final int phase;
        public final Throwable failure;

        private Result(byte[] buffer, long byteCount, int phase, Throwable failure) {
            this.buffer = buffer;
            this.byteCount = byteCount;
            this.phase = phase;
            this.failure = failure;
        }
    }

    public static final class Snapshot {
        public final byte[] buffer;
        public final long byteCount;
        public final int phase;
        public final State state;

        private Snapshot(byte[] buffer, long byteCount, int phase, State state) {
            this.buffer = buffer;
            this.byteCount = byteCount;
            this.phase = phase;
            this.state = state;
        }
    }

    private static final class Chunk {
        final byte[] bytes;
        Chunk next;

        Chunk(byte[] bytes) {
            this.bytes = bytes;
        }
    }

    private static final class Capture {
        final Chunk first;
        final Chunk last;
        final long byteCount;
        final int phase;
        final State state;

        Capture(Chunk first, Chunk last, long byteCount, int phase, State state) {
            this.first = first;
            this.last = last;
            this.byteCount = byteCount;
            this.phase = phase;
            this.state = state;
        }
    }

    private final Object monitor = new Object();
    private ChunkSource source;
    private CompletionListener listener;
    private State state = State.OPEN;
    private boolean closeRequested;
    private Chunk first;
    private Chunk last;
    private long byteCount;
    private int phase;

    public HarmonicBufferedStream(ChunkSource source, CompletionListener listener) {
        if (source == null || listener == null) {
            throw new NullPointerException();
        }
        this.source = source;
        this.listener = listener;
    }

    public byte[] readChunk() throws InterruptedException {
        ChunkSource activeSource;
        synchronized (monitor) {
            while (state == State.READING) {
                monitor.wait();
            }
            if (state != State.OPEN) {
                return null;
            }
            state = State.READING;
            activeSource = source;
        }

        Chunk retained = null;
        byte[] returned = null;
        int chunkPhase = 0;
        Throwable readFailure = null;
        boolean eof = false;

        try {
            byte[] input = activeSource.read();
            if (input == null) {
                eof = true;
            } else {
                byte[] copy = input.clone();
                returned = copy.clone();
                for (int i = 0; i < copy.length; i++) {
                    chunkPhase = (chunkPhase + (copy[i] & 255)) % 360;
                }
                retained = new Chunk(copy);
            }
        } catch (Throwable failure) {
            readFailure = failure;
        }

        CompletionListener completingListener = null;
        boolean completing = false;
        synchronized (monitor) {
            if (retained != null) {
                if (last == null) {
                    first = retained;
                } else {
                    last.next = retained;
                }
                last = retained;
                byteCount += retained.bytes.length;
                phase = (phase + chunkPhase) % 360;
            }

            if (readFailure != null || eof || closeRequested) {
                state = State.COMPLETING;
                completingListener = listener;
                completing = true;
            } else {
                state = State.OPEN;
            }
            monitor.notifyAll();
        }

        if (completing) {
            complete(activeSource, completingListener, readFailure);
        }
        return returned;
    }

    public void close() {
        ChunkSource completingSource;
        CompletionListener completingListener;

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
            completingSource = source;
            completingListener = listener;
            monitor.notifyAll();
        }

        complete(completingSource, completingListener, null);
    }

    public Snapshot snapshot() {
        Capture capture = capture();
        return new Snapshot(copyBuffer(capture), capture.byteCount,
                capture.phase, capture.state);
    }

    private Capture capture() {
        synchronized (monitor) {
            return new Capture(first, last, byteCount, phase, state);
        }
    }

    private static byte[] copyBuffer(Capture capture) {
        if (capture.byteCount > Integer.MAX_VALUE) {
            throw new IllegalStateException("Buffer is too large for a byte array");
        }
        byte[] copy = new byte[(int) capture.byteCount];
        int offset = 0;
        Chunk chunk = capture.first;
        while (chunk != null) {
            System.arraycopy(chunk.bytes, 0, copy, offset, chunk.bytes.length);
            offset += chunk.bytes.length;
            if (chunk == capture.last) {
                break;
            }
            chunk = chunk.next;
        }
        return copy;
    }

    private void complete(ChunkSource completingSource,
                          CompletionListener completingListener,
                          Throwable initialFailure) {
        Throwable failure = initialFailure;
        try {
            try {
                completingSource.close();
            } catch (Throwable closeFailure) {
                failure = combine(failure, closeFailure);
            }

            try {
                Capture capture = capture();
                Result result = new Result(copyBuffer(capture), capture.byteCount,
                        capture.phase, failure);
                completingListener.complete(result);
            } catch (Throwable listenerFailure) {
                failure = combine(failure, listenerFailure);
            }
        } finally {
            synchronized (monitor) {
                state = failure == null ? State.CLOSED : State.FAILED;
                source = null;
                listener = null;
                monitor.notifyAll();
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
        throw new RuntimeException(failure);
    }
}

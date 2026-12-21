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

    private static final class Node {
        final byte[] bytes;
        Node next;

        Node(byte[] bytes) {
            this.bytes = bytes;
        }
    }

    private final Object monitor = new Object();

    private ChunkSource source;
    private CompletionListener listener;
    private State state = State.OPEN;
    private boolean closeRequested;

    private Node first;
    private Node last;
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

        byte[] returnedChunk = null;
        Node node = null;
        int chunkPhase = 0;
        Throwable readFailure = null;
        boolean eof = false;

        try {
            byte[] chunk = currentSource.read();
            if (chunk == null) {
                eof = true;
            } else {
                byte[] retained = new byte[chunk.length];
                returnedChunk = new byte[chunk.length];
                for (int i = 0; i < chunk.length; i++) {
                    byte value = chunk[i];
                    retained[i] = value;
                    returnedChunk[i] = value;
                    chunkPhase = (chunkPhase + (value & 255)) % 360;
                }
                node = new Node(retained);
            }
        } catch (Throwable failure) {
            readFailure = failure;
        }

        boolean complete;
        synchronized (monitor) {
            if (node != null) {
                if (last == null) {
                    first = node;
                } else {
                    last.next = node;
                }
                last = node;
                byteCount += node.bytes.length;
                phase = (phase + chunkPhase) % 360;
            }

            complete = readFailure != null || eof || closeRequested;
            state = complete ? State.COMPLETING : State.OPEN;
            monitor.notifyAll();
        }

        if (complete) {
            complete(readFailure);
        }

        return returnedChunk;
    }

    public void close() {
        boolean complete = false;

        synchronized (monitor) {
            if (state == State.READING) {
                closeRequested = true;
            } else if (state == State.OPEN) {
                closeRequested = true;
                state = State.COMPLETING;
                complete = true;
                monitor.notifyAll();
            }
        }

        if (complete) {
            complete(null);
        }
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            return new Snapshot(copyBuffer(), byteCount, phase, state);
        }
    }

    private void complete(Throwable initialFailure) {
        Throwable failure = initialFailure;
        ChunkSource currentSource;
        CompletionListener currentListener;

        synchronized (monitor) {
            currentSource = source;
            currentListener = listener;
        }

        try {
            try {
                currentSource.close();
            } catch (Throwable closeFailure) {
                failure = combine(failure, closeFailure);
            }

            Result result;
            synchronized (monitor) {
                result = new Result(copyBuffer(), byteCount, phase, failure);
            }

            try {
                currentListener.complete(result);
            } catch (Throwable listenerFailure) {
                failure = combine(failure, listenerFailure);
            }
        } catch (Throwable unexpectedFailure) {
            failure = combine(failure, unexpectedFailure);
        } finally {
            synchronized (monitor) {
                source = null;
                listener = null;
                state = failure == null ? State.CLOSED : State.FAILED;
                monitor.notifyAll();
            }
        }

        if (failure != null) {
            throwUnchecked(failure);
        }
    }

    private byte[] copyBuffer() {
        if (byteCount > Integer.MAX_VALUE) {
            throw new IllegalStateException("Buffer is too large for a byte array");
        }

        byte[] copy = new byte[(int) byteCount];
        int offset = 0;
        for (Node node = first; node != null; node = node.next) {
            for (int i = 0; i < node.bytes.length; i++) {
                copy[offset++] = node.bytes[i];
            }
        }
        return copy;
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

    private static void throwUnchecked(Throwable failure) {
        if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        }
        if (failure instanceof Error) {
            throw (Error) failure;
        }
        throw new RuntimeException(failure);
    }
}

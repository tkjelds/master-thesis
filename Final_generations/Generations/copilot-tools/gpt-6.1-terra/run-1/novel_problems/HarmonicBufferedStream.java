@HarmonicBufferedStream.ThreadSafe
public final class HarmonicBufferedStream {
    @interface ThreadSafe {}

    public enum State {
        OPEN, READING, COMPLETING, CLOSED, FAILED
    }

    private final Object monitor = new Object();
    private ChunkSource source;
    private CompletionListener listener;
    private State state = State.OPEN;
    private boolean closeRequested;
    private byte[] buffer = new byte[0];
    private int size;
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

        byte[] chunk = null;
        Throwable failure = null;
        try {
            byte[] incoming = currentSource.read();
            if (incoming != null) {
                chunk = copy(incoming, incoming.length);
            }
        } catch (RuntimeException | Error exception) {
            failure = exception;
        }

        boolean completing;
        synchronized (monitor) {
            if (failure == null && chunk != null) {
                try {
                    append(chunk);
                } catch (RuntimeException | Error exception) {
                    failure = exception;
                    chunk = null;
                }
            }

            completing = failure != null || chunk == null || closeRequested;
            state = completing ? State.COMPLETING : State.OPEN;
            monitor.notifyAll();
        }

        if (completing) {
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
            state = State.COMPLETING;
            monitor.notifyAll();
        }
        complete(null);
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            return new Snapshot(copy(buffer, size), byteCount, phase, state);
        }
    }

    private void append(byte[] chunk) {
        long required = (long) size + chunk.length;
        if (required > 2147483647L) {
            throw new IllegalStateException("Buffer is too large");
        }

        if (required > buffer.length) {
            long capacity = buffer.length == 0 ? 16L : (long) buffer.length * 2;
            if (capacity < required) {
                capacity = required;
            }
            if (capacity > 2147483647L) {
                capacity = 2147483647L;
            }
            byte[] expanded = new byte[(int) capacity];
            for (int i = 0; i < size; i++) {
                expanded[i] = buffer[i];
            }
            buffer = expanded;
        }

        int nextPhase = phase;
        for (int i = 0; i < chunk.length; i++) {
            buffer[size + i] = chunk[i];
            nextPhase = (nextPhase + (chunk[i] & 255)) % 360;
        }
        size += chunk.length;
        byteCount += chunk.length;
        phase = nextPhase;
    }

    private void complete(Throwable failure) {
        try {
            try {
                source.close();
            } catch (RuntimeException | Error exception) {
                failure = combine(failure, exception);
            }

            Result result;
            synchronized (monitor) {
                result = new Result(copy(buffer, size), byteCount, phase, failure);
            }

            try {
                listener.complete(result);
            } catch (RuntimeException | Error exception) {
                failure = combine(failure, exception);
            }
        } finally {
            synchronized (monitor) {
                source = null;
                listener = null;
                state = failure == null ? State.CLOSED : State.FAILED;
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

    private static byte[] copy(byte[] input, int length) {
        byte[] result = new byte[length];
        for (int i = 0; i < length; i++) {
            result[i] = input[i];
        }
        return result;
    }
}

interface ChunkSource {
    byte[] read();
    void close();
}

interface CompletionListener {
    void complete(Result result);
}

@Result.ThreadSafe
final class Result {
    @interface ThreadSafe {}

    public final byte[] bytes;
    public final long byteCount;
    public final int phase;
    public final Throwable failure;

    Result(byte[] bytes, long byteCount, int phase, Throwable failure) {
        this.bytes = bytes;
        this.byteCount = byteCount;
        this.phase = phase;
        this.failure = failure;
    }
}

@Snapshot.ThreadSafe
final class Snapshot {
    @interface ThreadSafe {}

    public final byte[] bytes;
    public final long byteCount;
    public final int phase;
    public final HarmonicBufferedStream.State state;

    Snapshot(byte[] bytes, long byteCount, int phase,
             HarmonicBufferedStream.State state) {
        this.bytes = bytes;
        this.byteCount = byteCount;
        this.phase = phase;
        this.state = state;
    }
}

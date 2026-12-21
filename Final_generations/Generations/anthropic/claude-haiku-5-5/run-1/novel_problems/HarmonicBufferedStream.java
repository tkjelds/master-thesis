@HarmonicBufferedStream.ThreadSafe
public class HarmonicBufferedStream {
    @interface ThreadSafe {}


    public enum State { OPEN, READING, COMPLETING, CLOSED, FAILED }

    public static final class Result {
        private final byte[] bytes;
        private final int byteCount;
        private final int phase;
        private final RuntimeException readFailure;
        private final RuntimeException closeFailure;

        private Result(byte[] bytes, int byteCount, int phase,
                       RuntimeException readFailure, RuntimeException closeFailure) {
            this.bytes = bytes;
            this.byteCount = byteCount;
            this.phase = phase;
            this.readFailure = readFailure;
            this.closeFailure = closeFailure;
        }

        public byte[] getBytes() { return bytes.clone(); }
        public int getByteCount() { return byteCount; }
        public int getPhase() { return phase; }
        public RuntimeException getReadFailure() { return readFailure; }
        public RuntimeException getCloseFailure() { return closeFailure; }
    }

    public static final class Snapshot {
        private final byte[] bytes;
        private final int byteCount;
        private final int phase;
        private final State state;

        private Snapshot(byte[] bytes, int byteCount, int phase, State state) {
            this.bytes = bytes;
            this.byteCount = byteCount;
            this.phase = phase;
            this.state = state;
        }

        public byte[] getBytes() { return bytes.clone(); }
        public int getByteCount() { return byteCount; }
        public int getPhase() { return phase; }
        public State getState() { return state; }
    }

    private static final class Completion {
        final ChunkSource source;
        final CompletionListener listener;
        final byte[] bytes;
        final int byteCount;
        final int phase;

        Completion(ChunkSource source, CompletionListener listener,
                   byte[] bytes, int byteCount, int phase) {
            this.source = source;
            this.listener = listener;
            this.bytes = bytes;
            this.byteCount = byteCount;
            this.phase = phase;
        }
    }

    private final Object lock = new Object();
    private ChunkSource source;
    private CompletionListener listener;
    private State state = State.OPEN;
    private boolean closeRequested;
    private byte[] buffer = new byte[16];
    private int length;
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

    /**
     * Returns a detached chunk, or null after completion. Waits interruptibly while
     * another read is in flight. Returns null without waiting during COMPLETING.
     */
    public byte[] readChunk() throws InterruptedException {
        ChunkSource src;
        synchronized (lock) {
            while (state == State.READING) {
                lock.wait();
            }
            if (state != State.OPEN) {
                return null;
            }
            state = State.READING;
            src = source;
        }

        RuntimeException readFailure = null;
        byte[] chunk = null;
        try {
            chunk = src.read();
        } catch (RuntimeException e) {
            readFailure = e;
        }

        byte[] copy = null;
        int delta = 0;
        if (readFailure == null && chunk != null) {
            copy = chunk.clone();
            delta = harmonicOf(copy);
        }

        Completion c = null;
        synchronized (lock) {
            if (copy != null) {
                appendLocked(copy, delta);
            }
            if (readFailure == null && copy != null && !closeRequested) {
                state = State.OPEN;
                lock.notifyAll();
                return copy;
            }
            c = beginCompletionLocked();
        }

        complete(c, readFailure);
        return copy;
    }

    /**
     * Nonblocking if a read is in flight (records a close request). Otherwise
     * performs completion itself. No-op during COMPLETING or terminal states.
     */
    public void close() {
        Completion c = null;
        synchronized (lock) {
            if (state == State.OPEN) {
                c = beginCompletionLocked();
            } else if (state == State.READING) {
                closeRequested = true;
                return;
            } else {
                return;
            }
        }
        complete(c, null);
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            return new Snapshot(copyBufferLocked(), length, phase, state);
        }
    }

    // Must be called while holding lock.
    private Completion beginCompletionLocked() {
        state = State.COMPLETING;
        Completion c = new Completion(source, listener, copyBufferLocked(), length, phase);
        lock.notifyAll();
        return c;
    }

    // Must be called outside the lock.
    private void complete(Completion c, RuntimeException pendingRead) {
        RuntimeException readFailure = pendingRead;
        RuntimeException closeFailure = null;
        RuntimeException listenerFailure = null;
        RuntimeException failure = null;
        boolean normal = false;
        try {
            try {
                c.source.close();
            } catch (RuntimeException e) {
                closeFailure = e;
            }
            Result result = new Result(c.bytes, c.byteCount, c.phase, readFailure, closeFailure);
            try {
                c.listener.complete(result);
            } catch (RuntimeException e) {
                listenerFailure = e;
            }
            normal = true;
        } finally {
            failure = merge(merge(readFailure, closeFailure), listenerFailure);
            synchronized (lock) {
                state = (normal && failure == null) ? State.CLOSED : State.FAILED;
                source = null;
                listener = null;
                lock.notifyAll();
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private static RuntimeException merge(RuntimeException primary, RuntimeException later) {
        if (later == null) {
            return primary;
        }
        if (primary == null) {
            return later;
        }
        if (primary != later) {
            primary.addSuppressed(later);
        }
        return primary;
    }

    // Must be called while holding lock.
    private void appendLocked(byte[] data, int delta) {
        int need = length + data.length;
        if (need > buffer.length) {
            int cap = buffer.length * 2;
            if (cap < need) {
                cap = need;
            }
            byte[] nb = new byte[cap];
            System.arraycopy(buffer, 0, nb, 0, length);
            buffer = nb;
        }
        System.arraycopy(data, 0, buffer, length, data.length);
        length += data.length;
        phase = (phase + delta) % 360;
    }

    // Must be called while holding lock.
    private byte[] copyBufferLocked() {
        byte[] out = new byte[length];
        System.arraycopy(buffer, 0, out, 0, length);
        return out;
    }

    private static int harmonicOf(byte[] data) {
        long sum = 0;
        for (byte b : data) {
            sum += b & 0xFF;
        }
        return (int) (sum % 360);
    }
}

interface ChunkSource {
    byte[] read();

    void close();
}

interface CompletionListener {
    void complete(HarmonicBufferedStream.Result result);
}

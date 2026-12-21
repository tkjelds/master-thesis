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

    public enum State { OPEN, READING, COMPLETING, CLOSED, FAILED }

    public static final class Result {
        private final byte[] buffered;
        private final long byteCount;
        private final int phase;
        private final Throwable failure;

        Result(byte[] buffered, long byteCount, int phase, Throwable failure) {
            this.buffered = buffered;
            this.byteCount = byteCount;
            this.phase = phase;
            this.failure = failure;
        }

        public byte[] getBuffered() {
            return copyOf(buffered, buffered.length);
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
        private final byte[] buffered;
        private final long byteCount;
        private final int phase;
        private final State state;

        Snapshot(byte[] buffered, long byteCount, int phase, State state) {
            this.buffered = buffered;
            this.byteCount = byteCount;
            this.phase = phase;
            this.state = state;
        }

        public byte[] getBuffered() {
            return copyOf(buffered, buffered.length);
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

    private final Object lock = new Object();
    private ChunkSource source;
    private CompletionListener listener;
    private State state = State.OPEN;
    private Thread readerThread;
    private boolean closeRequested;
    private byte[] buffer = new byte[0];
    private int size;
    private long byteCount;
    private int phase;

    public HarmonicBufferedStream(ChunkSource source, CompletionListener listener) {
        if (source == null || listener == null) {
            throw new NullPointerException("source and listener must not be null");
        }
        this.source = source;
        this.listener = listener;
    }

    public byte[] readChunk() throws InterruptedException {
        ChunkSource src = null;
        synchronized (lock) {
            Thread me = Thread.currentThread();
            while (state == State.READING) {
                if (readerThread == me) {
                    throw new IllegalStateException("readChunk re-entered from source.read");
                }
                lock.wait();
            }
            if (state != State.OPEN) {
                return null;
            }
            state = State.READING;
            readerThread = me;
            src = source;
        }

        byte[] chunk = null;
        Throwable failure = null;
        try {
            chunk = src.read();
        } catch (Throwable t) {
            failure = t;
        }

        byte[] own = null;
        if (failure == null && chunk != null) {
            own = copyOf(chunk, chunk.length);
        }

        boolean complete;
        CompletionListener lst = null;
        synchronized (lock) {
            readerThread = null;
            if (own != null) {
                append(own);
            }
            complete = failure != null || chunk == null || closeRequested;
            if (complete) {
                state = State.COMPLETING;
                lst = listener;
            } else {
                state = State.OPEN;
                lock.notifyAll();
            }
        }

        if (!complete) {
            return own;
        }

        Throwable primary = runCompletion(failure, src, lst);
        if (primary != null) {
            rethrow(primary);
        }
        return own;
    }

    public void close() {
        ChunkSource src = null;
        CompletionListener lst = null;
        synchronized (lock) {
            if (state == State.READING) {
                closeRequested = true;
                return;
            }
            if (state != State.OPEN) {
                return;
            }
            state = State.COMPLETING;
            src = source;
            lst = listener;
        }
        Throwable primary = runCompletion(null, src, lst);
        if (primary != null) {
            rethrow(primary);
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            return new Snapshot(copyOf(buffer, size), byteCount, phase, state);
        }
    }

    // Called with lock held.
    private void append(byte[] data) {
        int needed = size + data.length;
        if (needed > buffer.length) {
            int cap = buffer.length * 2;
            if (cap < needed) {
                cap = needed;
            }
            byte[] nb = new byte[cap];
            System.arraycopy(buffer, 0, nb, 0, size);
            buffer = nb;
        }
        System.arraycopy(data, 0, buffer, size, data.length);
        size = needed;
        byteCount += data.length;
        int p = phase;
        for (int i = 0; i < data.length; i++) {
            p = (p + (data[i] & 0xFF)) % 360;
        }
        phase = p;
    }

    // Runs outside the lock. Caller has already set state to COMPLETING.
    private Throwable runCompletion(Throwable initial, ChunkSource src, CompletionListener lst) {
        Throwable primary = initial;
        try {
            try {
                src.close();
            } catch (Throwable t) {
                primary = combine(primary, t);
            }

            Result result;
            synchronized (lock) {
                result = new Result(copyOf(buffer, size), byteCount, phase, primary);
            }

            try {
                lst.complete(result);
            } catch (Throwable t) {
                primary = combine(primary, t);
            }
        } finally {
            synchronized (lock) {
                state = (primary == null) ? State.CLOSED : State.FAILED;
                source = null;
                listener = null;
                lock.notifyAll();
            }
        }
        return primary;
    }

    private static Throwable combine(Throwable first, Throwable later) {
        if (first == null) {
            return later;
        }
        if (later != null && later != first) {
            first.addSuppressed(later);
        }
        return first;
    }

    private static void rethrow(Throwable t) {
        if (t instanceof RuntimeException) {
            throw (RuntimeException) t;
        }
        if (t instanceof Error) {
            throw (Error) t;
        }
        throw new IllegalStateException(t);
    }

    private static byte[] copyOf(byte[] src, int len) {
        byte[] r = new byte[len];
        System.arraycopy(src, 0, r, 0, len);
        return r;
    }
}

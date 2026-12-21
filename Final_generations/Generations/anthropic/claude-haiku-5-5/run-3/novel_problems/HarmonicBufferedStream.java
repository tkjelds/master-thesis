@HarmonicBufferedStream.ThreadSafe
public final class HarmonicBufferedStream {
    @interface ThreadSafe {}


    private final Object lock = new Object();

    private ChunkSource source;
    private CompletionListener listener;

    private State state = State.OPEN;
    private Thread readerThread;
    private boolean closeRequested;

    private byte[] buffer = new byte[64];
    private int count;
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
        ChunkSource src;
        synchronized (lock) {
            while (state == State.READING) {
                if (readerThread == Thread.currentThread()) {
                    throw new IllegalStateException("readChunk reentered from source.read");
                }
                lock.wait();
            }
            if (state != State.OPEN) {
                return null;
            }
            state = State.READING;
            readerThread = Thread.currentThread();
            src = source;
        }

        byte[] chunk = null;
        RuntimeException readFailure = null;
        try {
            chunk = src.read();
        } catch (RuntimeException e) {
            readFailure = e;
        }

        byte[] delivered = null;
        if (readFailure == null && chunk != null) {
            delivered = chunk.clone();
        }

        boolean mustComplete;
        synchronized (lock) {
            readerThread = null;
            if (delivered != null) {
                appendLocked(delivered);
            }
            if (readFailure != null || chunk == null || closeRequested) {
                state = State.COMPLETING;
                mustComplete = true;
            } else {
                state = State.OPEN;
                mustComplete = false;
            }
            lock.notifyAll();
        }

        if (!mustComplete) {
            return delivered;
        }
        finishCompletion(readFailure);
        return delivered;
    }

    public void close() {
        boolean claimed = false;
        synchronized (lock) {
            if (state == State.OPEN) {
                state = State.COMPLETING;
                claimed = true;
                lock.notifyAll();
            } else if (state == State.READING) {
                closeRequested = true;
            } else {
                return;
            }
        }
        if (claimed) {
            finishCompletion(null);
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            byte[] copy = new byte[count];
            System.arraycopy(buffer, 0, copy, 0, count);
            return new Snapshot(copy, count, phase, state);
        }
    }

    // Must be called while holding lock.
    private void appendLocked(byte[] data) {
        int need = count + data.length;
        if (need > buffer.length) {
            int cap = Math.max(need, buffer.length * 2);
            byte[] nb = new byte[cap];
            System.arraycopy(buffer, 0, nb, 0, count);
            buffer = nb;
        }
        System.arraycopy(data, 0, buffer, count, data.length);
        count = need;
        int p = phase;
        for (int i = 0; i < data.length; i++) {
            p = (p + (data[i] & 0xFF)) % 360;
        }
        phase = p;
    }

    // Called only by the thread that claimed completion (state is COMPLETING).
    private void finishCompletion(RuntimeException primary) {
        ChunkSource src;
        CompletionListener lst;
        byte[] data;
        int cnt;
        int ph;
        synchronized (lock) {
            src = source;
            lst = listener;
            cnt = count;
            ph = phase;
            data = new byte[cnt];
            System.arraycopy(buffer, 0, data, 0, cnt);
        }

        RuntimeException failure = primary;
        boolean ok = false;
        try {
            try {
                src.close();
            } catch (RuntimeException e) {
                failure = addError(failure, e);
            }

            Result result = new Result(data, cnt, ph, failure);
            try {
                lst.complete(result);
            } catch (RuntimeException e) {
                failure = addError(failure, e);
            }
            ok = true;
        } finally {
            synchronized (lock) {
                state = (ok && failure == null) ? State.CLOSED : State.FAILED;
                source = null;
                listener = null;
                lock.notifyAll();
            }
        }

        if (failure != null) {
            throw failure;
        }
    }

    private static RuntimeException addError(RuntimeException primary, RuntimeException later) {
        if (primary == null) {
            return later;
        }
        if (primary != later) {
            primary.addSuppressed(later);
        }
        return primary;
    }
}

interface ChunkSource {
    byte[] read();

    void close();
}

interface CompletionListener {
    void complete(Result result);
}

enum State {
    OPEN,
    READING,
    COMPLETING,
    CLOSED,
    FAILED
}

@Result.ThreadSafe
final class Result {
    @interface ThreadSafe {}

    private final byte[] bytes;
    private final int byteCount;
    private final int phase;
    private final RuntimeException failure;

    Result(byte[] bytes, int byteCount, int phase, RuntimeException failure) {
        this.bytes = bytes;
        this.byteCount = byteCount;
        this.phase = phase;
        this.failure = failure;
    }

    public byte[] getBytes() {
        return bytes.clone();
    }

    public int getByteCount() {
        return byteCount;
    }

    public int getPhase() {
        return phase;
    }

    public RuntimeException getFailure() {
        return failure;
    }
}

@Snapshot.ThreadSafe
final class Snapshot {
    @interface ThreadSafe {}

    private final byte[] bytes;
    private final int byteCount;
    private final int phase;
    private final State state;

    Snapshot(byte[] bytes, int byteCount, int phase, State state) {
        this.bytes = bytes;
        this.byteCount = byteCount;
        this.phase = phase;
        this.state = state;
    }

    public byte[] getBytes() {
        return bytes.clone();
    }

    public int getByteCount() {
        return byteCount;
    }

    public int getPhase() {
        return phase;
    }

    public State getState() {
        return state;
    }
}

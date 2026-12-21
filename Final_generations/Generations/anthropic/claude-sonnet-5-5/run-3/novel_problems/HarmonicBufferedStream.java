import java.io.Serializable;

interface ChunkSource {
    byte[] read();
    void close();
}

interface CompletionListener {
    void complete(Result result);
}

enum State {
    OPEN, READING, COMPLETING, CLOSED, FAILED
}

@Result.ThreadSafe
final class Result {
    @interface ThreadSafe {}

    private final byte[] buffer;
    private final int byteCount;
    private final int phase;
    private final Throwable failure;

    Result(byte[] buffer, int byteCount, int phase, Throwable failure) {
        this.buffer = buffer.clone();
        this.byteCount = byteCount;
        this.phase = phase;
        this.failure = failure;
    }

    public byte[] buffer() {
        return buffer.clone();
    }

    public int byteCount() {
        return byteCount;
    }

    public int phase() {
        return phase;
    }

    public Throwable failure() {
        return failure;
    }
}

@Snapshot.ThreadSafe
final class Snapshot {
    @interface ThreadSafe {}

    private final byte[] buffer;
    private final int byteCount;
    private final int phase;
    private final State state;

    Snapshot(byte[] buffer, int byteCount, int phase, State state) {
        this.buffer = buffer.clone();
        this.byteCount = byteCount;
        this.phase = phase;
        this.state = state;
    }

    public byte[] buffer() {
        return buffer.clone();
    }

    public int byteCount() {
        return byteCount;
    }

    public int phase() {
        return phase;
    }

    public State state() {
        return state;
    }
}

@HarmonicBufferedStream.ThreadSafe
public class HarmonicBufferedStream {
    @interface ThreadSafe {}

    private final Object lock = new Object();

    // All below guarded by lock.
    private State state = State.OPEN;
    private byte[] buffer = new byte[64];
    private int count = 0;
    private int phase = 0;
    private boolean closeRequested = false;
    private ChunkSource source;
    private CompletionListener listener;

    public HarmonicBufferedStream(ChunkSource source, CompletionListener listener) {
        if (source == null || listener == null) {
            throw new NullPointerException();
        }
        this.source = source;
        this.listener = listener;
    }

    public byte[] readChunk() throws InterruptedException {
        ChunkSource src;
        synchronized (lock) {
            while (true) {
                if (state == State.COMPLETING || state == State.CLOSED || state == State.FAILED) {
                    return null;
                }
                if (state == State.READING) {
                    lock.wait();
                    continue;
                }
                // OPEN
                state = State.READING;
                src = source;
                break;
            }
        }

        byte[] chunk = null;
        Throwable readFailure = null;
        try {
            chunk = src.read();
        } catch (Throwable t) {
            readFailure = t;
        }

        byte[] result = null;
        boolean complete = false;
        ChunkSource completeSrc = null;
        CompletionListener completeListener = null;
        synchronized (lock) {
            if (readFailure == null && chunk != null) {
                byte[] copy = chunk.clone();
                append(copy);
                result = chunk.clone();
            }
            if (readFailure != null || chunk == null || closeRequested) {
                state = State.COMPLETING;
                complete = true;
                completeSrc = source;
                completeListener = listener;
            } else {
                state = State.OPEN;
            }
            lock.notifyAll();
        }
        if (complete) {
            finish(completeSrc, completeListener, readFailure);
        }
        return result;
    }

    public void close() {
        ChunkSource src;
        CompletionListener lis;
        synchronized (lock) {
            if (state == State.OPEN) {
                state = State.COMPLETING;
                src = source;
                lis = listener;
                lock.notifyAll();
            } else {
                if (state == State.READING) {
                    closeRequested = true;
                }
                return;
            }
        }
        finish(src, lis, null);
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            byte[] copy = new byte[count];
            System.arraycopy(buffer, 0, copy, 0, count);
            return new Snapshot(copy, count, phase, state);
        }
    }

    // Must be called with lock held.
    private void append(byte[] data) {
        int needed = count + data.length;
        if (needed > buffer.length) {
            int cap = buffer.length;
            while (cap < needed) {
                cap = cap * 2;
                if (cap <= 0) {
                    cap = needed;
                }
            }
            byte[] nb = new byte[cap];
            System.arraycopy(buffer, 0, nb, 0, count);
            buffer = nb;
        }
        System.arraycopy(data, 0, buffer, count, data.length);
        int p = phase;
        for (int i = 0; i < data.length; i++) {
            p = (p + (data[i] & 0xFF)) % 360;
        }
        phase = p;
        count = needed;
    }

    private static Throwable merge(Throwable existing, Throwable next) {
        if (existing == null) {
            return next;
        }
        if (existing != next) {
            existing.addSuppressed(next);
        }
        return existing;
    }

    private void finish(ChunkSource src, CompletionListener lis, Throwable error) {
        try {
            try {
                src.close();
            } catch (Throwable t) {
                error = merge(error, t);
            }
            Result res;
            synchronized (lock) {
                byte[] copy = new byte[count];
                System.arraycopy(buffer, 0, copy, 0, count);
                res = new Result(copy, count, phase, error);
            }
            try {
                lis.complete(res);
            } catch (Throwable t) {
                error = merge(error, t);
            }
        } catch (Throwable t) {
            error = merge(error, t);
        } finally {
            synchronized (lock) {
                state = (error != null) ? State.FAILED : State.CLOSED;
                source = null;
                listener = null;
                lock.notifyAll();
            }
        }
        if (error != null) {
            if (error instanceof RuntimeException) {
                throw (RuntimeException) error;
            }
            if (error instanceof Error) {
                throw (Error) error;
            }
            throw new RuntimeException(error);
        }
    }
}

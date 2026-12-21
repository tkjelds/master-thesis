import java.io.Serializable;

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

    private final byte[] bytes;
    private final int count;
    private final int phase;
    private final RuntimeException failure;

    Result(byte[] bytes, int count, int phase, RuntimeException failure) {
        this.bytes = bytes;
        this.count = count;
        this.phase = phase;
        this.failure = failure;
    }

    public byte[] getBytes() {
        return bytes.clone();
    }

    public int getCount() {
        return count;
    }

    public int getPhase() {
        return phase;
    }

    public RuntimeException getFailure() {
        return failure;
    }
}

@HarmonicBufferedStream.ThreadSafe
public class HarmonicBufferedStream {
    @interface ThreadSafe {}


    public enum State { OPEN, READING, COMPLETING, CLOSED, FAILED }

    public static final class Snapshot {
        private final byte[] buffer;
        private final int byteCount;
        private final int phase;
        private final State state;

        Snapshot(byte[] buffer, int byteCount, int phase, State state) {
            this.buffer = buffer;
            this.byteCount = byteCount;
            this.phase = phase;
            this.state = state;
        }

        public byte[] getBuffer() {
            return buffer.clone();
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

    private final Object lock = new Object();

    // guarded by lock
    private ChunkSource source;
    private CompletionListener listener;
    private State state = State.OPEN;
    private byte[] data = new byte[64];
    private int count = 0;
    private int phase = 0;
    private boolean closeRequested = false;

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
                if (closeRequested) {
                    // should not normally happen; be safe and do not read
                    return null;
                }
                state = State.READING;
                src = source;
                break;
            }
        }

        byte[] chunk = null;
        RuntimeException readFailure = null;
        try {
            chunk = src.read();
            if (chunk != null) {
                chunk = chunk.clone();
            }
        } catch (RuntimeException e) {
            readFailure = e;
        } catch (Error e) {
            synchronized (lock) {
                // Release the read slot so others are not stranded.
                state = State.OPEN;
                lock.notifyAll();
            }
            throw e;
        }

        boolean complete = false;
        synchronized (lock) {
            if (readFailure != null || chunk == null) {
                state = State.COMPLETING;
                complete = true;
            } else {
                append(chunk);
                if (closeRequested) {
                    state = State.COMPLETING;
                    complete = true;
                } else {
                    state = State.OPEN;
                }
            }
            lock.notifyAll();
        }

        if (complete) {
            complete(readFailure);
        }
        return chunk == null ? null : chunk.clone();
    }

    public void close() {
        synchronized (lock) {
            if (state == State.COMPLETING || state == State.CLOSED || state == State.FAILED) {
                return;
            }
            if (state == State.READING) {
                closeRequested = true;
                return;
            }
            closeRequested = true;
            state = State.COMPLETING;
            lock.notifyAll();
        }
        complete(null);
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            byte[] copy = new byte[count];
            System.arraycopy(data, 0, copy, 0, count);
            return new Snapshot(copy, count, phase, state);
        }
    }

    // must hold lock
    private void append(byte[] chunk) {
        int needed = count + chunk.length;
        if (needed < 0) {
            throw new IllegalStateException("buffer too large");
        }
        if (needed > data.length) {
            long newLen = Math.max((long) data.length * 2, (long) needed);
            if (newLen > Integer.MAX_VALUE - 8) {
                newLen = Integer.MAX_VALUE - 8;
            }
            byte[] nd = new byte[(int) newLen];
            System.arraycopy(data, 0, nd, 0, count);
            data = nd;
        }
        System.arraycopy(chunk, 0, data, count, chunk.length);
        int p = phase;
        for (int i = 0; i < chunk.length; i++) {
            p = (p + (chunk[i] & 0xFF)) % 360;
        }
        phase = p;
        count = needed;
    }

    // Called by the thread that claimed completion (state == COMPLETING), outside the lock.
    private void complete(RuntimeException readFailure) {
        RuntimeException error = readFailure;
        ChunkSource src;
        CompletionListener lis;
        synchronized (lock) {
            src = source;
            lis = listener;
        }
        try {
            try {
                src.close();
            } catch (RuntimeException e) {
                if (error == null) {
                    error = e;
                } else if (e != error) {
                    error.addSuppressed(e);
                }
            }

            Result result;
            synchronized (lock) {
                byte[] copy = new byte[count];
                System.arraycopy(data, 0, copy, 0, count);
                result = new Result(copy, count, phase, error);
            }

            try {
                lis.complete(result);
            } catch (RuntimeException e) {
                if (error == null) {
                    error = e;
                } else if (e != error) {
                    error.addSuppressed(e);
                }
            }
        } finally {
            boolean failed = error != null;
            synchronized (lock) {
                state = failed ? State.FAILED : State.CLOSED;
                source = null;
                listener = null;
                lock.notifyAll();
            }
        }
        if (error != null) {
            throw error;
        }
    }
}

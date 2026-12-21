import java.lang.*;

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
    private final Throwable failure;

    Result(byte[] bytes, int count, int phase, Throwable failure) {
        this.bytes = bytes;
        this.count = count;
        this.phase = phase;
        this.failure = failure;
    }

    public byte[] bytes() {
        return bytes.clone();
    }

    public byte[] getBytes() {
        return bytes.clone();
    }

    public int count() {
        return count;
    }

    public int getCount() {
        return count;
    }

    public int phase() {
        return phase;
    }

    public int getPhase() {
        return phase;
    }

    public Throwable failure() {
        return failure;
    }

    public Throwable getFailure() {
        return failure;
    }
}

@HarmonicBufferedStream.ThreadSafe
public class HarmonicBufferedStream {
    @interface ThreadSafe {}


    public enum State {
        OPEN, READING, COMPLETING, CLOSED, FAILED
    }

    public static final class Snapshot {
        private final byte[] buffer;
        private final int count;
        private final int phase;
        private final State state;

        Snapshot(byte[] buffer, int count, int phase, State state) {
            this.buffer = buffer;
            this.count = count;
            this.phase = phase;
            this.state = state;
        }

        public byte[] buffer() {
            return buffer.clone();
        }

        public byte[] getBuffer() {
            return buffer.clone();
        }

        public int count() {
            return count;
        }

        public int getCount() {
            return count;
        }

        public int phase() {
            return phase;
        }

        public int getPhase() {
            return phase;
        }

        public State state() {
            return state;
        }

        public State getState() {
            return state;
        }
    }

    private final Object lock = new Object();

    // All guarded by lock
    private ChunkSource source;
    private CompletionListener listener;
    private State state = State.OPEN;
    private boolean closeRequested;
    private byte[] buffer = new byte[64];
    private int count;
    private int phase;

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
                if (closeRequested) {
                    return null;
                }
                if (state == State.READING) {
                    lock.wait();
                    continue;
                }
                state = State.READING;
                src = source;
                break;
            }
        }

        byte[] chunk = null;
        Throwable err = null;
        try {
            chunk = src.read();
        } catch (Throwable t) {
            err = t;
        }
        byte[] copy = null;
        if (err == null && chunk != null) {
            try {
                copy = chunk.clone();
            } catch (Throwable t) {
                err = t;
            }
        }

        boolean complete;
        synchronized (lock) {
            if (err == null && copy != null) {
                append(copy);
            }
            complete = err != null || copy == null || closeRequested;
            state = complete ? State.COMPLETING : State.OPEN;
            lock.notifyAll();
        }
        if (complete) {
            finish(err);
        }
        return copy == null ? null : copy.clone();
    }

    public void close() {
        synchronized (lock) {
            if (state == State.OPEN) {
                state = State.COMPLETING;
                lock.notifyAll();
            } else if (state == State.READING) {
                closeRequested = true;
                return;
            } else {
                return;
            }
        }
        finish(null);
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            return new Snapshot(copyBuffer(), count, phase, state);
        }
    }

    // Must hold lock.
    private void append(byte[] chunk) {
        int needed = count + chunk.length;
        if (needed < 0) {
            throw new IllegalStateException("buffer too large");
        }
        if (needed > buffer.length) {
            long cap = (long) buffer.length * 2;
            if (cap < needed) {
                cap = needed;
            }
            if (cap > Integer.MAX_VALUE - 8) {
                cap = Math.max(needed, Integer.MAX_VALUE - 8);
            }
            byte[] nb = new byte[(int) cap];
            System.arraycopy(buffer, 0, nb, 0, count);
            buffer = nb;
        }
        System.arraycopy(chunk, 0, buffer, count, chunk.length);
        int p = phase;
        for (int i = 0; i < chunk.length; i++) {
            p = (p + (chunk[i] & 0xff)) % 360;
        }
        phase = p;
        count = needed;
    }

    // Must hold lock.
    private byte[] copyBuffer() {
        byte[] out = new byte[count];
        System.arraycopy(buffer, 0, out, 0, count);
        return out;
    }

    private static Throwable merge(Throwable first, Throwable later) {
        if (first == null) {
            return later;
        }
        if (first != later) {
            first.addSuppressed(later);
        }
        return first;
    }

    // Called by the thread that claimed completion (state == COMPLETING).
    private void finish(Throwable error) {
        ChunkSource src;
        CompletionListener lst;
        synchronized (lock) {
            src = source;
            lst = listener;
        }
        Throwable err = error;
        try {
            src.close();
        } catch (Throwable t) {
            err = merge(err, t);
        }
        Result result;
        synchronized (lock) {
            result = new Result(copyBuffer(), count, phase, err);
        }
        try {
            lst.complete(result);
        } catch (Throwable t) {
            err = merge(err, t);
        }
        synchronized (lock) {
            state = err != null ? State.FAILED : State.CLOSED;
            source = null;
            listener = null;
            lock.notifyAll();
        }
        if (err != null) {
            if (err instanceof RuntimeException) {
                throw (RuntimeException) err;
            }
            if (err instanceof Error) {
                throw (Error) err;
            }
            throw new RuntimeException(err);
        }
    }
}

@HarmonicBufferedStream.ThreadSafe
public class HarmonicBufferedStream {
    @interface ThreadSafe {}

    private static final int OPEN = 0;
    private static final int READING = 1;
    private static final int COMPLETING = 2;
    private static final int CLOSED = 3;
    private static final int FAILED = 4;

    private ChunkSource source;
    private CompletionListener listener;
    private volatile int state = OPEN;
    private byte[] buffer;
    private int count;
    private int phase;

    public HarmonicBufferedStream(ChunkSource source, CompletionListener listener) {
        this.source = source;
        this.listener = listener;
    }

    public byte[] readChunk() throws InterruptedException {
        synchronized (this) {
            while (state == READING || state == COMPLETING) {
                wait();
            }
            if (state != OPEN) {
                return null;
            }
        }

        state = READING;

        try {
            byte[] chunk = source.read();
            if (chunk == null) {
                complete(new Result(buffer, count, phase));
            } else {
                byte[] newBuffer = new byte[buffer == null ? chunk.length : buffer.length + chunk.length];
                if (buffer != null) {
                    System.arraycopy(buffer, 0, newBuffer, 0, buffer.length);
                }
                System.arraycopy(chunk, 0, newBuffer, buffer == null ? 0 : buffer.length, chunk.length);
                buffer = newBuffer;
                count += chunk.length;
                phase = (phase + sum(chunk)) % 360;
            }
        } catch (RuntimeException e) {
            state = FAILED;
            notifyAll();
            throw e;
        } finally {
            synchronized (this) {
                state = OPEN;
                notifyAll();
            }
        }

        return buffer == null ? null : buffer.clone();
    }

    public void close() {
        synchronized (this) {
            if (state == CLOSED || state == FAILED) {
                return;
            }
        }

        boolean shouldComplete = false;
        synchronized (this) {
            if (state == READING || state == COMPLETING) {
                state = COMPLETING;
            } else {
                state = CLOSED;
                shouldComplete = true;
            }
        }

        if (shouldComplete) {
            try {
                source.close();
                complete(new Result(buffer, count, phase));
            } catch (RuntimeException e) {
                state = FAILED;
                notifyAll();
                throw e;
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (this) {
            return new Snapshot(buffer == null ? 0 : buffer.length, phase, state);
        }
    }

    private int sum(byte[] array) {
        int sum = 0;
        for (byte b : array) {
            sum += b & 0xFF;
        }
        return sum;
    }

    private void complete(Result result) {
        synchronized (this) {
            if (state != COMPLETING && state != CLOSED) {
                return;
            }
        }

        state = CLOSED;

        try {
            listener.complete(result);
        } catch (RuntimeException e) {
            state = FAILED;
            notifyAll();
            throw new RuntimeException("Listener failed", e);
        } finally {
            source = null;
            listener = null;
        }
    }

    public static class Snapshot {
        public final int count;
        public final int phase;
        public final int state;

        Snapshot(int count, int phase, int state) {
            this.count = count;
            this.phase = phase;
            this.state = state;
        }
    }

    public static class Result {
        public final byte[] data;
        public final int count;
        public final int phase;

        Result(byte[] data, int count, int phase) {
            this.data = data == null ? new byte[0] : data.clone();
            this.count = count;
            this.phase = phase;
        }
    }

    public interface ChunkSource {
        byte[] read();
        void close();
    }

    public interface CompletionListener {
        void complete(Result result);
    }
}

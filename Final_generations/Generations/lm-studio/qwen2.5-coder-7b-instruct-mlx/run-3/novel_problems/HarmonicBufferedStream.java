@HarmonicBufferedStream.ThreadSafe
public class HarmonicBufferedStream {
    @interface ThreadSafe {}

    private enum State { OPEN, READING, COMPLETING, CLOSED, FAILED }
    private final ChunkSource source;
    private CompletionListener listener;
    private byte[] buffer;
    private int count;
    private int phase;
    private State state = State.OPEN;
    private byte[] currentChunk;
    private Exception failure;

    public HarmonicBufferedStream(ChunkSource source, CompletionListener listener) {
        this.source = source;
        this.listener = listener;
    }

    public byte[] readChunk() throws InterruptedException {
        while (true) {
            synchronized (this) {
                switch (state) {
                    case OPEN:
                        state = State.READING;
                        break;
                    case READING:
                        this.wait();
                        continue;
                    case COMPLETING:
                    case CLOSED:
                    case FAILED:
                        return null;
                }
            }

            byte[] chunk = currentChunk != null ? currentChunk.clone() : null;
            if (chunk != null) {
                return chunk;
            }

            synchronized (this) {
                state = State.COMPLETING;
                break;
            }
        }

        try {
            currentChunk = source.read();
            if (currentChunk != null) {
                count += currentChunk.length;
                phase = (phase + sumBytes(currentChunk)) % 360;
            }
        } catch (Exception e) {
            synchronized (this) {
                state = State.FAILED;
                failure = e;
            }
        } finally {
            synchronized (this) {
                state = State.COMPLETING;
            }
        }

        return currentChunk != null ? currentChunk.clone() : null;
    }

    public void close() {
        synchronized (this) {
            if (state == State.CLOSED || state == State.FAILED) {
                return;
            }
        }

        boolean needToComplete = false;

        synchronized (this) {
            if (state == State.OPEN || state == State.READING) {
                state = state == State.READING ? State.CLOSED : State.FAILED;
                needToComplete = true;
            } else if (state == State.COMPLETING) {
                state = State.CLOSED;
            }
        }

        if (needToComplete && currentChunk != null) {
            byte[] result = complete(currentChunk, count, phase);
            listener.complete(result);
        }
    }

    public Result snapshot() {
        synchronized (this) {
            if (state == State.FAILED && failure != null) {
                throw new IllegalStateException(failure);
            }
        }

        byte[] snapshotBuffer = buffer != null ? buffer.clone() : null;
        int snapshotCount = count;
        int snapshotPhase = phase;
        State snapshotState;

        synchronized (this) {
            if (state == State.FAILED && failure != null) {
                throw new IllegalStateException(failure);
            }
            snapshotState = state;
        }

        if (snapshotBuffer == null) {
            return new Result(null, 0, 0);
        }

        return new Result(snapshotBuffer, snapshotCount, snapshotPhase, snapshotState != State.OPEN);
    }

    private int sumBytes(byte[] array) {
        int sum = 0;
        for (byte b : array) {
            sum += b & 0xff;
        }
        return sum;
    }

    private Result complete(byte[] chunk, int count, int phase) {
        try {
            source.close();
        } catch (Exception e) {
            failure = new Exception("Close failed", failure);
            if (e != failure) {
                failure.addSuppressed(e);
            }
        } finally {
            listener.complete(new Result(chunk, count, phase, failure != null));
            state = State.CLOSED;
        }
        return new Result(chunk, count, phase, failure != null);
    }

    public static class ChunkSource {
        public byte[] read() { return null; }
        public void close() {}
    }

    public static class CompletionListener {
        public void complete(Result result) {}
    }

    public static class Result {
        private byte[] data;
        private int count;
        private int phase;
        private boolean failed;

        public Result(byte[] data, int count, int phase, boolean failed) {
            this.data = data;
            this.count = count;
            this.phase = phase;
            this.failed = failed;
        }

        public byte[] getData() { return data; }
        public int getCount() { return count; }
        public int getPhase() { return phase; }
        public boolean isFailed() { return failed; }
    }
}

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
    private byte[] buffer;
    private int count;
    private int phase;
    private int state = OPEN;

    public HarmonicBufferedStream(ChunkSource source, CompletionListener listener) {
        this.source = source;
        this.listener = listener;
    }

    public byte[] readChunk() throws InterruptedException {
        synchronized (this) {
            while (true) {
                if (state == CLOSED || state == FAILED) {
                    throw new IllegalStateException("Stream is closed or failed");
                }
                if (state == READING) {
                    wait();
                } else {
                    state = READING;
                    break;
                }
            }
        }

        byte[] chunk;
        try {
            synchronized (this) {
                if (state == COMPLETING) {
                    wait();
                } else {
                    chunk = source.read();
                    count += (chunk == null ? 0 : chunk.length);
                    if (chunk != null) {
                        for (byte b : chunk) {
                            phase = (phase + (b & 0xFF)) % 360;
                        }
                    } else {
                        state = COMPLETING;
                        if (Thread.currentThread().isInterrupted()) {
                            source.close();
                            listener.complete(new Result(buffer, count, phase, null));
                        } else {
                            try {
                                source.close();
                                listener.complete(new Result(buffer, count, phase, null));
                            } catch (RuntimeException e) {
                                state = FAILED;
                                throw e;
                            }
                        }
                    }
                }
            }

            return chunk == null ? null : new byte[0]; // Detach the chunk
        } catch (InterruptedException e) {
            synchronized (this) {
                state = COMPLETING;
            }
            source.close();
            listener.complete(new Result(buffer, count, phase, e));
            Thread.currentThread().interrupt();
            return null;
        } catch (RuntimeException e) {
            synchronized (this) {
                state = FAILED;
            }
            source.close();
            listener.complete(new Result(buffer, count, phase, e));
            throw e;
        }
    }

    public void close() {
        synchronized (this) {
            if (state != OPEN && state != COMPLETING) {
                return;
            }
            state = CLOSED;

            if (Thread.currentThread().isInterrupted()) {
                source.close();
                listener.complete(new Result(buffer, count, phase, null));
            } else {
                if (state == COMPLETING) {
                    try {
                        source.close();
                        listener.complete(new Result(buffer, count, phase, null));
                    } catch (RuntimeException e) {
                        state = FAILED;
                        throw e;
                    }
                } else {
                    readChunk();
                }
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (this) {
            while (state == READING || state == COMPLETING) {
                try {
                    wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        return new Snapshot(buffer, count, phase);
    }

    public static class ChunkSource {
        public abstract byte[] read();
        public abstract void close();
    }

    public static class CompletionListener {
        public abstract void complete(Result result) throws RuntimeException;
    }

    public static class Result {
        private final byte[] bytes;
        private final int count;
        private final int phase;
        private final Throwable error;

        public Result(byte[] bytes, int count, int phase, Throwable error) {
            this.bytes = bytes;
            this.count = count;
            this.phase = phase;
            this.error = error;
        }

        public byte[] getBytes() {
            return bytes;
        }

        public int getCount() {
            return count;
        }

        public int getPhase() {
            return phase;
        }

        public Throwable getError() {
            return error;
        }
    }

    public static class Snapshot {
        private final byte[] bytes;
        private final int count;
        private final int phase;

        public Snapshot(byte[] bytes, int count, int phase) {
            this.bytes = bytes;
            this.count = count;
            this.phase = phase;
        }

        public byte[] getBytes() {
            return bytes;
        }

        public int getCount() {
            return count;
        }

        public int getPhase() {
            return phase;
        }
    }
}

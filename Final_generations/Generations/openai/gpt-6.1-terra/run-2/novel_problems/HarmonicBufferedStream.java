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

    public enum State {
        OPEN, READING, COMPLETING, CLOSED, FAILED
    }

    public static final class Snapshot {
        private final byte[] bytes;
        private final long byteCount;
        private final int phase;
        private final State state;

        private Snapshot(byte[] bytes, long byteCount, int phase, State state) {
            this.bytes = bytes;
            this.byteCount = byteCount;
            this.phase = phase;
            this.state = state;
        }

        public byte[] getBytes() {
            return copy(bytes, bytes.length);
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

    public static final class Result {
        private final byte[] bytes;
        private final long byteCount;
        private final int phase;
        private final Throwable failure;

        private Result(byte[] bytes, long byteCount, int phase, Throwable failure) {
            this.bytes = bytes;
            this.byteCount = byteCount;
            this.phase = phase;
            this.failure = failure;
        }

        public byte[] getBytes() {
            return copy(bytes, bytes.length);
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

    private final Object monitor = new Object();

    private ChunkSource source;
    private CompletionListener listener;
    private State state = State.OPEN;
    private boolean closeRequested;
    private byte[] buffer = new byte[0];
    private int size;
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
            while (state == State.READING && !closeRequested) {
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
            byte[] input = currentSource.read();
            if (input != null) {
                chunk = copy(input, input.length);
            }
        } catch (Throwable error) {
            failure = error;
        }

        boolean complete;
        synchronized (monitor) {
            if (failure == null && chunk != null) {
                try {
                    append(chunk);
                } catch (Throwable error) {
                    failure = error;
                }
            }

            complete = failure != null || chunk == null || closeRequested;
            state = complete ? State.COMPLETING : State.OPEN;
            monitor.notifyAll();
        }

        if (complete) {
            finish(failure);
        }
        return chunk;
    }

    public void close() {
        synchronized (monitor) {
            if (state == State.READING) {
                closeRequested = true;
                monitor.notifyAll();
                return;
            }
            if (state != State.OPEN) {
                return;
            }
            closeRequested = true;
            state = State.COMPLETING;
            monitor.notifyAll();
        }

        finish(null);
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            return new Snapshot(copy(buffer, size), size, phase, state);
        }
    }

    // Called only with monitor held. Changes are committed after allocation.
    private void append(byte[] chunk) {
        long required = (long) size + chunk.length;
        if (required > Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Buffered stream exceeds array capacity");
        }

        byte[] target = buffer;
        if (required > target.length) {
            long capacity = target.length == 0 ? 1 : (long) target.length * 2;
            if (capacity < required) {
                capacity = required;
            }
            if (capacity > Integer.MAX_VALUE) {
                capacity = Integer.MAX_VALUE;
            }
            target = new byte[(int) capacity];
            System.arraycopy(buffer, 0, target, 0, size);
        }

        int newPhase = phase;
        for (int i = 0; i < chunk.length; i++) {
            newPhase = (newPhase + (chunk[i] & 0xff)) % 360;
        }
        System.arraycopy(chunk, 0, target, size, chunk.length);

        buffer = target;
        size = (int) required;
        phase = newPhase;
    }

    // The caller has already claimed completion by setting COMPLETING.
    private void finish(Throwable readFailure) {
        ChunkSource currentSource;
        CompletionListener currentListener;
        synchronized (monitor) {
            currentSource = source;
            currentListener = listener;
        }

        Throwable failure = readFailure;
        try {
            try {
                currentSource.close();
            } catch (Throwable error) {
                failure = combine(failure, error);
            }

            Result result;
            synchronized (monitor) {
                result = new Result(copy(buffer, size), size, phase, failure);
            }

            try {
                currentListener.complete(result);
            } catch (Throwable error) {
                failure = combine(failure, error);
            }
        } catch (Throwable error) {
            failure = combine(failure, error);
        } finally {
            synchronized (monitor) {
                source = null;
                listener = null;
                state = failure == null ? State.CLOSED : State.FAILED;
                monitor.notifyAll();
            }
        }

        if (failure != null) {
            HarmonicBufferedStream.<RuntimeException>throwUnchecked(failure);
        }
    }

    private static Throwable combine(Throwable earlier, Throwable later) {
        if (earlier == null) {
            return later;
        }
        if (earlier != later) {
            try {
                earlier.addSuppressed(later);
            } catch (Throwable ignored) {
                // Preserve the original failure if suppression itself fails.
            }
        }
        return earlier;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void throwUnchecked(Throwable failure) throws T {
        throw (T) failure;
    }

    private static byte[] copy(byte[] input, int length) {
        byte[] result = new byte[length];
        System.arraycopy(input, 0, result, 0, length);
        return result;
    }
}

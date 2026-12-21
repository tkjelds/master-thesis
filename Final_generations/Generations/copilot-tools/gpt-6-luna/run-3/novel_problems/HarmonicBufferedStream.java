@HarmonicBufferedStream.ThreadSafe
public class HarmonicBufferedStream {
    @interface ThreadSafe {}

    public interface ChunkSource {
        byte[] read();
        void close();
    }

    public interface CompletionListener {
        void complete(Result result);
    }

    public enum State {
        OPEN,
        READING,
        COMPLETING,
        CLOSED,
        FAILED
    }

    public static final class Snapshot {
        public final byte[] bytes;
        public final long byteCount;
        public final int phase;
        public final State state;

        private Snapshot(byte[] bytes, long byteCount, int phase, State state) {
            this.bytes = bytes;
            this.byteCount = byteCount;
            this.phase = phase;
            this.state = state;
        }

        public byte[] getBytes() {
            return copy(bytes);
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
        public final byte[] bytes;
        public final long byteCount;
        public final int phase;
        public final RuntimeException failure;

        private Result(byte[] bytes, long byteCount, int phase, RuntimeException failure) {
            this.bytes = bytes;
            this.byteCount = byteCount;
            this.phase = phase;
            this.failure = failure;
        }

        public byte[] getBytes() {
            return copy(bytes);
        }

        public long getByteCount() {
            return byteCount;
        }

        public int getPhase() {
            return phase;
        }

        public RuntimeException getFailure() {
            return failure;
        }
    }

    private final Object stateLock = new Object();
    private ChunkSource source;
    private CompletionListener listener;
    private byte[] buffer = new byte[0];
    private int bufferSize;
    private long byteCount;
    private int phase;
    private State state = State.OPEN;
    private boolean closeRequested;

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
        synchronized (stateLock) {
            while (state == State.READING) {
                stateLock.wait();
            }
            if (state != State.OPEN) {
                return null;
            }
            state = State.READING;
        }

        byte[] chunk = null;
        RuntimeException readFailure = null;
        try {
            byte[] sourceChunk = source.read();
            if (sourceChunk != null) {
                chunk = copy(sourceChunk);
            }
        } catch (RuntimeException exception) {
            readFailure = exception;
        }

        boolean complete;
        RuntimeException completionFailure = readFailure;
        synchronized (stateLock) {
            if (chunk != null) {
                append(chunk);
            }
            complete = readFailure != null || chunk == null || closeRequested;
            state = complete ? State.COMPLETING : State.OPEN;
            stateLock.notifyAll();
        }

        if (complete) {
            RuntimeException failure = finishCompletion(completionFailure);
            if (failure != null) {
                throw failure;
            }
        }
        return chunk;
    }

    public void close() {
        synchronized (stateLock) {
            if (state == State.READING) {
                closeRequested = true;
                return;
            }
            if (state != State.OPEN) {
                return;
            }
            state = State.COMPLETING;
            stateLock.notifyAll();
        }

        RuntimeException failure = finishCompletion(null);
        if (failure != null) {
            throw failure;
        }
    }

    public Snapshot snapshot() {
        synchronized (stateLock) {
            return new Snapshot(copy(buffer, bufferSize), byteCount, phase, state);
        }
    }

    private RuntimeException finishCompletion(RuntimeException failure) {
        ChunkSource sourceToClose;
        CompletionListener listenerToCall;
        synchronized (stateLock) {
            sourceToClose = source;
            listenerToCall = listener;
        }

        try {
            sourceToClose.close();
        } catch (RuntimeException exception) {
            failure = merge(failure, exception);
        }

        Result result;
        synchronized (stateLock) {
            result = new Result(copy(buffer, bufferSize), byteCount, phase, failure);
        }

        try {
            listenerToCall.complete(result);
        } catch (RuntimeException exception) {
            failure = merge(failure, exception);
        }

        synchronized (stateLock) {
            source = null;
            listener = null;
            state = failure == null ? State.CLOSED : State.FAILED;
            stateLock.notifyAll();
        }
        return failure;
    }

    private void append(byte[] chunk) {
        int newSize = bufferSize + chunk.length;
        if (newSize > buffer.length) {
            int newCapacity = buffer.length == 0 ? 1 : buffer.length;
            while (newCapacity < newSize) {
                int nextCapacity = newCapacity * 2;
                if (nextCapacity <= newCapacity) {
                    newCapacity = newSize;
                    break;
                }
                newCapacity = nextCapacity;
            }
            byte[] expanded = new byte[newCapacity];
            copyInto(buffer, 0, expanded, 0, bufferSize);
            buffer = expanded;
        }

        copyInto(chunk, 0, buffer, bufferSize, chunk.length);
        bufferSize = newSize;
        byteCount += chunk.length;
        for (int i = 0; i < chunk.length; i++) {
            phase = (phase + (chunk[i] & 0xff)) % 360;
        }
    }

    private static RuntimeException merge(RuntimeException earlier, RuntimeException later) {
        if (earlier == null) {
            return later;
        }
        if (earlier != later) {
            earlier.addSuppressed(later);
        }
        return earlier;
    }

    private static byte[] copy(byte[] bytes) {
        return copy(bytes, bytes.length);
    }

    private static byte[] copy(byte[] bytes, int length) {
        byte[] result = new byte[length];
        copyInto(bytes, 0, result, 0, length);
        return result;
    }

    private static void copyInto(byte[] source, int sourceOffset, byte[] destination,
                                 int destinationOffset, int length) {
        for (int i = 0; i < length; i++) {
            destination[destinationOffset + i] = source[sourceOffset + i];
        }
    }
}

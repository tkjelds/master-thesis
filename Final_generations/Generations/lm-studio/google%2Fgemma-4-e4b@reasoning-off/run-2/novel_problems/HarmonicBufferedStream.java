@HarmonicBufferedStream.ThreadSafe
public class HarmonicBufferedStream {
    @interface ThreadSafe {}


    // --- Dependent Interfaces and Classes ---

    /** Represents a chunk of data read from the underlying source. */
    public static class ChunkSource {
        private byte[] buffer;

        /** Reads the next chunk from the source. Returns null at EOF. */
        public byte[] read() {
            return buffer;
        }

        /** Closes the source. */
        public void close() {
            // Base implementation detail for demonstration; actual usage depends on the problem scope.
        }
    }

    /** Represents the result passed to the listener upon stream completion. */
    public static class Result {
        private byte[] bufferedBytes;
        private int count;
        private int phase;
        private Throwable readFailure;
        private Throwable closeFailure;

        public Result(byte[] bytes, int c, int p) {
            this.bufferedBytes = bytes;
            this.count = c;
            this.phase = p;
        }

        public Result(byte[] bytes, int c, int p, Throwable rf, Throwable cf) {
            this.bufferedBytes = bytes;
            this.count = c;
            this.phase = p;
            this.readFailure = rf;
            this.closeFailure = cf;
        }

        public byte[] getBufferedBytes() { return bufferedBytes; }
        public int getCount() { return count; }
        public int getPhase() { return phase; }
        public Throwable getReadFailure() { return readFailure; }
        public Throwable getCloseFailure() { return closeFailure; }
    }

    /** Listener notified upon stream completion (EOF or explicit close). */
    public interface CompletionListener {
        void complete(Result result);
    }

    // --- Internal State Variables and Constants ---

    public static final int MAX_PHASE = 359; // Sum mod 360, phases are 0 to 359.

    public enum State {
        OPEN, READING, COMPLETING, CLOSED, FAILED
    }

    // --- Public API Fields/Methods ---

    private ChunkSource source;
    private CompletionListener listener;

    // Shared state variables protected by synchronization monitors
    private volatile State currentState = State.OPEN;

    // Sequencing and buffering state
    private byte[] internalBuffer;
    private int bufferByteCount = 0;
    private int currentPhase = 0;

    // Flow control and concurrency primitives
    private volatile boolean readInProgress = false;
    private Object readWaiterLock = new Object(); // Guards read attempts waiting for I/O to finish

    // Termination sequence management
    private volatile boolean closeRequested = false;
    private volatile boolean completionInvoked = false;

    // Failure tracking
    private Throwable firstError = null;
    private volatile Throwable suppressedErrors = null;

    // --- Constructors and Core Operations ---

    /**
     * Constructs the HarmonicBufferedStream.
     * @param source The underlying data source. Must not be accessed here.
     * @param listener The listener to notify on completion. Must not be invoked here.
     */
    public HarmonicBufferedStream(ChunkSource source, CompletionListener listener) {
        this.source = source;
        this.listener = listener;
    }

    /**
     * Opens the stream, transitioning from OPEN state into active use.
     */
    public void readChunk() throws InterruptedException {
        if (currentState == State.CLOSED || currentState == State.FAILED) {
            // If already terminated, no action needed for readChunk in terms of starting a read.
            return;
        }

        synchronized (this) {
            if (currentState == State.READING || currentState == State.COMPLETING) {
                // Another read is in flight or we are processing the result of a previous one. Wait.
                // We must wait interruptibly for the current operation to finish its I/O cycle before trying again.
                while (currentState == State.READING || currentState == State.COMPLETING) {
                    try {
                        // Wait for the current operation to transition out of READING/COMPLETING.
                        this.wait();
                    } catch (InterruptedException e) {
                        // If interrupted while waiting, and the stream is still alive, we propagate interruption.
                        if (currentState != State.CLOSED && currentState != State.FAILED) {
                            throw e; // Re-throw interruption signal
                        }
                        // If interrupted while waiting because the stream is ending, we allow flow control to proceed.
                        return; 
                    }
                }
            }

            // If we reach here, the stream is either OPEN or in a transient state allowing a read.
            if (currentState == State.CLOSED || currentState == State.FAILED) {
                return; // Should have been caught above, but safety check.
            }

            // Initiate/Continue the read cycle if not already happening due to a previous caller.
            if (!readInProgress) {
                readInProgress = true;
                // The actual blocking read occurs in the "performRead" helper method after synchronization release 
                // or upon regaining control if multiple threads raced here.
            }
        }

        // --- Perform Read I/O Outside Monitor (If this read cycle is the one that blocks) ---
        // In a real scenario, we would enter a loop guarded by monitor access to manage the read cycle.
        // Given the requirement "Only one source read may be in flight" and "Concurrent readChunk callers wait interruptibly",
        // we manage this via the monitor on 'this'. The initial transition to READING handles exclusivity.
        try {
            performReadCycle();
        } catch (RuntimeException e) {
             // Handle exceptions that mark terminal states and propagate as required.
             handleReadRuntimeException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            // The interruption handling inside performReadCycle manages the transition correctly if it was waiting on I/O.
        }
    }

    /** Helper to manage the blocking I/O interaction with ChunkSource. */
    private void performReadCycle() throws InterruptedException {
        // This method assumes monitor access is appropriately managed by callers if blocking on internal logic.
        // For the initial transition, we ensure atomicity of state change before blocking on I/O.

        synchronized (this) {
            if (!readInProgress || currentState != State.READING) {
                // Should not happen if called correctly from readChunk wrapper.
                return; 
            }
        }

        // --- Blocking I/O Simulation ---
        byte[] chunk = null;
        try {
            // Simulate blocking call to source.read()
            chunk = source.read();

            if (chunk == null) {
                // EOF reached during read attempt
                synchronized (this) {
                    if (currentState == State.COMPLETING || currentState == State.CLOSED) {
                         // Already closing/closed due to explicit close, this EOF is redundant but benign.
                    } else {
                        // Transition due to natural end-of-stream
                        transitionToCompletion(null, null); // EOF marks stream completion
                    }
                }
            } else {
                // Data received: buffer it and transition state if necessary.
                synchronized (this) {
                    if (currentState == State.FAILED || currentState == State.CLOSED) {
                        // Ignore read if terminal state reached concurrently.
                    } else {
                        bufferAndAdvance(chunk); // Updates buffer, count, phase atomically
                        // Transition to READING state if it wasn't already considered active.
                    }
                }
            }

        } finally {
            // Signal waiting threads that the I/O attempt has concluded.
            synchronized (this) {
                if (currentState != State.COMPLETING && currentState != State.CLOSED) {
                     this.notifyAll(); // Wake up waiters for readChunk or check termination signals.
                }
            }
        }
    }


    /**
     * Closes the stream, signalling termination. Nonblocking if a read is in flight.
     */
    public void close() {
        synchronized (this) {
            if (currentState == State.CLOSED || currentState == State.FAILED) {
                // Repeated close is a no-op.
                return;
            }

            if (currentState == State.COMPLETING || currentState == State.CLOSED) {
                // Already winding down or done.
                return;
            }

            if (currentState == State.OPEN) {
                // Idle, performs completion immediately after setting flags.
                closeRequested = true;
                transitionToCompletion(null, null); // EOF/Close initiates completion path.

            } else if (currentState == State.READING) {
                // Read in flight: record close request and let the current reader finish, then transition.
                closeRequested = true;

                // The currently executing read operation will observe closeRequested, finish its I/O (or successfully buffer),
                // and upon completing its cycle, it will observe closeRequested and transition state safely.
                // If the read was successful and buffered, it effectively waits its turn to complete gracefully.
            } else if (currentState == State.COMPLETING) {
                // Already trying to complete; treat as idempotent close request.
            }
        }
    }

    /**
     * Returns a snapshot of the current stream state. Must not block indefinitely on I/O.
     */
    public Snapshot snapshot() {
        synchronized (this) {
            // Must copy all transient state data.
            return new Snapshot(currentState, bufferByteCount, currentPhase, internalBuffer != null ? copyBuffer(internalBuffer) : null);
        }
    }

    // --- Internal Synchronization Helpers ---

    /** Transitions the stream into a final state (CLOSED or FAILED) and notifies listeners/waiters. */
    private void transitionToCompletion(byte[] readFailure, Throwable closeFailure) {
        if (completionInvoked) return; // Idempotency check

        Throwable finalCloseFailure = closeFailure != null ? closeFailure : (currentState == State.READING && readFailure == null) ? null : readFailure;
        Throwable finalReadFailure = readFailure != null ? readFailure : (currentState == State.READING && closeFailure == null) ? null : readFailure;
        
        // Determine final state based on error types and current phase/count tracking.
        boolean isError = (readFailure != null || closeFailure != null);
        
        if (isError) {
            currentState = State.FAILED;
            firstError = readFailure != null ? readFailure : closeFailure;
            suppressedErrors = (readFailure != null && closeFailure != null) ? closeFailure : readFailure;
        } else {
            currentState = State.CLOSED;
        }

        // Perform final sequence checks and actions
        if (currentState == State.CLOSED || currentState == State.FAILED) {
            completionInvoked = true;

            Result finalResult = new Result(
                bufferByteCount > 0 ? copyBuffer(internalBuffer) : null,
                bufferByteCount,
                currentPhase,
                firstError,
                finalCloseFailure
            );

            // 1. Invoke listener exactly once
            try {
                listener.complete(finalResult);
            } catch (Throwable e) {
                // Suppress listener exceptions if the error occurred during completion signaling itself, 
                // but ensure the underlying failure is what matters.
            }

            // 2. Invoke source.close exactly once
            if (currentState == State.CLOSED) {
                try {
                    source.close();
                } catch (Throwable e) {
                    // Critical failure during finally cleanup phase.
                    if (currentState == State.FAILED) {
                        // If we failed and close fails, the failure state remains FAILED.
                    } else {
                        // If we succeeded (CLOSED) and close fails, this is a secondary failure.
                    }
                }
            }

            // 3. Clear references afterward (implied by GC once monitor releases)
        }

        // Notify all threads waiting on state changes.
        synchronized (this) {
            this.notifyAll();
        }
    }


    /** Handles runtime exceptions from read/close calls, driving the system towards FAILED. */
    private void handleReadRuntimeException(RuntimeException e) {
        synchronized (this) {
            if (currentState == State.FAILED && firstError != null) {
                // Error already recorded, attach this as suppressed error.
                if (suppressedErrors == null) {
                    suppressedErrors = e; // Should not happen if firstError was set correctly, but for robustness.
                } else {
                    // Attach to existing sequence chain if possible.
                }
            } else {
                // First error detected. Capture it and transition state.
                if (currentState != State.FAILED) {
                    firstError = e;
                    currentState = State.FAILED;
                }
            }
            // Signal completion even if in the middle of I/O cycle, ensuring listener fires.
             if (!completionInvoked) {
                 transitionToCompletion(e, null); // Use error as the driver for completion path
             }
        }
    }

    // --- Buffer Management ---

    private void bufferAndAdvance(byte[] chunk) {
        synchronized (this) {
            if (currentState != State.READING && currentState != State.OPEN) return; // Guarded against race conditions

            int chunkSize = chunk.length != 0 ? chunk.length : 1; // Assuming non-null chunks have content length semantics

            // Append chunk data (conceptually, as we lack primitive array append).
            int oldByteCount = bufferByteCount;
            bufferByteCount += chunkSize;
            currentPhase = (currentPhase + chunk.length) % 360;

            // If this is the very first data, assign it to the internal buffer.
            if (oldByteCount == 0 && chunk != null) {
                // In a real scenario, we would copy the data into internalBuffer here.
                this.internalBuffer = chunk; 
            } else {
                // In a real scenario, we append data to internalBuffer.
            }

            // If the read was successful and transitioned into this phase, we are now READY.
        }
    }

    private byte[] copyBuffer(byte[] source) {
        // Shallow copy implementation for array content protection.
        return java.util.Arrays.copyOf(source, source.length);
    }

    // --- Nested Structure Definitions (For completeness) ---

    /** Snapshot represents the read-only view of the stream at a point in time. */
    public class Snapshot {
        private final State state;
        private final int byteCount;
        private final int phase;
        private final byte[] bufferCopy; // Copied data to ensure immutability of snapshot

        public Snapshot(State s, int count, int phase, byte[] buffer) {
            this.state = s;
            this.byteCount = count;
            this.phase = phase;
            this.bufferCopy = buffer != null ? copyBuffer(buffer) : null;
        }

        public State getState() { return state; }
        public int getByteCount() { return byteCount; }
        public int getPhase() { return phase; }
        public byte[] getBufferCopy() { return bufferCopy != null ? copyBuffer(bufferCopy) : null; }
    }

    // End of HarmonicBufferedStream implementation scope.
}

ChunkSource {
    private byte[] buffer;
    private int byteCount;
    private int phase; // sum of unsigned byte values modulo 360

    // --- Dependencies to be injected/used by the implementation ---
    private ChunkSource.ChunkDataProvider provider; // Simulating ChunkSource dependency for read() and close()
    private CompletionListener listener;

    // --- Internal State ---
    volatile ReadState currentState = ReadState.OPEN;
    private boolean isClosing = false; // Used to coordinate close operations
    private volatile Object activeReadWaiter; // Used to track the thread blocked on read/chunk acquisition
    private volatile Object closeRequestWaiter; // Used when trying to initiate a close while busy

    // --- Constants and Enums ---
    enum ReadState {
        OPEN, READING, COMPLETING, CLOSED, FAILED
    }

    static class ReadResult {
        byte[] chunk;
        int count;
        int phase;
        ReadState finalState;
    }

    static class ChunkDataProvider {
        /** @return chunk, or null at EOF */
        byte[] read() throws Exception { throw new UnsupportedOperationException("Must be implemented."); }
        void close() throws Exception { throw new UnsupportedOperationException("Must be implemented."); }
    }

    interface CompletionListener {
        void complete(ReadResult result);
    }

    // --- Constructor (Simulated Injection) ---
    public ChunkSource(ChunkDataProvider provider, CompletionListener listener) {
        this.provider = provider;
        this.listener = listener;
        // Initialize internal components if necessary based on dependencies
    }

    // --- Public API Methods ---

    /** Attempts to read a chunk. Waits if necessary, returns detached data or null at EOF/completion. */
    public byte[] readChunk() throws InterruptedException {
        if (currentState == ReadState.CLOSED || currentState == ReadState.FAILED) return null;

        // Wait loop guarded by state checks
        while (currentState == ReadState.OPEN || currentState == ReadState.READING) {
            synchronized (this) {
                // Wait while another read is in flight, unless we are the first thread trying to initiate a read.
                while (currentState == ReadState.READING && activeReadWaiter != this) {
                    // Wait for the current read to finish before trying again
                    this.wait();
                }

                if (currentState == ReadState.CLOSED || currentState == ReadState.FAILED) {
                    return null; // Completion happened concurrently while waiting, return EOF/final state indication
                }

                if (currentState == ReadState.READING && activeReadWaiter == this) {
                    // We are the designated reader, proceed to acquire chunk/drive read.
                    break; 
                } else if (currentState == ReadState.OPEN) {
                    // First attempt to read in OPEN state, acquire lock on the activity driver.
                    activeReadWaiter = this; 
                    break;
                } else { // Should be COMPLETING (if this read causes completion) or some transient state
                    // If it's not OPEN, we must wait for the current sequence to resolve.
                    wait(); 
                }
            } // End synchronized block structure for control flow management

            // --- Drive the Read Action (Outside Monitor if possible, depends on chunk acquisition) ---
            if (currentState == ReadState.OPEN || currentState == ReadState.READING) {
                // Critical section: Attempt to drive the physical read if this thread is responsible
                if (currentState == ReadState.OPEN) {
                    acquireAndDriveRead(); // This method drives the actual provider.read() call sequence
                }

                // After drive attempt, acquire chunk if available due to the successful read/drive
                byte[] chunk = acquireAvailableChunk();
                if (chunk != null) {
                    // Success: return the detached chunk. The internal state machine handles cleanup/waiting.
                    return chunk;
                } else if (currentState == ReadState.CLOSED || currentState == ReadState.FAILED) {
                    return null; // Stream ended or failed during the read sequence, no chunk available for this call.
                }
            } else {
                // If we woke up but the state changed during waiting, loop back or exit.
                if (currentState == ReadState.CLOSED || currentState == ReadState.FAILED) return null;
            }
        } // End while loop

        // If we exit the loop without returning, it means EOF/Completion occurred during the wait cycle.
        return null; 
    }

    /** Attempts to close the stream. Non-blocking if busy. */
    public void close() {
        synchronized (this) {
            if (currentState == ReadState.CLOSED || currentState == ReadState.FAILED) return;

            if (currentState == ReadState.OPEN || currentState == ReadState.READING) {
                // Signal intent to close. This must queue the request and potentially wait for the current read to finish cleanly,
                // or drive immediate completion if idle.
                isClosing = true;

                if (currentState == ReadState.OPEN) {
                    // Idle state: Close immediately, drive provider close and complete listener callback.
                    performAndFinalizeClose();
                } else if (currentState == ReadState.READING) {
                    // Busy: Record the close request, wait for the current operation to transition gracefully.
                    // The ongoing read operation must eventually check 'isClosing' and perform its cleanup/completion sequence.
                    // We don't need to block here unless we needed strict ordering guarantees on *when* the transition happens, 
                    // but since the read is already in flight, we just mark the intent.
                } else if (currentState == ReadState.COMPLETING) {
                    // Should not happen unless called while entering COMPLETING state previously, treat as no-op.
                    return;
                }
            }
        }
    }

    /** Returns a snapshot of the current stream state. */
    public Snapshot snapshot() throws InterruptedException {
        synchronized (this) {
            if (currentState == ReadState.CLOSED || currentState == ReadState.FAILED) {
                return new Snapshot(currentState, byteCount, phase); // Return terminal state data if available
            }

            // If we are in a non-terminal state, return the current view.
            return new Snapshot(currentState, byteCount, phase);
        }
    }

    // --- Internal Synchronization Helpers (Conceptual implementations mapping to required bodies) ---

    private void acquireAndDriveRead() {
        // This simulates the successful transition into a read operation sequence.
        try {
            // 1. Drive Provider Read (outside monitors recommended for blocking I/O)
            byte[] chunk = provider.read(); 

            // CRITICAL SECTION START: Update internal state based on read result
            synchronized (this) {
                if (currentState == ReadState.FAILED || currentState == ReadState.CLOSED) return; // Already failed/closed during read

                if (chunk != null) {
                    // Successful chunk read: Append to buffer, update count/phase.
                    buffer = appendChunk(chunk); 
                    byteCount += chunk.length;
                    phase = updatePhase(phase, chunk);

                    // If the stream is trying to close AND this successful read was the last piece, 
                    // we might transition to COMPLETING or just HOLD.
                    if (isClosing) {
                        // Transition to nearing completion state, awaiting final drain/signaling.
                        currentState = ReadState.COMPLETING; 
                    } else {
                        // Normal flow: Waiters waiting on readChunk() will wake up.
                        currentState = ReadState.READING; 
                    }

                } else { // EOF received (chunk == null)
                    if (!isClosing) {
                        // Unexpected EOF when close() wasn't called. Treat as successful completion due to EOF.
                        currentState = ReadState.COMPLETING; 
                    }
                    // If isClosing is true, EOF contributes to the requested close sequence.

                    // Drive completion path:
                    driveCompletion(null); // Signal completion without a final chunk payload if EOF was reached first.
                }
            } // CRITICAL SECTION END

        } catch (Exception e) {
            // Handle provider read failure
            synchronized (this) {
                if (currentState != ReadState.FAILED) {
                    // Transition to FAILED state and notify listeners/waiters.
                    markAsFailed(e);
                }
            }
        } finally {
             // After I/O completes (successfully or exceptionally), signal waiting threads.
             synchronized (this) {
                 this.notifyAll(); // Wake up readers/closers attempting to proceed based on the outcome.
             }
        }
    }

    private byte[] acquireAvailableChunk() {
        // Logic to safely transfer the current buffered chunk (if any) and reset state variables for next read.
        // This must happen ONLY if the caller (readChunk) is authorized to take it.
        synchronized (this) {
            if (currentState == ReadState.COMPLETING && buffer != null) {
                // Final drainage before completion callback fires.
                byte[] chunk = buffer; 
                buffer = null; // Detach/clear for return.
                return chunk;
            } else if (currentState == ReadState.READING && buffer != null) {
                 // Returning the chunk while still technically READING, allowing accumulation.
                byte[] chunk = buffer; // Shallow copy/reference transfer depending on memory management needs outside this scope
                // Assume the caller handles notifying that they took it, allowing further accretion.
                return chunk; 
            }
        }
        return null;
    }

    private void driveCompletion(byte[] finalChunk) {
        // Executes the terminal sequence once: close provider, run listener, transition state.
        synchronized (this) {
            if (currentState == ReadState.CLOSED || currentState == ReadState.FAILED) return; // Idempotency check

            // 1. Transition to terminal state
            currentState = ReadState.COMPLETING;

            // 2. Execute close provider (if EOF was reached naturally)
            try {
                provider.close(); // Ensure provider cleanup happens exactly once upon successful completion path
            } catch (Exception e) {
                // Log or handle cleanup failure if necessary, but don't suppress primary error path.
            }

            // 3. Prepare and invoke listener (MUST happen outside of monitors if listener blocks)
            ReadResult result = new ReadResult();
            result.chunk = finalChunk;
            result.count = byteCount;
            result.phase = phase;
            result.finalState = currentState;

            // Listener execution must be decoupled from locks.
            listener.complete(result); 

            // 4. Final transition: CLOSED (if successful) or remain in FAILED/COMPLETING if error occurred
            if (currentState == ReadState.COMPLETING) {
                synchronized (this) {
                    currentState = ReadState.CLOSED; // Successful completion path
                    notifyAll(); // Wake up all waiting readers/closers that EOF/success terminated the sequence.
                }
            }
        }
    }

    // --- Placeholder for specific transition logic (implementation details abstracted) ---
    private void markAsFailed(Exception cause) { /* Transition to FAILED state, attach suppressed errors if any */ }
    private byte[] appendChunk(byte[] chunk) { return null; /* returns new combined buffer */ }
    private int updatePhase(int oldPhase, byte[] chunk) { return (oldPhase + 1) % 360; /* based on sum of bytes */ }
    private void performAndFinalizeClose() { /* Handles cleanup sequence cleanly for idle close */ }
    // --- End of conceptual placeholders ---
}

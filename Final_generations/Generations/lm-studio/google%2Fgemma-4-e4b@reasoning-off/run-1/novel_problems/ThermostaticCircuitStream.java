ThermostaticCircuitStream {

    // --- Constants and States ---
    private enum Mode {
        NOMINAL, OVERHEATED, CLOSED
    }

    // --- Fields ---
    private long threshold; // Positive long. Defines max allowed heat before OVERHEATED.
    private long currentHeat; // Current heat level. Starts at 0.
    private Mode mode; // Current operating mode. NOMINAL or OVERHEATED initially. Can become CLOSED.
    private byte[] buffer; // The appended, append-only storage. Immutable once written successfully.
    private int readCursor; // Index into the buffer where reading should start. Starts at 0.
    private volatile boolean isClosed; // Indicates if the stream has been permanently closed.

    // --- Synchronization Monitor Object ---
    private final Object monitor = new Object();

    /**
     * Constructs the ThermostaticCircuitStream.
     * @param initialThreshold The positive long heat threshold.
     */
    public ThermostaticCircuitStream(long initialThreshold) {
        if (initialThreshold <= 0) {
            throw new IllegalArgumentException("Initial threshold must be positive.");
        }
        this.threshold = initialThreshold;
        this.currentHeat = 0;
        this.mode = Mode.NOMINAL;
        this.buffer = null; // Initially empty storage
        this.readCursor = 0;
        this.isClosed = false;
    }

    /**
     * Appends data if eligible, waits if overheated or exceeds threshold.
     * Blocks until write succeeds or is interrupted/rejected.
     * @param data The byte array to append. Must not be null or empty.
     * @throws InterruptedException If the waiting thread is interrupted.
     * @throws IllegalArgumentException If payload size exceeds current threshold or if input validation fails.
     */
    public void writeWhenCool(byte[] data) throws InterruptedException, IllegalArgumentException {
        if (data == null || data.length == 0) {
            // Reject writes without mutation if invalid input is provided during wait.
            return; 
        }

        synchronized (monitor) {
            if (isClosed) {
                throw new IllegalStateException("Stream is closed.");
            }

            final int payloadSize = data.length;

            // 1. Validation Phase (must succeed before blocking/appending)
            if (payloadSize <= 0) {
                return; // Should be caught by caller/logic, but defensive programming inside sync block.
            }
            if (payloadSize > threshold) {
                // Check against current threshold. This applies even if a later cooldown might allow it,
                // but the contract says: "A payload larger than the current threshold is rejected..."
                throw new IllegalArgumentException("Payload size exceeds current threshold.");
            }

            // If we are here, the write is valid regarding size constraints. Now wait for cool down/capacity check.
            while (true) {
                // Predicate to wait on: Must be NOMINAL OR the write must fit AND we are cool enough.
                // The condition for proceeding is: (mode == NOMINAL) AND (currentHeat + payloadSize <= threshold).
                // Since the size check passed upfront, we only need to wait if overheating or unable to append.

                if (mode != Mode.NOMINAL) {
                    // If OVERHEATED, we must wait for cooldown phase to enter NOMINAL state.
                    try {
                        monitor.wait(); // Wait until woken up (likely by cool/setThreshold)
                    } catch (InterruptedException e) {
                        // Interrupted wait: buffer, cursor, heat remain unchanged. Release lock and rethrow.
                        throw e; 
                    }
                }

                // Double check after waking up: Can we append?
                if (mode == Mode.NOMINAL && currentHeat + payloadSize <= threshold) {
                    // Success pathway: Append and update state atomically.
                    if (buffer == null) {
                        // First write in the stream life cycle tracking.
                        this.buffer = new byte[payloadSize];
                        System.arraycopy(data, 0, this.buffer, 0, payloadSize);
                    } else {
                        // Subsequent writes: Append. This requires reallocation/copying the whole buffer state, 
                        // which is complex for an append-only stream model without pointers/linked lists.
                        // Given the constraints of primitive arrays and atomicity: we must create a new, larger buffer.
                        int oldSize = buffer.length;
                        byte[] newBuffer = new byte[oldSize + payloadSize];
                        System.arraycopy(buffer, 0, newBuffer, 0, oldSize);
                        System.arraycopy(data, 0, newBuffer, oldSize, payloadSize);
                        this.buffer = newBuffer;
                    }
                    // Update heat and signal waiting readers/transition state.
                    this.currentHeat += payloadSize;
                    if (this.currentHeat >= threshold) {
                        this.mode = Mode.OVERHEATED;
                    } else {
                        this.mode = Mode.NOMINAL;
                    }

                    // Signal waiting readers/writers that data is ready or state changed.
                    monitor.notifyAll();
                    return; // Write successful, exit loop/method
                } else if (mode == Mode.NOMINAL && currentHeat + payloadSize > threshold) {
                    // This branch should theoretically be unreachable if the initial size check was rigorous 
                    // and the buffer management is correct, but it protects against logical races during wake-up.
                    throw new IllegalArgumentException("Payload would exceed threshold upon appending.");
                } else {
                    // If we woke up but still cannot proceed (e.g., another writer snuck in, or cooldown is needed): wait again.
                    // If mode transition occurred (e.g., becoming OVERHEATED), we must wait again.
                    try {
                        monitor.wait(); 
                    } catch (InterruptedException e) {
                        throw e; // Propagate interruption
                    }
                }
            }
        }
    }

    /**
     * Reads available data if present and the stream is in NOMINAL mode.
     * Blocks until read condition is met or interrupted.
     * @param maxBytes Maximum number of bytes to consume in this read operation.
     * @return A copied byte array containing the consumed data, or null if EOF reached and drained.
     * @throws InterruptedException If the waiting thread is interrupted.
     */
    public byte[] readWhenReady(int maxBytes) throws InterruptedException {
        if (maxBytes <= 0) {
            // Nonpositive maxBytes causes no mutation, so we exit without blocking/changing state.
            return null; 
        }

        synchronized (monitor) {
            if (isClosed) {
                // Closed reads drain unread bytes regardless of heat, then return null.
                if (readCursor >= buffer.length) {
                    return null; // Nothing to drain.
                }
                // Drain mechanism (simplified: consuming until EOF for closed state)
                int remaining = buffer.length - readCursor;
                int toRead = Math.min(remaining, maxBytes);
                byte[] result = new byte[toRead];
                System.arraycopy(buffer, readCursor, result, 0, toRead);
                readCursor += toRead;
                // If we hit EOF after draining, we must return null on subsequent calls if maxBytes is insufficient.
                return result; 
            }

            while (true) {
                // Predicate for blocking: Must have unread bytes AND mode must be NOMINAL.
                boolean hasData = readCursor < buffer.length;
                boolean isReady = mode == Mode.NOMINAL && hasData;

                if (!hasData) {
                    // No data available yet. Wait unless we are closed (which is handled at loop entry).
                    if (mode == Mode.NOMINAL) {
                        try {
                            monitor.wait(); // Wait for write to occur or state change
                        } catch (InterruptedException e) {
                            throw e;
                        }
                    } else {
                        // If OVERHEATED but no data, we might still need to wait for cooldown/write.
                        try {
                            monitor.wait(); 
                        } catch (InterruptedException e) {
                            throw e;
                        }
                    }
                } else if (isReady) {
                    // Success path: Consume data.
                    int bytesToConsume = Math.min(maxBytes, buffer.length - readCursor);
                    byte[] result = new byte[bytesToConsume];
                    System.arraycopy(buffer, readCursor, result, 0, bytesToConsume);
                    readCursor += bytesToConsume;

                    // Signal potential waiting writers (if consumption freed up resources, though unlikely here)
                    monitor.notifyAll(); 
                    return result;
                } else if (mode != Mode.NOMINAL) {
                     // If we have data but are OVERHEATED, the contract implies we MUST wait for NOMINAL mode.
                     // Wait until state changes or data is consumed.
                    try {
                        monitor.wait(); 
                    } catch (InterruptedException e) {
                        throw e;
                    }
                }
            }
        }
    }

    /**
     * Decreases heat, down to zero. Does not exceed capacity based on threshold logic implicitly.
     */
    public void cool(long amount) {
        if (amount <= 0) return;

        synchronized (monitor) {
            if (isClosed) {
                throw new IllegalStateException("Stream is closed.");
            }

            // Apply cooldown. Since heat cannot be negative, we subtract down to zero.
            if (currentHeat >= amount) {
                currentHeat -= amount;
            } else {
                currentHeat = 0;
            }

            // Recompute mode if necessary.
            if (currentHeat < threshold && mode == Mode.OVERHEATED) {
                mode = Mode.NOMINAL;
                monitor.notifyAll(); // Wake up waiting writers/readers that depended on state change
            }
        }
    }

    /**
     * Sets a new heat threshold. Recomputes mode and wakes waiters if necessary.
     */
    public void setThreshold(long newThreshold) {
        if (newThreshold <= 0) {
            throw new IllegalArgumentException("Threshold must be positive.");
        }

        synchronized (monitor) {
            if (isClosed) {
                throw new IllegalStateException("Stream is closed.");
            }

            this.threshold = newThreshold;

            // Check if the current state implies OVERHEATED based on the NEW threshold.
            if (currentHeat >= newThreshold) {
                mode = Mode.OVERHEATED;
            } else {
                mode = Mode.NOMINAL;
            }
            // Wake up waiters with the new constraints applied.
            monitor.notifyAll();
        }
    }

    /**
     * Permanently closes the stream, setting final state and waking all waiters.
     */
    public void close() {
        synchronized (monitor) {
            if (isClosed) return; // Already closed

            this.isClosed = true;
            // Signal all waiters (read/write) that the stream has terminated.
            monitor.notifyAll(); 
        }
    }

    /**
     * Provides a thread-safe, coherent snapshot of the stream's state.
     * @return An array containing [buffer_copy, cursor_value, heat_value, threshold_value, mode_ordinal].
     * @throws IllegalStateException If the stream is closed.
     */
    public Object[] snapshot() {
        synchronized (monitor) {
            if (isClosed) {
                throw new IllegalStateException("Stream is closed.");
            }
            
            // Return copies of all critical state variables.
            byte[] currentBufferCopy = buffer == null ? new byte[0] : new byte[buffer.length];
            if (buffer != null) {
                System.arraycopy(buffer, 0, currentBufferCopy, 0, buffer.length);
            }

            return new Object[]{
                currentBufferCopy, // Copied buffer content
                readCursor,       // Current cursor position
                currentHeat,      // Current heat level
                threshold,        // Current threshold
                mode.ordinal()    // Enum ordinal representation of mode
            };
        }
    }

    // --- Internal Helper Methods (to manage state transitions cleanly) ---
    // Note: All public methods handle synchronization; these helpers are for internal clarity if needed, 
    // but the structure above integrates directly into public methods.

}

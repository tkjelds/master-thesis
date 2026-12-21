@ThermostaticCircuitStream.ThreadSafe
public class ThermostaticCircuitStream {
    @interface ThreadSafe {}


    private enum Mode {
        NOMINAL,
        OVERHEATED,
        CLOSED
    }

    private volatile long heat;
    private volatile long threshold;
    private volatile Mode currentMode;
    private volatile byte[] buffer; // The payload written successfully, or null if none.
    private int cursor; // Read cursor index

    // Synchronization object for waiting operations (wait/notifyAll)
    private final Object monitor = new Object();

    /**
     * Constructs the ThermostaticCircuitStream.
     * @param heatThreshold The initial positive long heat threshold.
     */
    public ThermostaticCircuitStream(long heatThreshold) {
        if (heatThreshold <= 0) {
            throw new IllegalArgumentException("Heat threshold must be positive.");
        }
        this.threshold = heatThreshold;
        this.heat = 0;
        this.currentMode = Mode.NOMINAL;
        this.buffer = null; // Start with empty storage
        this.cursor = 0;
    }

    /**
     * Writes data when the circuit is cool enough. Waits interruptibly if overheated or payload exceeds threshold.
     *
     * @param data The byte array to append.
     * @return true if the write was successful, false otherwise (e.g., interrupted).
     * @throws IllegalArgumentException if data is null, empty, or maxBytes/threshold constraints are violated upon arrival.
     * @throws IllegalStateException if the circuit is already closed.
     */
    public boolean writeWhenCool(byte[] data) throws InterruptedException {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("Data cannot be null or empty.");
        }

        if (threshold <= 0) {
            throw new IllegalArgumentException("Threshold must be positive.");
        }

        synchronized (monitor) {
            if (currentMode == Mode.CLOSED) {
                throw new IllegalStateException("Stream is closed.");
            }

            // Predicate check: Can this data be accepted given the current threshold?
            if (data.length > threshold) {
                // This includes the case where a previous threshold change might have made it too large, but here we check against the *current* threshold.
                // The problem states: "A payload larger than the current threshold is rejected with IllegalArgumentException"
                throw new IllegalArgumentException("Payload size exceeds current threshold.");
            }

            // Wait loop: Block while overheated OR if accepting the data would immediately exceed the threshold.
            while (currentMode == Mode.OVERHEATED || heat + data.length > threshold) {
                if (currentMode == Mode.CLOSED) {
                    // Woken up after close call while waiting on writeWhenCool
                    throw new IllegalStateException("Stream is closed.");
                }
                // Release monitor and wait, checking predicates upon wakeup.
                monitor.wait();
            }

            // Predicate met: Atomically append and add heat.
            byte[] newData = data; // Copying input array as per spec: "Writes are all-or-nothing and copy their inputs"
            if (buffer == null) {
                // First write: initialize buffer and append.
                this.buffer = new byte[newData.length];
                System.arraycopy(newData, 0, this.buffer, 0, newData.length);
            } else {
                // Subsequent write: append data. The problem implies sequential appending/appending to the conceptual stream content.
                // Given 'buffer' holds *successfully* written data, we must append here.
                int oldLength = buffer.length;
                int newLength = oldLength + newData.length;

                // Resize buffer (conceptually growing the stream content)
                byte[] newBuffer = new byte[newLength];
                System.arraycopy(buffer, 0, newBuffer, 0, oldLength);
                System.arraycopy(newData, 0, newBuffer, oldLength, newData.length);
                this.buffer = newBuffer;
            }

            // Add heat unit for the entire payload chunk being accepted.
            this.heat += newData.length;

            // Update mode based on new heat level (if not already known to be nominal/overheated)
            if (this.heat >= this.threshold) {
                this.currentMode = Mode.OVERHEATED;
            } else {
                this.currentMode = Mode.NOMINAL;
            }

            // Notify waiting readers/writers that new data is available or state changed.
            monitor.notifyAll();
            return true;
        }
    }

    /**
     * Reads data when ready. Waits interruptibly until bytes exist and mode is NOMINAL.
     * @param maxBytes The maximum number of bytes to consume in this read operation.
     * @return A copied byte array containing the consumed data, or null if none remains and closed.
     * @throws InterruptedException if the waiting thread is interrupted.
     */
    public byte[] readWhenReady(int maxBytes) throws InterruptedException {
        synchronized (monitor) {
            if (currentMode == Mode.CLOSED) {
                // Closed read drains unread bytes regardless of heat, then returns null.
                if (cursor < buffer.length) {
                    int bytesToDrain = buffer.length - cursor;
                    byte[] drainedData = new byte[bytesToDrain];
                    System.arraycopy(buffer, cursor, drainedData, 0, bytesToDrain);
                    this.cursor = buffer.length; // Drain fully
                    return drainedData;
                }
                return null; // Nothing left to drain
            }

            // Wait condition: Must wait until (unread bytes > 0) AND (mode == NOMINAL)
            while (cursor >= buffer.length || currentMode != Mode.NOMINAL) {
                if (cursor >= buffer.length && currentMode == Mode.OVERHEATED) {
                    // If no data AND overheated, we must wait for cool down or more data.
                } else if (cursor >= buffer.length && currentMode == Mode.CLOSED) {
                    // This case should have been handled before entering the read sequence if closed was true at entry.
                    // If we reach here and mode is NOMINAL but cursor >= length, it means the write completed but no data was available yet? Unlikely based on invariants.
                    break;
                }

                // Wait until data arrives OR mode becomes NOMINAL while data exists.
                monitor.wait();

                // Recheck condition after wakeup
                if (cursor >= buffer.length && currentMode == Mode.NOMINAL) {
                    // If woken up but still nothing to read, loop again until data is available or mode changes.
                } else if (cursor >= buffer.length && currentMode != Mode.NOMINAL) {
                    // If woken up, but still no data and not nominal (e.g., still overheated), continue waiting/checking predicates on next loop iteration if necessary, or break if condition doesn't allow read.
                } else {
                    // Data exists and mode is nominal, proceed to consume.
                    break;
                }
            }

            // Predicates satisfied: (unread bytes > 0) AND (mode == NOMINAL)
            if (cursor >= buffer.length || currentMode != Mode.NOMINAL) {
                // Should only happen if woken up spuriously or predicate failed during waiting loop exit logic. Releasing monitor is safe.
                return null; // No data to read based on successful exit from wait loop conditions check.
            }


            // Consume up to maxBytes, respecting buffer end.
            int available = buffer.length - cursor;
            int bytesToRead = Math.min(available, maxBytes);

            if (bytesToRead <= 0) {
                return null; // Should not happen if predicates passed, but safe guard against zero-length read.
            }

            // Consume atomically and update cursor
            byte[] consumedData = new byte[bytesToRead];
            System.arraycopy(buffer, cursor, consumedData, 0, bytesToRead);
            cursor += bytesToRead;

            // Reads generate no heat. Return copy.
            return consumedData;
        }
    }

    /**
     * Subtracts from the current heat level, down to zero. Updates mode if necessary.
     */
    public void cool(long amount) {
        synchronized (monitor) {
            if (currentMode == Mode.CLOSED) {
                throw new IllegalStateException("Stream is closed.");
            }

            if (amount < 0) {
                // Reject negative cooling amounts without mutation.
                return;
            }

            long oldHeat = this.heat;
            this.heat -= amount;
            if (this.heat < 0) {
                this.heat = 0;
            }

            // Recompute mode (Only matters if we were potentially overheated)
            if (this.heat < this.threshold && currentMode == Mode.OVERHEATED) {
                this.currentMode = Mode.NOMINAL;
            }
            // Note: If heat remains >= threshold, mode stays OVERHEATED.
            
            monitor.notifyAll(); // Wake potential waiters (writers/readers) about state change
        }
    }

    /**
     * Sets a new heat threshold. Recomputes mode and wakes waiters without blocking on I/O.
     * @throws IllegalStateException if the stream is closed.
     */
    public void setThreshold(long newThreshold) {
        synchronized (monitor) {
            if (currentMode == Mode.CLOSED) {
                throw new IllegalStateException("Stream is closed.");
            }

            if (newThreshold <= 0) {
                throw new IllegalArgumentException("Threshold must be positive.");
            }

            this.threshold = newThreshold;

            // Recompute mode based on current heat level
            if (this.heat >= this.threshold) {
                this.currentMode = Mode.OVERHEATED;
            } else {
                this.currentMode = Mode.NOMINAL;
            }

            monitor.notifyAll(); // Wake potential waiters due to threshold change affecting acceptance criteria
        }
    }

    /**
     * Closes the circuit stream permanently. Sets mode to CLOSED and wakes all waiters.
     */
    public void close() {
        synchronized (monitor) {
            if (currentMode == Mode.CLOSED) {
                // Already closed, idempotent operation regarding state change
                return;
            }
            this.currentMode = Mode.CLOSED;
            // Wake all waiters so they can observe the CLOSED state and exit cleanly.
            monitor.notifyAll();
        }
    }

    /**
     * Returns a snapshot of the stream's state.
     * @return A structure containing coherent copies of buffer, cursor, heat, threshold, and mode.
     */
    public Snapshot snapshot() {
        synchronized (monitor) {
            // All components are volatile/protected access here, making this read linearizable w.r.t the moment of locking.
            long currentHeat = this.heat;
            long currentThreshold = this.threshold;
            Mode modeSnapshot = this.currentMode;

            byte[] copiedBuffer = null;
            int copyCursor = 0;
            if (buffer != null) {
                // Return a copy of the currently stored content up to the end (representing the stream content)
                copiedBuffer = new byte[buffer.length];
                System.arraycopy(buffer, 0, copiedBuffer, 0, buffer.length);
                // Cursor in snapshot refers to the *current* read cursor position relative to the buffer state.
                copyCursor = this.cursor; 
            }

            return new Snapshot(copiedBuffer, copyCursor, currentHeat, currentThreshold, modeSnapshot);
        }
    }

    // --- Helper Classes for Snapshot and API Completeness ---

    /** Represents a coherent, copied view of the stream state at a point in time. */
    public static class Snapshot {
        public final byte[] bufferedData; // Copy of the stream content up to buffer.length
        public final int cursorPosition;   // Read cursor position relative to bufferedData
        public final long heatLevel;
        public final long thresholdValue;
        public final ThermostaticCircuitStream.Mode mode;

        public Snapshot(byte[] bufferedData, int cursorPosition, long heatLevel, long thresholdValue, ThermostaticCircuitStream.Mode mode) {
            this.bufferedData = bufferedData;
            this.cursorPosition = cursorPosition;
            this.heatLevel = heatLevel;
            this.thresholdValue = thresholdValue;
            this.mode = mode;
        }
    }
}

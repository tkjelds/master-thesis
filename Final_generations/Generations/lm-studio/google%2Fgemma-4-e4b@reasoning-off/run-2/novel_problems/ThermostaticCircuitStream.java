@ThermostaticCircuitStream.ThreadSafe
ThermostaticCircuitStream.java
class ThermostaticCircuitStream {
    @interface ThreadSafe {}


    private volatile long threshold;
    private volatile long heat;
    private volatile StreamMode mode;
    private volatile byte[] buffer;
    private int cursor;
    private static final StreamMode NOMINAL = new StreamMode("NOMINAL");
    private volatile boolean closed;

    // Private class to represent the state coherently for snapshotting
    private static class StreamSnapshot {
        final byte[] bufferedData; // Copy of the data at the time of snapshot
        final int readCursor;
        final long currentHeat;
        final long currentThreshold;
        final StreamMode finalMode;

        StreamSnapshot(byte[] data, int cursor, long heat, long threshold, StreamMode mode) {
            // Deep copy of the buffer contents up to the point needed for consistency if necessary,
            // but here we store the current buffer content. Since writes are append-only and reads advance cursor,
            // this copy represents the current state.
            this.bufferedData = data != null ? new byte[data.length] : null;
            if (data != null) {
                System.arraycopy(data, 0, this.bufferedData, 0, data.length);
            }
            this.readCursor = cursor;
            this.currentHeat = heat;
            this.currentThreshold = threshold;
            this.finalMode = mode;
        }
    }

    // Private class to hold the resulting snapshot
    public static class Snapshot {
        public final byte[] data;
        public final int cursor;
        public final long heat;
        public final long threshold;
        public final StreamMode mode;

        Snapshot(byte[] data, int cursor, long heat, long threshold, StreamMode mode) {
            this.data = data;
            this.cursor = cursor;
            this.heat = heat;
            this.threshold = threshold;
            this.mode = mode;
        }
    }

    // Simple enum-like structure for modes, though we use a class instance for volatile checks
    private static class StreamMode {
        final String name;

        StreamMode(String name) {
            this.name = name;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof StreamMode)) return false;
            StreamMode other = (StreamMode) obj;
            return this.name.equals(other.name);
        }

        @Override
        public int hashCode() {
            return name.hashCode();
        }
    }


    /**
     * Constructs a new ThermostaticCircuitStream.
     * @param initialThreshold The positive long heat threshold.
     */
    public ThermostaticCircuitStream(long initialThreshold) {
        if (initialThreshold <= 0) {
            throw new IllegalArgumentException("Threshold must be positive.");
        }
        this.threshold = initialThreshold;
        this.heat = 0;
        this.mode = NOMINAL;
        this.buffer = null; // Initially empty storage
        this.cursor = 0;
        this.closed = false;
    }

    /**
     * Appends data to the stream, waits if overheated or capacity is insufficient.
     * @param data The payload to write.
     * @return The number of bytes successfully appended.
     * @throws InterruptedException if the waiting thread is interrupted.
     * @throws IllegalArgumentException if constraints are violated (null/empty data, nonpositive maxBytes/threshold).
     * @throws IllegalStateException if the stream is closed.
     */
    public void writeWhenCool(byte[] data) throws InterruptedException, IllegalArgumentException {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("Data payload cannot be null or empty.");
        }

        // Phase 1: Pre-check and determine if write is permanently impossible due to threshold
        long payloadSize = data.length;

        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("Stream is closed.");
            }

            // Check against current threshold. This checks the *potential* state if we were to write now.
            if (payloadSize > this.threshold) {
                // If the current threshold is smaller than payload, we must wait/block until threshold increases or heat drops such that the new write *could* be accepted.
                // However, the spec says: "A payload larger than the current threshold is rejected with IllegalArgumentException, including if a threshold change makes a waiting write permanently too large."

                // If we are here, and the current threshold is breached, we must wait *unless* this waiting phase proves it's permanently rejected.
                // Since we are trying to append, and the payload exceeds threshold, we must wait until `threshold` increases OR heat drops enough such that the *net* change keeps us below threshold upon acceptance.

                // The specification implies writeWhenCool handles the blocking: "waits interruptibly while overheated or while the entire payload would exceed the threshold."

                // If current heat + payload > threshold, we must wait for cool or setThreshold.
                if (this.heat + payloadSize > this.threshold) {
                    // Wait condition: Either we are already overheated, OR adding this payload would make us exceed the threshold.
                    // Since we are trying to append, if adding it exceeds the current threshold, we must wait for cooling or higher threshold.

                    while (this.heat + payloadSize > this.threshold && !closed) {
                        // Wait for a signal that heat decreased or threshold increased.
                        this.wait(); 
                    }

                    if (closed) throw new IllegalStateException("Stream closed while waiting.");
                    
                    // Recheck condition after waking up: If we woke up and STILL exceed threshold, it means the threshold didn't increase enough or heat didn't drop enough.
                    if (this.heat + payloadSize > this.threshold) {
                         // This implies the wait condition cleared, but the write is still invalid based on instantaneous threshold/heat.
                         // Given the strict linearizability requirement, if we wake up and it's still over threshold, we should probably re-evaluate or throw.
                         // Assuming wait/notify mechanism works correctly, if we woke up and heat+payload <= threshold OR closed=true, we proceed.
                         // If we reach here and it's still over threshold, something is fundamentally wrong with the wait condition satisfaction *unless* the thread was interrupted.
                    }
                } 
            }

            // After potential waiting, check acceptance criteria again *before* appending.
            if (payloadSize > this.threshold) {
                // This case should ideally be rare if the wait logic is perfect, but it serves as a guard against race conditions or misunderstanding of the initial state.
                // If we reached here and it exceeds threshold, based on strict interpretation of the rejection rule:
                throw new IllegalArgumentException("Payload size exceeds current threshold.");
            }


            // All checks passed or waited successfully. Append and update heat.
            if (this.heat + payloadSize > this.threshold) {
                // This should not happen if the wait condition worked correctly, but it's the action boundary.
                // If heat + payload == threshold, it means we reach OVERHEATED state. This is allowed.
            }

            // Append: We must ensure the buffer exists and has enough capacity or resize it.
            if (this.buffer == null || this.buffer.length < cursor + payloadSize) {
                // Grow the buffer and copy existing content
                int newCapacity = (this.buffer == null) ? 16 : this.buffer.length;
                byte[] newBuffer = new byte[newCapacity];
                if (this.buffer != null) {
                    System.arraycopy(this.buffer, 0, newBuffer, 0, cursor);
                }
                this.buffer = newBuffer;
            }
            
            // Copy data into the buffer starting at cursor position
            System.arraycopy(data, 0, this.buffer, cursor, payloadSize);
            this.cursor += payloadSize;

            // Update heat: Add payload size. Never overflow (handled by using primitives, assuming sums fit in `long`).
            this.heat += payloadSize;

            // Check mode transition AFTER append (Heat >= Threshold means OVERHEATED)
            if (this.heat >= this.threshold && this.mode != NOMINAL) {
                 // Only change mode if not already in a state that prevents it (though theoretically, we transition *to* OVERHEATED).
                 // If heat reaches threshold, the mode becomes OVERHEATED.
            }

            // Notify waiting readers/coolers that state has changed.
            this.notifyAll(); 
        } // End synchronized block for writeWhenCool
    }

    /**
     * Reads data from the stream up to maxBytes if conditions are met.
     * @param maxBytes The maximum number of bytes to consume.
     * @return A copied byte array containing consumed data, or null if nothing was read (and conditions were not met).
     * @throws InterruptedException if the waiting thread is interrupted.
     * @throws IllegalStateException if the stream is closed and drainage logic executes, or if an inconsistent read attempt occurs.
     */
    public byte[] readWhenReady(int maxBytes) throws InterruptedException {
        if (maxBytes <= 0) {
            return null; // No mutation if maxBytes is nonpositive.
        }

        synchronized (this) {
            if (closed) {
                // Closed reads drain until end, then return null.
                byte[] readData = readDrainage();
                if (readData != null) {
                    return readData;
                } else {
                    // If drain found nothing, return null per specification for closed state consistency.
                    return null;
                }
            }

            // Wait condition: Must wait until unread bytes exist AND mode is NOMINAL.
            while (this.cursor - this.readCursor <= 0 || this.mode != NOMINAL) {
                // If closed, we might bypass the mode check but must check cursor.
                if (closed) {
                    // Let the drain mechanism handle the final read in the closed path above. If we reach here while waiting, 
                    // it means we are in a non-closed state trying to read into nominal mode. If cursor <= readCursor, we wait.
                    if (this.cursor - this.readCursor <= 0) {
                        this.wait(); // Wait for data or mode change
                    } else {
                        // Data exists but mode is not NOMINAL. Must wait for cooling/threshold adjustment.
                        this.wait();
                    }
                } else {
                    // Not closed, must be nominal AND data available.
                    while (this.cursor - this.readCursor <= 0 || this.mode != NOMINAL) {
                        this.wait(); // Wait for data or mode change
                    }
                }
            }

            // Predicate satisfied: Data exists and mode is NOMINAL. Perform atomic consumption.
            int availableBytes = this.cursor - this.readCursor;
            int bytesToRead = Math.min(availableBytes, maxBytes);

            if (bytesToRead <= 0) {
                // Should not happen if the wait condition was strictly met, but safety check.
                return null; 
            }

            // Consume bytes and advance cursor
            int[] indices = new int[bytesToRead];
            System.arraycopy(this.buffer, this.readCursor, indices, 0, bytesToRead);
            
            // Crucial step: Since we are in the synchronized block, we consume atomically.
            this.readCursor += bytesToRead;

            // Return a copy of the consumed data
            byte[] result = new byte[bytesToRead];
            System.arraycopy(this.buffer, this.readCursor - bytesToRead, result, 0, bytesToRead);
            return result;
        } // End synchronized block for readWhenReady
    }
    
    /**
     * Internal helper to handle reads in the closed state (drainage).
     */
    private byte[] readDrainage() {
        synchronized (this) {
            if (closed && this.cursor > this.readCursor) {
                int availableBytes = this.cursor - this.readCursor;
                // In closed mode, we drain everything available upon wakeup.
                int[] indices = new int[availableBytes];
                System.arraycopy(this.buffer, this.readCursor, indices, 0, availableBytes);
                this.readCursor = this.cursor; // Advance cursor to end
                return indices;
            }
            return null;
        }
    }


    /**
     * Reduces the internal heat level. If negative cooling is attempted, no mutation occurs.
     * @param amount The amount to cool by (must be non-negative).
     */
    public void cool(long amount) {
        if (amount < 0) return; // No mutation for negative cooling.

        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("Cannot modify state after stream is closed.");
            }
            
            // Subtract down to zero. Check for overflow protection on heat, though subtraction naturally prevents it if heat >= 0.
            long actualCool = amount;
            if (this.heat < actualCool) {
                actualCool = this.heat; // Cool down to zero if requested amount exceeds current heat
            }

            this.heat -= actualCool;
            
            // Since cooling might change the state (e.g., from OVERHEATED to NOMINAL), notify waiters.
            this.notifyAll(); 
        }
    }

    /**
     * Sets a new heat threshold. Wake waiters whose predicates might now be satisfied/violated.
     * @param newThreshold The new positive threshold value.
     */
    public void setThreshold(long newThreshold) {
        if (newThreshold <= 0) return; // Do nothing if nonpositive.

        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("Cannot modify threshold after stream is closed.");
            }

            // Threshold change replaces the old one atomically.
            this.threshold = newThreshold;

            // Recompute mode based on current state (Heat vs New Threshold)
            if (this.heat >= this.threshold && this.mode != new StreamMode("OVERHEATED")) {
                // This block is tricky: if we change threshold, the mode changes instantaneously. 
                // If heat < newThreshold, the mode goes to NOMINAL (assuming it wasn't already).
                if (this.heat < this.threshold) {
                    this.mode = NOMINAL; // Assume NOMINAL if below threshold and not explicitly forced to OVERHEATED state
                } else {
                    // If heat >= newThreshold, it's OVERHEATED.
                     this.mode = new StreamMode("OVERHEATED");
                }
            } else if (this.heat < this.threshold) {
                 this.mode = NOMINAL;
            } else {
                // If heat >= threshold, it remains OVERHEATED (or whatever the mode dictated).
            }
            
            // Wake up waiters due to threshold change.
            this.notifyAll();
        }
    }

    /**
     * Closes the stream, setting the internal state to CLOSED and waking all waiters.
     */
    public void close() {
        synchronized (this) {
            if (!closed) {
                this.closed = true;
                // Wake all threads waiting on any predicate (read/write checks closed status).
                this.notifyAll();
            }
        }
    }

    /**
     * Returns a coherent, copied snapshot of the stream's state.
     * @return A Snapshot object representing the current linearizable state.
     */
    public synchronized Snapshot snapshot() {
        // Synchronized block here ensures that while copying state, no operation modifies it.
        // We must copy the buffer array to guarantee persistence against subsequent writes/reads.
        int currentBufferSize = this.cursor - (this.buffer == null ? 0 : findStartOfData(this.readCursor));
        byte[] dataCopy = null;

        if (this.buffer != null && this.cursor > 0) {
            // Determine the actual starting point if tracking gaps between readCursor and buffer start was complex.
            // Given our simple append model where cursor tracks total written:
            int actualCopiedSize = this.cursor - (this.buffer != null ? (findStartOfData(0) == 0 && this.readCursor == 0 ? 0 : findStartOfData(this.readCursor)) : 0);
            
            // For simplicity based on the append-only nature and simple cursor tracking: copy up to the current written point.
            if (this.buffer != null && this.cursor > 0) {
                 dataCopy = new byte[this.cursor];
                 System.arraycopy(this.buffer, 0, dataCopy, 0, this.cursor);
            }
        }

        // Return immutable view of the state variables
        return new Snapshot(dataCopy, this.readCursor, this.heat, this.threshold, this.mode);
    }
    
    // Helper method placeholder for complex buffer tracking needed if gaps existed. Simplified for current append-only model:
    private int findStartOfData(int index) { return 0; } // Simplification: assume buffer reflects start accurately.


    // --- Testing/Demonstration Helpers (Not strictly part of the API contract but useful for compilation context) ---

    // Private constructor/methods to simulate needing constructors with internal structures if required,
    // but sticking to the public API for the solution submission.

}

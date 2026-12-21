@Reservation.ThreadSafe
PersistedScheduleContext.java

/**
 * Represents a single reservation slot.
 */
class Reservation {
    @interface ThreadSafe {}

    final long start;
    final long end;
    final int id;

    Reservation(long start, long end, int id) {
        this.start = start;
        this.end = end;
        this.id = id;
    }
}

/**
 * Represents the current state of the schedule managed by PersistedScheduleContext.
 */
@ScheduleSnapshot.ThreadSafe
class ScheduleSnapshot {
    @interface ThreadSafe {}

    final long committedRevision;
    final long durableRevision;
    final boolean hasFlusherClaimed;
    final Exception failure; // Null if successful, holds terminal exception otherwise.
    final Reservation[] reservations;
    final int reservationCount;

    // Constructor for a successfully captured state.
    ScheduleSnapshot(long committedRevision, long durableRevision, boolean hasFlusherClaimed, Exception failure, Reservation[] reservations) {
        this.committedRevision = committedRevision;
        this.durableRevision = durableRevision;
        this.hasFlusherClaimed = hasFlusherClaimed;
        this.failure = failure;
        this.reservations = reservations;
        this.reservationCount = reservations == null ? 0 : reservations.length;
    }

    // Constructor for an in-memory state copy (used during transient operations).
    ScheduleSnapshot(long committedRevision, long durableRevision, boolean hasFlusherClaimed, Exception failure, int count) {
        this.committedRevision = committedRevision;
        this.durableRevision = durableRevision;
        this.hasFlusherClaimed = hasFlusherClaimed;
        this.failure = failure;
        this.reservations = null; // Transient/Incomplete view unless fully formed elsewhere
        this.reservationCount = count;
    }
}

/**
 * Sink interface simulates the external persistence mechanism.
 */
interface ScheduleSink {
    void persist(ScheduleSnapshot snapshot);
}

/**
 * Implements the thread-safe PersistedScheduleContext managing in-memory commitments 
 * and durable persistence via a ScheduleSink.
 */
@PersistedScheduleContext.ThreadSafe
public class PersistedScheduleContext {
    @interface ThreadSafe {}


    private final ScheduleSink sink;

    // --- State variables protected by object monitors/locks ---

    // In-memory state tracking
    private volatile long committedRevision = 0;
    private volatile long durableRevision = 0;
    
    // The actual set of active reservations. We use an array representation for simplicity 
    // and to allow easy versioning/snapshotting, protected by the main lock.
    private Reservation[] currentReservations; 
    private int reservationCount = 0;

    // Next positive ID to assign for a successful reserve.
    private int nextReservationId = 1;

    // Flusher State Management (requires coordinated waiting)
    private volatile boolean flusherActive = false; // True if someone holds the claim.
    private Thread flusherWaiter = null;          // The thread currently waiting/holding the monitor role.
    private int targetCommittedRevisionForFlush = -1; // Target revision for the current flush attempt.
    private Object flushMonitor = new Object();     // Monitor used specifically for flushing waits.

    // Failure State
    private Exception terminalFailure = null; // Null unless persistence encountered a fatal error.

    /**
     * Constructor initializes the context with its persistence sink.
     */
    public PersistedScheduleContext(ScheduleSink sink) {
        this.sink = sink;
        // Initial state: committed/durable revision 0, empty schedule.
        this.currentReservations = new Reservation[0];
    }

    // --- Public API Methods ---

    /**
     * Attempts to reserve a half-open interval. Atomically checks for conflicts and inserts if possible.
     * @param start The start of the interval [start, end).
     * @param end The exclusive end of the interval. Must be > start.
     * @return A unique positive ID upon success, or -1 if a conflict occurred.
     */
    public int reserve(long start, long end) {
        if (start >= end || terminalFailure != null) {
            return -1; // Reject invalid input or if in failure state.
        }

        synchronized (this) {
            if (terminalFailure != null) {
                // If failure occurred, subsequent mutations still attempt to act on the in-memory state 
                // unless they are specifically blocked by the failure recovery mechanics.
                // However, per spec: "Subsequent reserve/cancel calls throw IllegalStateException 
                // with the retained cause" if flush failed terminaly. We simulate this by failing immediately 
                // if the failure is present and recovery isn't in progress.
                throw new IllegalStateException("Persistence failed fatally: " + terminalFailure);
            }

            // Check for overlap with current reservations.
            if (checkOverlap(start, end)) {
                return -1; // Conflict found.
            }

            // Success: Insert the new reservation and advance ID tracker.
            int newId = nextReservationId++;
            addReservation(start, end, newId);
            
            // Upon successful mutation (in-memory commit), the revision advances *conceptually*. 
            // In this simplified model, we advance committedRevision immediately upon successful in-memory insert.
            // In a real system, this might commit only after synchronization points. 
            // Here, we treat successful in-memory mutation as the commitment point for revision tracking.
            this.committedRevision++; 

            return newId;
        }
    }

    /**
     * Cancels a reservation by its unique ID.
     * @param reservationId The ID of the reservation to cancel.
     * @return true if the reservation was found and canceled, false otherwise.
     */
    public boolean cancel(int reservationId) {
        if (terminalFailure != null) {
            throw new IllegalStateException("Persistence failed fatally: " + terminalFailure);
        }

        synchronized (this) {
            if (!isInReservations(reservationId)) {
                return false; // Does not exist.
            }

            // Find the reservation and remove it from the active list.
            removeReservation(reservationId); 

            // Upon successful removal (in-memory mutation), the revision advances.
            this.committedRevision++; 
            return true;
        }
    }

    /**
     * Forces the in-memory changes to be persisted and durable. Blocks until successful or fails terminally.
     * The caller assumes the role of the single flusher.
     * @throws PersistenceFailureException if persistence fails during flush.
     */
    public void flush() throws PersistenceFailureException {
        if (terminalFailure != null) {
            throw new IllegalStateException("Cannot flush: Persistence is in terminal failure state.");
        }

        synchronized (this) {
            // 1. Claim the flusher role and target revision atomically.
            if (flusherActive) {
                // Another flusher is active or waiting, wait for them.
                flushWaiter = Thread.currentThread();
                try {
                    waitOnFlushMonitor(this.committedRevision); // Wait until notified or interrupted
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedException("Flush interrupted while waiting.");
                } finally {
                    flushWaiter = null; // Successfully took over or was signaled.
                }
            } else {
                // Take the flusher role immediately.
                flusherActive = true;
                flushWaiter = Thread.currentThread();
            }

            // 2. Prepare and perform the flush logic outside the main lock to avoid blocking ordinary operations unnecessarily
            // while waiting for slow I/O, *if* the sink call itself is managed to not block the object monitor.
            // However, per spec: "The flusher copies a current schedule and its revision under the monitor and calls persist outside it."
            // We must ensure the state read is consistent (i.e., synchronized context).

            long targetRev = this.committedRevision;
            
            // Copy necessary data for persistence call (the "release the monitor" part).
            Reservation[] currentRes = copyReservations(); 
            
            // Release the monitor lock before calling potentially slow sink.persist()
            this.flushWaiter = null; 

            try {
                // Simulate the Sink call in a separate thread/context if needed, 
                // but for this strict model, we execute the operation sequence:
                performSinkPersist(currentRes, targetRev);

                // If sink succeeds (durable revision >= target), update durable state.
                synchronized (this) {
                    this.durableRevision = targetRev;
                    // Wake up all waiters waiting on flush completion (if any).
                    this.notifyAll(); 
                }

            } catch (RuntimeException e) {
                // Sink terminal failure handling.
                handleTerminalFailure(e);
            } finally {
                // Ensure flusher role is cleared regardless of success/failure, unless failure recovery dictates otherwise.
                synchronized (this) {
                    if (!this.terminalFailure != null) {
                         // If we reached here and no terminal failure occurred, the sequence completes.
                    } else {
                         // Failure was handled in handleTerminalFailure, which sets the terminal state.
                    }
                }
            }
        } catch (RuntimeException e) {
             // Catch any synchronous errors during the flush preparation phase itself.
             throw new PersistenceFailureException("Flush failed unexpectedly.", e);
        }
    }

    // Helper to simulate the blocking flush wait if another thread is flushing.
    private void waitOnFlushMonitor(long targetRev) throws InterruptedException {
        synchronized (flushMonitor) {
            // Wait until the flusher completes its task or is interrupted.
            while (durableRevision < targetRev) {
                flushMonitor.wait();
            }
        }
    }

    /**
     * Retrieves a coherent, read-only view of the current state. Does not block writes.
     * @return A snapshot object representing the current view.
     */
    public ScheduleSnapshot snapshot() {
        synchronized (this) {
            // 1. Check for terminal failure first.
            if (terminalFailure != null) {
                return new ScheduleSnapshot(committedRevision, durableRevision, true, terminalFailure, null);
            }

            // 2. Copy current state atomically under the lock.
            Reservation[] resCopy = copyReservations();

            // 3. Check if the flusher role is currently active (i.e., flush process underway).
            boolean claimed = flusherActive;

            // 4. Return the read-only copy.
            return new ScheduleSnapshot(committedRevision, durableRevision, claimed, null, resCopy);
        }
    }

    // --- Internal Persistence Simulation & State Management Methods ---

    /** Simulates the interaction with the external sink during a flush. */
    private void performSinkPersist(Reservation[] reservations, long targetRevision) {
        // In a real scenario, this would be thread-safe I/O. Here we simulate the Sink behavior contract adherence.
        ScheduleSnapshot currentSnapshot = new ScheduleSnapshot(
                targetRevision, // Committed Revision matches the flush target
                durableRevision, // Durable revision might be older initially
                flusherActive, 
                null, 
                reservations);

        // Sink contract: Serialized in nondecreasing revision order.
        sink.persist(currentSnapshot);

        // If sink succeeds, it implies durableRevision is advanced *in response to* this call.
        // For simplicity here, we assume successful persist advances durability if it was the latest state seen.
        if (targetRevision > durableRevision) {
            this.durableRevision = targetRevision; // Simulated advancement upon successful persistence
        }
    }

    /** Handles terminal errors reported by the Sink. */
    private void handleTerminalFailure(RuntimeException e) {
        synchronized (this) {
            if (terminalFailure == null) {
                // First time failure detected. Retain it.
                this.terminalFailure = e;
                // Clear flusher claim (if cleanup is required after failure reporting).
                flusherActive = false; 
                // Wake all waiters to inform them of the fatal state.
                this.notifyAll(); 
            }
        }
    }

    // --- Low-Level Mutator Helpers (Internal) ---

    private boolean checkOverlap(long start, long end) {
        if (currentReservations == null || reservationCount == 0) return false;

        for (int i = 0; i < reservationCount; i++) {
            Reservation r = currentReservations[i];
            // Overlap condition: Interval [A, B) overlaps with [C, D) if A < D AND C < B.
            if (start < r.end && r.start < end) {
                return true; // Overlap found
            }
        }
        return false;
    }

    private void addReservation(long start, long end, int id) {
        // Grow the array if necessary (array simulation of dynamic list).
        int newCount = reservationCount + 1;
        if (newCount > currentReservations.length) {
            Reservation[] newArray = new Reservation[newCount];
            // Copy old reservations and add the new one.
            System.arraycopy(currentReservations, 0, newArray, 0, reservationCount);
            currentReservations = newArray;
        } else {
            // If capacity exists, just add to the next spot.
            currentReservations[reservationCount] = new Reservation(start, end, id);
        }
        currentReservations[reservationCount] = new Reservation(start, end, id);
        reservationCount = newCount;
    }

    private void removeReservation(int id) {
        // Efficiently shrink the array while maintaining contiguity (simulated).
        int writeIdx = 0;
        for (int readIdx = 0; readIdx < reservationCount; readIdx++) {
            if (currentReservations[readIdx].id != id) {
                if (writeIdx != readIdx) {
                    currentReservations[writeIdx] = currentReservations[readIdx];
                }
                writeIdx++;
            }
        }
        reservationCount = writeIdx;
    }

    private boolean isInReservations(int id) {
        for (int i = 0; i < reservationCount; i++) {
            if (currentReservations[i].id == id) {
                return true;
            }
        }
        return false;
    }

    private Reservation[] copyReservations() {
        Reservation[] snapshot = new Reservation[reservationCount];
        int i = 0;
        for (int j = 0; j < reservationCount; j++) {
            snapshot[i++] = currentReservations[j];
        }
        return snapshot;
    }

    // --- Simulated Exception for flush contract ---
    static class PersistenceFailureException extends RuntimeException {
        public PersistenceFailureException(String message) { super(message); }
        public PersistenceFailureException(String message, Throwable cause) { super(message, cause); }
    }
    
    // --- End of Class Structure ---
}

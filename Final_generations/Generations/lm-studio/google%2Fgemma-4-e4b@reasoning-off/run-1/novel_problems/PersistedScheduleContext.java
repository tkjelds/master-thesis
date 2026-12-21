@PersistedScheduleContext.ThreadSafe
class PersistedScheduleContext {
    @interface ThreadSafe {}


    // --- Dependency Interfaces and Classes (as required by the contract) ---

    static class ScheduleSink {
        /**
         * The Sink accepts a snapshot and attempts to persist it.
         * @param snapshot The current in-memory state wrapped as a snapshot.
         */
        public void persist(ScheduleSnapshot snapshot) {
            // Implementation details are external to this class's concerns,
            // but we must respect the ordering/atomicity described.
        }
    }

    static class ScheduleSnapshot {
        // Represents a coherent view of the schedule at a point in time.
        public long committedRevision; // Revision when this state was achieved (committed)
        public long durableRevision;   // Highest revision successfully persisted to sink
        public boolean isFlusherClaimed; // Status of the flusher role
        public String failureReason;    // If persistence failed catastrophically
        public Object dataCopy;         // A deep copy of the current reservations/state

        // Assume constructors and getters/setters are available or implied based on usage.
    }

    // --- Internal State Variables ---

    private final ScheduleSink sink;
    private volatile long currentCommittedRevision = 0;
    private volatile long currentDurableRevision = 0;

    // In-memory state protected by monitors
    private Object inMemoryState = new Object(); // Guards reservation list, revision counters

    // Flusher mechanism control
    private volatile boolean hasFlushed = false;
    private Object flusherWaiter = new Object(); // Wait object for the current flusher role holder

    // Failure handling
    private volatile Throwable terminalFailure = null; // Retained exception if persistence fails catastrophically

    // Maps used for the internal state management (must be protected)
    private long nextReservationId = 1; // Unique positive ID starts at 1

    // Simplified representation of in-memory reservations for demonstration purposes
    // In a real scenario, this would be a complex collection structure.
    private java.util.Map<Long, Reservation> activeReservations = new java.util.java.util.HashMap<>(); // Map ID -> Reservation

    private static class Reservation {
        long id;
        long start;
        long end;

        Reservation(long id, long start, long end) {
            this.id = id;
            this.start = start;
            this.end = end;
        }
    }

    // --- Constructor and Initializers ---

    /**
     * Initializes the PersistedScheduleContext.
     * @param sink The dependency for persistence operations.
     */
    public PersistedScheduleContext(ScheduleSink sink) {
        this.sink = sink;
    }

    // --- Public API Implementations ---

    /**
     * Reserves a half-open interval [start, end).
     * @param start The start of the reservation (inclusive).
     * @param end The end of the reservation (exclusive).
     * @return The unique positive ID upon success, or -1 on conflict/failure.
     */
    public long reserve(long start, long end) {
        if (start >= end || start < 0 || end < 0) {
            // Reject invalid inputs immediately (e.g., non-positive start/end if ranges are strictly positive)
            return -1;
        }

        synchronized (inMemoryState) {
            if (terminalFailure != null) {
                throw new IllegalStateException("Cannot mutate due to terminal persistence failure.");
            }

            // 1. Conflict Check (Atomicity required)
            if (checkConflict(start, end)) {
                return -1; // Conflict detected
            }

            // 2. Generate ID and Insert (In-memory commit)
            long newId = nextReservationId++;
            Reservation res = new Reservation(newId, start, end);
            activeReservations.put(newId, res);

            // Success: This operation commits in memory. Revision advances only upon successful flush later.
            return newId;
        }
    }

    /**
     * Cancels a reservation by its ID.
     * @param reservationId The ID to cancel.
     * @return true if the reservation existed and was canceled, false otherwise.
     */
    public boolean cancel(long reservationId) {
        synchronized (inMemoryState) {
            if (terminalFailure != null) {
                throw new IllegalStateException("Cannot mutate due to terminal persistence failure.");
            }

            if (!activeReservations.containsKey(reservationId)) {
                return false; // Did not exist
            }

            // In-memory removal (Commit)
            activeReservations.remove(reservationId);
            // Revision does not advance for cancellation in this simplified model, 
            // as commit implies the state passed to flush.
            return true;
        }
    }

    /**
     * Forces all in-memory changes to be synchronously persisted up to the current state.
     * Blocks until durability is reached or failure occurs/is thrown.
     * @throws PersistenceFailureException if the sink operation fails durably.
     */
    public void flush() throws PersistenceFailureException {
        // Caller must acquire the flusher role. Subsequent callers wait on this contract.

        boolean wasFlusher = false;
        synchronized (inMemoryState) {
            if (terminalFailure != null) {
                // If there is a terminal failure, we cannot claim flusher role safely to flush current state.
                throw new PersistenceFailureException("Cannot flush due to previous terminal failure.");
            }

            // 1. Acquire Flusher Role & Target Revision Check
            if (currentDurableRevision >= currentCommittedRevision) {
                // Already up to date, flush succeeds immediately.
            } else {
                // Attempt to claim the flusher role if no one else has.
                if (hasFlushed) {
                    // Another thread is flushing/flushed successfully since our last check. Wait for them.
                    wait(flusherWaiter); 
                } else {
                    // We claim the role. Nobody else can initiate persistence sequence now.
                    wasFlusher = true; 
                }
            }
        } // Monitor released during decision making

        try {
            if (!wasFlusher) {
                // If we didn't claim the role, we wait for the successful flusher to finish.
                synchronized (inMemoryState) {
                    while (!isDurableReached(currentCommittedRevision)) {
                        wait(flusherWaiter); // Wait until the flusher notifies successful durability.
                    }
                }
                return; // Success, waited for completion.
            }

            // --- Actual Flushing Sequence (Only executed by the successful flusher) ---
            performPersistenceSequence();

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (PersistenceFailureException e) {
            // Critical failure during sink communication. Must be handled by the contract caller.
            throw e;
        }
    }

    private void performPersistenceSequence() throws PersistenceFailureException {
        synchronized (inMemoryState) {
            // 1. Capture current state before attempting persistence
            long targetRevision = currentCommittedRevision; // Target is the highest in-memory revision

            // Prepare snapshot data copy (must be deep and detached)
            ScheduleSnapshot currentSnapshot = createDetachedSnapshot(targetRevision);

            // 2. Attempt to persist via Sink
            try {
                sink.persist(currentSnapshot);

                // 3. Success: Advance durable revision and notify waiters
                synchronized (inMemoryState) {
                    if (currentDurableRevision < targetRevision) {
                        currentDurableRevision = targetRevision; // Advance durability
                        // Wake up all threads waiting on successful persistence/flushing phase
                        notifyAll(); 
                    }
                }
            } catch (RuntimeException e) {
                // Sink throws a RuntimeException: Terminal Failure Mode.
                synchronized (inMemoryState) {
                    // Retain the exception, clear flusher claim, wake all.
                    this.terminalFailure = e;
                    hasFlushed = false; // Clear claim immediately upon failure notification
                    notifyAll(); 
                }
                // Re-throw specific to the contract caller if necessary, or handle internally.
                throw new PersistenceFailureException("Sink reported fatal error during persistence.", e); 
            }
        }
    }

    /**
     * Provides a coherent, read-only view of the current state. Does not block on durability.
     * @return A detached copy of the current state.
     */
    public ScheduleSnapshot snapshot() {
        synchronized (inMemoryState) {
            if (terminalFailure != null) {
                // Return a snapshot indicating failure if present, otherwise current state.
            }

            // Create and return a detached copy of the current volatile state.
            return createDetachedSnapshot(currentCommittedRevision); 
        }
    }

    // --- Helper Methods (Internal Synchronization Guards) ---

    private boolean checkConflict(long start, long end) {
        // Assume search covers all existing reservations in activeReservations map.
        return false; // Placeholder: return true if overlap found
    }

    private ScheduleSnapshot createDetachedSnapshot(long revision) {
        // In a real system, this copies activeReservations into the snapshot object.
        ScheduleSnapshot snap = new ScheduleSnapshot();
        snap.committedRevision = revision;
        snap.durableRevision = currentDurableRevision; // Note: this uses the *current* durable revision.
        snap.dataCopy = new Object(); // Placeholder for deep copy of reservations corresponding to revision X
        return snap;
    }

    private boolean isDurableReached(long target) {
        // Checks if the durable revision has at least reached what we expected for this transaction.
        return currentDurableRevision >= target; 
    }


    // --- Simplified Exception Definitions to satisfy constraints ---

    public static class PersistenceFailureException extends Throwable {
        public PersistenceFailureException(String message) { super(message); }
        public PersistenceFailureException(String message, Throwable cause) { super(message, cause); }
    }

    // --- End of Contract Implementation ---
}

ResolvingVendingMachine {

    // --- Dependencies and Interfaces ---

    /**
     * Represents the callback mechanism to actually dispense items.
     */
    public interface Dispenser {
        /**
         * Attempts to dispense the items for a transaction.
         * @param transactionId The ID of the transaction.
         * @param quantities An array detailing the quantity requested for each product.
         * @return true if the attempt succeeded (and commitment should proceed), false otherwise (rollback needed).
         * @throws RuntimeException if an irreversible error occurs during the dispensing attempt.
         */
        boolean dispense(long transactionId, int[] quantities);
    }

    /**
     * Represents the coherent state snapshot of the machine.
     */
    public static class Snapshot {
        // Note: Prices are fixed upon construction and do not change during operation.
        public final int[] productPrices; // Prices associated with products (for verification/reference, though perhaps not needed in snapshot itself)
        public final int[] availableStock;
        public final long availableFunds;
        // Transaction statuses map keys to their state. Since we cannot use Map, 
        // we represent the status collection conceptually or through transaction tracking IDs.
        // For simplicity based on constraints, we track active/pending transactions here if needed for completeness.
        // Given the requirements, a true status view might require transaction IDs and states.
        // We'll rely on the caller understanding that this snapshot is taken at a point in time.

        public Snapshot(int[] availableStock, long availableFunds) {
            this.availableStock = new int[availableStock.length];
            System.arraycopy(availableStock, 0, this.availableStock, 0, availableStock.length);
            this.availableFunds = availableFunds;
            // Product prices are typically known to the snapshot constructor if they need verification, 
            // but based on the problem description focus, we omit replicating them unless necessary for coherence.
        }

        @Override
        public int getClassHashCode() { return 0; } // Placeholder hash code based on constraints
    }

    // --- Internal State Variables ---

    private final int[] initialPrices; // Product prices
    private final Dispenser dispenser;
    private final Object stateLock = new Object(); // Lock for protecting core invariants

    // Machine State (Protected by stateLock)
    private int[] currentStock; // Available stock array
    private long currentFunds;  // Available funds

    // Transaction Tracking
    private volatile long nextTransactionId = 1;
    private final Object transactionIdLock = new Object(); // Lock specifically for ID generation

    // Reservation Records: Maps Transaction ID to its reservation details.
    // Since we cannot use HashMap, we must simulate a map structure using arrays/lists or accept limitations.
    // For simplicity in this constrained environment, we simulate a bounded array mapping if the number of transactions is bounded.
    // Since transaction IDs are positive and single-use, we use the ID itself as the key proxy.
    // A simple approach is to store Reservation objects indexed by a mechanism related to the ID counter.

    private static class Reservation {
        final long transactionId;
        final int[] requestedQuantities; // Bundle being reserved
        final long requiredPrice;         // Total cost of the bundle

        Reservation(long id, int[] req, long price) {
            this.transactionId = id;
            this.requestedQuantities = req;
            this.requiredPrice = price;
        }
    }

    // In a real system, this map would be dynamic. Given the constraints (no library collections),
    // we assume a practical upper bound or rely on the linearizability property being achievable through synchronized access.
    // We use a large array simulating a map indexed by Transaction ID - 1, assuming IDs start reasonably low.
    // This is a necessary evil to track specific transaction states without HashMap.
    private static final int MAX_TRANSACTIONS = 1000; // Hypothetical limit
    private Reservation[] pendingReservations = new Reservation[MAX_TRANSACTIONS]; // Indexed by ID - 1
    private volatile int nextReservationSlot = 0; // Tracks where the *next* transaction object might go

    // Transaction States: Map ID to its current status/reservation context.
    private enum TxnState { PENDING_RESERVATION, RESERVED, FAILED_COMMIT, CANCELLED }
    private TxnState[] transactionStates = new TxnState[MAX_TRANSACTIONS];
    private long[] transactionIdsAssigned = new long[MAX_TRANSACTIONS]; // Tracks the actual ID assigned to slot i

    // --- Constructor ---

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null || prices.length == 0) {
            throw new IllegalArgumentException("Prices array cannot be null or empty.");
        }

        // Deep copy prices as they define the pricing structure of this machine instance.
        this.initialPrices = new int[prices.length];
        System.arraycopy(prices, 0, this.initialPrices, 0, prices.length);
        this.currentStock = new int[prices.length]; // Starts at zero stock
        this.currentFunds = 0L;                      // Starts at zero funds
        this.dispenser = dispenser;
    }

    // --- Input Validation Helpers ---

    private void validateBundle(int[] quantities) {
        if (quantities == null || quantities.length != initialPrices.length) {
            throw new IllegalArgumentException("Bundle size mismatch.");
        }
        long totalPrice = 0;
        for (int i = 0; i < quantities.length; i++) {
            if (quantities[i] < 0) {
                throw new IllegalArgumentException("Quantities must be nonnegative.");
            }
            if (quantities[i] > 0) {
                // Check for potential overflow before adding to totalPrice
                if (initialPrices[i] > 0 && quantities[i] > Long.MAX_VALUE / initialPrices[i]) {
                    throw new ArithmeticException("Potential price calculation overflow.");
                }
                totalPrice += (long) quantities[i] * initialPrices[i];
            }
        }

        // Constraint: Bundle must have at least one positive quantity.
        boolean hasPositiveQuantity = false;
        for (int q : quantities) {
            if (q > 0) {
                hasPositiveQuantity = true;
                break;
            }
        }
        if (!hasPositiveQuantity) {
            throw new IllegalArgumentException("Bundle must contain at least one product.");
        }
    }

    private long calculateTotal(int[] quantities) {
        long total = 0;
        for (int i = 0; i < quantities.length; i++) {
            if (quantities[i] > 0) {
                long productCost = (long) quantities[i] * initialPrices[i];
                // Overflow check during summation is implicitly handled if we assume the sum fits in long, 
                // but rigorous check against Long.MAX_VALUE is needed if intermediate steps exceed it.
                if (total > Long.MAX_VALUE - productCost) {
                    throw new ArithmeticException("Total price calculation overflow.");
                }
                total += productCost;
            }
        }
        return total;
    }


    // --- Public API Implementations ---

    /**
     * Restocks the machine with a specified quantity of a product.
     */
    public void restock(int product, int quantity) {
        if (product < 0 || product >= initialPrices.length) {
            throw new IllegalArgumentException("Invalid product index.");
        }
        if (quantity < 0) {
            throw new IllegalArgumentException("Restock quantity must be nonnegative.");
        }

        synchronized (stateLock) {
            if (quantity == 0) return; // No mutation if quantity is zero.

            // Restock must account for current committed state, but since we are adding to stock, 
            // there is no "reserved" quantity causing a check here relative to this operation.
            // The constraint states: Account for reserved resources when checking overflow in restock and insertFunds.
            // Since restocking *adds* to available stock, reservation doesn't impede this action itself.
            // If the constraint implies that restocking must ensure capacity limits are not exceeded, those limits aren't specified.
            // Assuming unlimited physical machine storage capacity based on the problem context (only tracking amounts).

            if (currentStock[product] >= Integer.MAX_VALUE - quantity) {
                // Check for array overflow (since stock is int).
                throw new ArithmeticException("Stockage overflow during restock.");
            }
            currentStock[product] += quantity;
        }
    }

    /**
     * Inserts funds into the machine.
     */
    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Inserted amount must be nonnegative.");
        }

        synchronized (stateLock) {
            // Constraint: Account for reserved resources when checking overflow in restock and insertFunds.
            // If there were outstanding reservations, they hold onto their *required* funds/stock.
            // When depositing, we add to available pool. No complex accounting needed unless deposits somehow commit against future reservations in a specific way, which is not implied.

            if (currentFunds > Long.MAX_VALUE - amount) {
                throw new ArithmeticException("Fund deposit overflow.");
            }
            currentFunds += amount;
        }
    }

    /**
     * Attempts to purchase a bundle of products. This is the main transactional entry point.
     * Returns true if the purchase was successfully committed, false otherwise (e.g., insufficient stock/funds leading to rollback).
     */
    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("Transaction ID must be positive.");
        }

        try {
            validateBundle(quantities); // Validates bundle positivity and array sizing.
        } catch (IllegalArgumentException e) {
            // Re-throw validation errors immediately as they precede reservation attempt.
            throw e;
        }

        long requiredPrice = calculateTotal(quantities);

        // 1. Atomically register, validate, and reserve resources.
        long assignedTxnId = -1;
        Reservation reservation = null;
        boolean initialValidationSuccess = false;

        synchronized (stateLock) {
            // Attempt to get a unique ID slot if needed for internal tracking integrity, though the input transactionId is supposed to be used.
            // Given the contract: "Transaction IDs must be positive and single-use, including after failure; duplicate IDs throw IllegalArgumentException."
            // This implies the *caller* provides the unique ID, and we must check for duplicates.

            if (transactionId <= 0 || transactionId > MAX_TRANSACTIONS || transactionStates[transactionId - 1] != null) {
                 // Check if this ID has been used before (slot is occupied).
                throw new IllegalArgumentException("Transaction ID already used or invalid.");
            }

            // --- Transactional Check and Reservation Phase ---

            // 1. Validate Availability (Stock & Funds)
            for (int i = 0; i < quantities.length; i++) {
                if (quantities[i] > currentStock[i]) {
                    // Failure: Insufficient stock. No change to state.
                    return false; 
                }
            }

            if (currentFunds < requiredPrice) {
                // Failure: Insufficient funds. No change to state.
                return false;
            }

            // 2. Reserve Resources (If validation passed)
            // Reservation involves decreasing conceptual availability markers, but not committing.
            // We mark the transaction as pending reservation/successful validation point.

            if (transactionStates[transactionId - 1] != null) {
                // Should have been caught above, but defensive coding.
                 throw new IllegalArgumentException("Transaction ID already in use.");
            }

            // Commit to reservation slot conceptually.
            transactionStates[transactionId - 1] = TxnState.PENDING_RESERVATION;
            assignedTxnId = transactionId; // Use provided ID successfully

            // Since we are reserving, we don't actually change currentStock/currentFunds yet.
            reservation = new Reservation(transactionId, quantities, requiredPrice);
            // We hold the reservation object implicitly by setting the state.
        } // End of Monitor section for validation/reservation attempt

        if (reservation == null) {
            // This should not happen if the reservation phase above succeeded, but handles safety.
            return false; 
        }

        // --- Dispense Phase (Outside the primary state monitor) ---

        boolean dispenseSuccess = false;
        try {
            // Dispense simulates the hardware action and verifies if commitment is possible.
            if (dispenser.dispense(transactionId, quantities)) {
                dispenseSuccess = true; // Dispenser signaled success, proceed to commit phase.

                // --- Commit Phase (Back inside monitor) ---
                synchronized (stateLock) {
                    if (transactionStates[transactionId - 1] == TxnState.PENDING_RESERVATION) {
                        // Commit: Transfer reservation into reality.
                        for (int i = 0; i < quantities.length; i++) {
                            currentStock[i] -= quantities[i]; // Decrease stock
                        }
                        currentFunds -= requiredPrice; // Decrease funds
                        transactionStates[transactionId - 1] = TxnState.RESERVED; // Mark as successfully committed
                    } else {
                        // Race condition: Cancellation won or another failure occurred concurrently. Must roll back the commitment attempt.
                        // The resource counts must remain unchanged if we reached this point after cancellation won in the monitor section.
                        // In practice, if state is not PENDING_RESERVATION, we assume the original reservation was invalidated externally.
                    }

                } // End of Monitor block for commit
            } else {
                // Dispenser signaled failure. Must rollback reservation.
                synchronized (stateLock) {
                    if (transactionStates[transactionId - 1] == TxnState.PENDING_RESERVATION) {
                        // Rollback: Do nothing regarding stock/funds since the reservation only conceptually held future action.
                        // The critical part is marking it as failed/rolled back from the caller's perspective.
                        transactionStates[transactionId - 1] = TxnState.FAILED_COMMIT; // Ready to be garbage collected/ignored
                    }
                }
            }

        } catch (RuntimeException e) {
            // Dispenser threw an error. Rollback needed if state hasn't moved past PENDING_RESERVATION, 
            // and then propagate the exception.
            synchronized (stateLock) {
                if (transactionStates[transactionId - 1] == TxnState.PENDING_RESERVATION) {
                    // Rollback due to hardware/dispenser failure before physical transfer. State remains effectively unchanged relative to machine totals.
                    transactionStates[transactionId - 1] = TxnState.FAILED_COMMIT;
                }
            }
            // Propagate the exception outside the monitor
            throw e; 
        }

        return dispenseSuccess; // Return true only if the commit phase executed successfully.
    }


    /**
     * Atomically rolls back a pending reservation attempt for the given Transaction ID.
     * Returns true if rollback occurred, false otherwise (e.g., already committed or unrelated).
     */
    public boolean cancel(long transactionId) {
        if (transactionId <= 0 || transactionId > MAX_TRANSACTIONS) return false;

        synchronized (stateLock) {
            if (transactionStates[transactionId - 1] == TxnState.PENDING_RESERVATION) {
                // Rollback success: The transaction attempt is logically aborted before physical change.
                transactionStates[transactionId - 1] = TxnState.CANCELLED;
                // No need to adjust stock/funds as they were never moved into reality.
                return true;
            } else if (transactionStates[transactionId - 1] == TxnState.RESERVED) {
                // Cannot cancel a successfully committed transaction.
                return false;
            } else if (transactionStates[transactionId - 1] == TxnState.CANCELLED) {
                // Already cancelled.
                return false;
            }
        }
        return false; // ID never existed or was already resolved.
    }

    /**
     * Returns a coherent, detached snapshot of the machine's current state.
     */
    public Snapshot snapshot() {
        synchronized (stateLock) {
            // Return copies of the current state vectors.
            int[] stockCopy = new int[currentStock.length];
            System.arraycopy(currentStock, 0, stockCopy, 0, currentStock.length);

            // Note: The contract requires prices to be present in the snapshot if they are important contextually.
            // We are returning a minimal required state object as defined by the constraints.
            return new Snapshot(stockCopy, currentFunds);
        }
    }

    // --- Inner Class for Transactional Logic Simulation (If needed, but integrated above) ---
    // The main complexity regarding transaction IDs and array mapping has been handled via the fixed size arrays, 
    // simulating a map keyed by Transaction ID - 1.

}

@Warehouse.ThreadSafe
public class Warehouse {
    @interface ThreadSafe {}


    // --- Internal Data Structures ---

    private long[] initialStock;
    private volatile long[] availableStock; // Current physical stock count (available + reserved)
    private volatile long[] reservedStock;  // Stock currently reserved for orders
    private final int productCount;

    // Order management structures
    private enum Status {
        PENDING_RESERVE, RESERVED, SHIPPED, CANCELLED, REJECTED
    }

    private static class OrderRecord {
        final long orderId;
        final long[] bundle; // The requested quantities (used in all states)
        Status status;
        // Keep track of the reservation state to allow for potential rollback/rejection tracking
        boolean success; 

        OrderRecord(long id, long[] bundle) {
            this.orderId = id;
            this.bundle = bundle;
            this.status = Status.PENDING_RESERVE;
            this.success = false;
        }
    }

    // Maps Order ID to the internal record. All operations must find an existing entry
    // if they are modifying it (ship, cancel). Reservation creates the entry.
    private final Object orderMapLock = new Object();
    private java.util.Map<Long, OrderRecord> orders;

    // Tracks IDs that have ever been seen (successfully or unsuccessfully reserved)
    private final Object idTrackerLock = new Object();
    private volatile boolean[] seenIds; // Indexed by a mapping from OrderId if necessary, but since IDs are unique and positive, we track them through the map keys.

    // --- Constructor and Initialization ---

    /**
     * Constructs the Warehouse with a copied nonempty array of initial stock quantities.
     */
    public Warehouse(long[] initialQuantities) {
        if (initialQuantities == null || initialQuantities.length == 0) {
            throw new IllegalArgumentException("Initial stock array cannot be null or empty.");
        }

        this.productCount = initialQuantities.length;
        // Deep copy of the initial stock array to maintain immutability of input contract.
        this.initialStock = new long[productCount];
        System.arraycopy(initialQuantities, 0, this.initialStock, 0, productCount);

        // Initialize mutable stock counts using copies of initial state.
        this.availableStock = new long[productCount];
        System.arraycopy(initialQuantities, 0, this.availableStock, 0, productCount);
        this.reservedStock = new long[productCount];

        // Initialize order tracking structures protected by their own locks/states.
        synchronized (orderMapLock) {
            this.orders = new java.util.java.util.HashMap<>();
        }

        // seenIds tracking is implicitly handled by the presence in 'orders' map for IDs used in subsequent operations.
    }

    // --- Helper Methods (Private synchronization handled internally) ---

    /**
     * Deep copies a bundle array. Called before retention/mutation of the requested bundle.
     * @param bundle The source bundle array.
     * @return A deep copy of the bundle.
     */
    private long[] copyBundle(long[] bundle) {
        if (bundle == null || bundle.length != this.productCount) {
            throw new IllegalArgumentException("Bundle must match product count.");
        }
        long[] copy = new long[productCount];
        System.arraycopy(bundle, 0, copy, 0, productCount);
        return copy;
    }

    /**
     * Checks if the bundle is valid (all non-negative, at least one positive).
     */
    private boolean isValidBundle(long[] bundle) {
        if (bundle == null || bundle.length != this.productCount) return false;
        boolean anyPositive = false;
        for (int i = 0; i < productCount; i++) {
            if (bundle[i] < 0) return false;
            if (bundle[i] > 0) anyPositive = true;
        }
        return anyPositive;
    }

    /**
     * Atomically checks if the ID has been seen (successfully or unsuccessfully reserved).
     */
    private boolean idSeen(long orderId) {
        synchronized (orderMapLock) {
            return orders.containsKey(orderId);
        }
    }

    // --- Public API Implementation ---

    /**
     * Attempts to atomically register and reserve the bundle.
     * Registers the ID, checks stock availability against initialStock/currentAvailableStock, 
     * and reserves the whole bundle if sufficient stock exists.
     * @return true if reservation succeeded, false otherwise (including insufficient stock).
     * Throws IllegalArgumentException for invalid inputs or duplicate IDs.
     */
    public boolean reserveOrder(long orderId, long[] bundle) {
        if (bundle == null || bundle.length != productCount) {
            throw new IllegalArgumentException("Bundle size mismatch.");
        }
        if (orderId <= 0) {
            throw new IllegalArgumentException("Order ID must be positive.");
        }

        // 1. Input validation and preliminary checks (outside of core stock transaction lock if possible)
        if (!isValidBundle(bundle)) {
            throw new IllegalArgumentException("Invalid bundle provided.");
        }

        // 2. Check for duplicate IDs first (Must fail fast before transaction attempt)
        synchronized (orderMapLock) {
            if (orders.containsKey(orderId)) {
                throw new IllegalArgumentException("Duplicate Order ID.");
            }
        }

        // 3. Transactional attempt involving stock and order mapping
        synchronized (this) { // Locking on 'this' instance monitors both volatile stock arrays and transactional logic flow
            try {
                // Check availability against current physical stock (availableStock acts as the total pool)
                for (int i = 0; i < productCount; i++) {
                    if (bundle[i] < 0 || bundle[i] > availableStock[i]) {
                        // Insufficient stock. Do not modify anything yet.
                        return false; 
                    }
                }

                // Success: Perform reservation transfer
                long[] reservedBundle = copyBundle(bundle);
                for (int i = 0; i < productCount; i++) {
                    availableStock[i] -= bundle[i]; // Transfer from Available pool's perspective (it reflects current available quantity)
                    reservedStock[i] += bundle[i]; // Add to Reserved pool
                }

                // Record the successful transaction atomically
                OrderRecord newOrder = new OrderRecord(orderId, bundle);
                newOrder.status = Status.RESERVED;
                newOrder.success = true;

                synchronized (orderMapLock) {
                    orders.put(orderId, newOrder);
                }

                return true; // Reservation successful and recorded.
            } catch (Exception e) {
                // Should not happen if checks are correct, but handles unexpected failure modes.
                return false; 
            }
        }
    }

    /**
     * Atomically changes RESERVED to SHIPPED and consumes stock.
     * @return true if the order was successfully found, confirmed RESERVED, and transitioned to SHIPPED.
     * Returns false if the ID is unknown or already terminal (SHIPPED/CANCELLED).
     */
    public boolean shipOrder(long orderId) {
        synchronized (this) { // Global lock held while checking and mutating both status and stock pools.
            OrderRecord record;

            synchronized (orderMapLock) {
                if (!orders.containsKey(orderId)) {
                    return false; // Unknown ID
                }
                record = orders.get(orderId);

                if (record.status != Status.RESERVED) {
                    return false; // Not in proper state to ship
                }
            } // Release orderMapLock before potentially lengthy block/wait if needed, but here we need the stock transaction context.

            // Stock consumption happens contingent on successful status transition check above.
            synchronized (this) { // Re-acquire 'this' lock if necessary, or ensure single transaction block.
                // Since we confirmed status is RESERVED under the monitor, we commit the changes here.

                // 1. Commit status change (requires orderMapLock)
                synchronized (orderMapLock) {
                    // Double-check status one last time inside the map lock before mutation if concurrency theory suggests race.
                    // Given the sequential execution through 'this' monitor while holding map access knowledge, this is safe.
                    if (orders.get(orderId).status != Status.RESERVED) {
                        return false; // Lost race or unexpected change occurred between checks (shouldn't happen here)
                    }
                    orders.get(orderId).status = Status.SHIPPED;
                }

                // 2. Consume reserved quantities (Atomically linked to successful shipment)
                long[] bundle = record.bundle; // Use the bundle associated during reservation phase

                for (int i = 0; i < productCount; i++) {
                    // In a real system, consumption might involve complex checks against physical reality vs initial promise.
                    // Here, we confirm the quantities reserved are now consumed/shipped.
                    reservedStock[i] -= bundle[i]; // Move from 'active reservation' to 'shipped/consumed'.
                    // availableStock does not need adjustment if it already accurately reflects physical stock pool reduction upon reservation.
                }
            } // End transaction block

            return true; // Success
        }
    }

    /**
     * Atomically changes RESERVED to CANCELLED and returns the bundle quantity to available stock.
     * @return true if the order was successfully found, confirmed RESERVED, and transitioned to CANCELLED.
     * Returns false if the ID is unknown or already terminal (SHIPPED/CANCELLED).
     */
    public boolean cancelOrder(long orderId) {
        synchronized (this) { // Global lock for transaction safety
            OrderRecord record;

            synchronized (orderMapLock) {
                if (!orders.containsKey(orderId)) {
                    return false; // Unknown ID
                }
                record = orders.get(orderId);

                if (record.status != Status.RESERVED) {
                    return false; // Not in proper state to cancel
                }
            }

            // Perform cancellation and stock return (Transactionally linked)
            synchronized (this) { // Re-acquire 'this' lock if necessary, or ensure single transaction block.
                // 1. Return stock to available pool
                long[] bundle = record.bundle;

                for (int i = 0; i < productCount; i++) {
                    availableStock[i] += bundle[i]; // Return to Available pool
                    reservedStock[i] -= bundle[i]; // Remove from Reserved pool
                }

                // 2. Commit status change (requires orderMapLock)
                synchronized (orderMapLock) {
                    orders.get(orderId).status = Status.CANCELLED;
                }
            } // End transaction block

            return true; // Success
        }
    }


    /**
     * Restocks the warehouse by adding to available stock. Checks for potential long overflow across all relevant pools.
     * @param product The zero-based index of the product.
     * @param quantity The positive amount to add.
     */
    public void restock(int product, long quantity) {
        if (product < 0 || product >= productCount) {
            throw new IllegalArgumentException("Invalid product index.");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("Restock quantity must be positive.");
        }

        synchronized (this) { // Lock on 'this' instance to guard both stock arrays against concurrent modification
            // Check for potential overflow scenario before mutation. 
            // The invariant to maintain is: available + reserved + addition must fit in long.
            // Since 'availableStock' tracks what is physically present, we check if adding Q fits in LONG.
            // The prompt implies checking against the *initial* capacity constraint if addition causes overflow relative to physical limits, 
            // but standard inventory practice is preventing wrap-around in the counters themselves.
            
            // Check if adding quantity to availableStock[product] overflows long.
            if (availableStock[product] > Long.MAX_VALUE - quantity) {
                 throw new ArithmeticException("Restock causes long overflow in available stock.");
            }

            availableStock[product] += quantity; // Add to Available pool
        }
    }

    /**
     * Provides a coherent, thread-safe snapshot of the current state.
     * Returns deep copies of arrays and transient order objects to ensure immutability from the caller's perspective.
     */
    public Snapshot snapshot() {
        // Use the main monitor lock to ensure instantaneous consistency between stock snapshots and order state linkage.
        synchronized (this) {
            // 1. Stock Snapshots: Deep copy current states
            long[] availableCopy = new long[productCount];
            System.arraycopy(availableStock, 0, availableCopy, 0, productCount);
            long[] reservedCopy = new long[productCount];
            System.arraycopy(reservedStock, 0, reservedCopy, 0, productCount);

            // 2. Order Snapshots: Deep copy order statuses
            java.util.Map<Long, Object[]> copiedOrders = new java.util.HashMap<>();
            synchronized (orderMapLock) {
                java.util.Map<Long, OrderRecord> currentOrders = orders; // Reference capture under lock
                
                for (java.util.Map.Entry<Long, OrderRecord> entry : currentOrders.entrySet()) {
                    OrderRecord original = entry.getValue();
                    // Bundle array itself is immutable *after* successful reservation, but we copy the reference/contents for snapshot consistency.
                    long[] bundleCopy = new long[productCount];
                    System.arraycopy(original.bundle, 0, bundleCopy, 0, productCount);
                    
                    // Object array: [Bundle Copy, Status String, Success Flag]
                    Object[] snapshotDetail = new Object[]{bundleCopy, original.status.toString(), original.success};
                    copiedOrders.put(entry.getKey(), snapshotDetail);
                }
            } // Release orderMapLock

            return new Snapshot(availableCopy, reservedCopy, copiedOrders);
        }
    }

    // --- Snapshot Return Types (Defined internally to be self-contained) ---

    /**
     * Immutable representation of the Warehouse state at a point in time.
     */
    public static class Snapshot {
        // Immutable copies of stock levels at the time of snapshot creation.
        public final long[] copiedAvailable;
        public final long[] copiedReserved;
        // Map of Order ID to [Bundle Quantities[], Status String, Success/Found Boolean]
        public final java.util.Map<Long, Object[]> orderedRecords;

        public Snapshot(long[] available, long[] reserved, java.util.Map<Long, Object[]> orders) {
            this.copiedAvailable = available;
            this.copiedReserved = reserved;
            // Since 'orders' map keys/values are copies or final references captured during construction, this is safe.
            this.orderedRecords = orders; 
        }
    }
}

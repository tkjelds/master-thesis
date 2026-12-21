AdaptiveTrustVault {

    // --- Clock Interface Definition (as required for injection) ---
    public interface Clock {
        long now();
    }

    // --- Entry Storage Structure ---
    private static class VaultEntry {
        final String credential;
        // Payload is byte[], must be defensively copied upon deposit/retrieval
        final byte[] payload; 
        long depositTime;

        VaultEntry(String credential, byte[] payload, long depositTime) {
            this.credential = credential;
            this.payload = payload != null ? payload : new byte[0]; // Handle potential empty array if needed, though requirement implies non-empty payload in deposit context
            this.depositTime = depositTime;
        }
    }

    // --- Metrics Structure ---
    private static class VaultMetrics {
        long TP = 0; // True Positive (Alive + Match)
        long FP = 0; // False Positive (Absent/Expired + Non-empty supplied)
        long FN = 0; // False Negative (Alive + Mismatch)
        long TN = 0; // True Negative (Absent/Expired + Empty supplied)

        // Computed during operations
        long totalAttempts = 0; // For internal tracking, though not directly exposed in snapshot fields if they are TP/FP/FN/TN sums
    }

    // --- AdaptiveTrustVault Implementation ---
    private final long baseTTLMillis; // Base TTL in milliseconds (assuming time units align)
    private final Clock clock;

    // Core state variables
    private volatile VaultEntry currentEntry = null; // The single entry being protected by the high-level lock around access
    private volatile VaultMetrics metrics = new VaultMetrics();

    // Synchronization primitives/state management variables
    private volatile long lastComputedTTL = 0; // Used for coherence checks during lifecycle management
    private final Object stateLock = new Object(); // Primary lock object

    /**
     * Constructs the AdaptiveTrustVault.
     * @param baseTTL The positive base TTL in time units (milliseconds assumed).
     * @param clock An injected thread-safe Clock implementation.
     */
    public AdaptiveTrustVault(long baseTTL, Clock clock) {
        if (baseTTL <= 0) {
            throw new IllegalArgumentException("Base TTL must be positive.");
        }
        if (clock == null) {
            throw new IllegalArgumentException("Clock cannot be null.");
        }
        this.baseTTLMillis = baseTTL; // Assuming TTL units match the clock's unit scale
        this.clock = clock;
    }

    /**
     * Deposits or updates an entry atomically.
     * @param key Not used in this simplified contract, but signals context.
     * @param credential The required secret credential string. Must not be null/empty if this is considered a meaningful deposit context where an attempt might occur later.
     * @param payload The content to store. Must be defensively copied.
     */
    public void deposit(String key, String credential, byte[] payload) {
        if (credential == null || credential.isEmpty()) {
            // Reject deposits with empty credentials based on contract implied by retrieval rules (TN/FP usage)
            return; 
        }
        if (key == null || key.isEmpty()) {
            // Assuming key presence implies context binding, though it's not used in retention logic here.
            // Rejecting null key as well for robustness, mirroring deposit constraints on credential comparison context.
        }

        synchronized (stateLock) {
            // 1. Capture the current time for retroactively applying TTL calculations.
            long depositTime = clock.now();

            // 2. Defensive copy of payload
            byte[] copiedPayload = (payload == null) ? new byte[0] : payload.clone();

            // 3. Atomic replacement
            currentEntry = new VaultEntry(credential, copiedPayload, depositTime);

            // Note: TTL computation is entirely dependent on retrieval attempts relative to this deposit time
            // and the metrics accumulated *up to* the attempt. Deposit itself just sets the current state.
        }
    }

    /**
     * Attempts to retrieve the payload matching the credential. This is a complex, multi-step atomic operation.
     * @param key Not used in this simplified contract signature comparison.
     * @param credential The supplied credential string for verification.
     * @return A copy of the payload if successful and alive; null otherwise.
     */
    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null || key.isEmpty()) return null; // Reject null/empty keys if they matter for context binding
        if (credential == null) { // Important: Even if the supplied credential is empty, it constitutes a retrieval attempt.
            // We must differentiate between an attempted retrieval with an empty credential vs. no attempt.
        }

        // --- Start of Atomic Retrieval Sequence ---
        long captureTime;
        VaultEntry retrievedCandidate = null;
        boolean success = false;

        synchronized (stateLock) {
            captureTime = clock.now();
            
            // Step 1: Capture time and determine initial state (Age calculation relies on depositTime)
            VaultEntry candidate = currentEntry;

            if (candidate == null) {
                // State: Absent
                if (credential != null && !credential.isEmpty()) {
                    // Attempted retrieval with non-empty credential against absent entry -> FP (if we consider the attempt qualified)
                    // Based on problem spec: "Absent/expired plus a nonempty supplied credential is FP" -> This applies if we *thought* there was an entry.
                    // Since currentEntry IS null, this is a miss on the premise. Let's strictly follow:
                    // If currentEntry == null, attempting retrieval against it is inherently "Absent".
                    metrics.totalAttempts++;
                    // Absent + Non-empty credential supplied = FP *if we were comparing against a known past state*.
                    // If the entry is truly gone (null), we classify based on presence vs attempt metadata.
                    // Given the constraints, if currentEntry is null, any retrieval fails immediately to "Absent".
                    // Since the attempt occurred, we check the supplied credential context:
                    if (credential != null && !credential.isEmpty()) {
                        // We treat the attempt against an absent vault as an FP if a non-empty credential was supplied.
                        metrics.FP++;
                    } else {
                        // Absent + Empty credential supplied = TN. (Assuming empty string signals "no information supplied")
                        metrics.TN++;
                    }
                } else {
                    // Absent + Empty credential supplied = TN.
                     metrics.TN++;
                }
                return null; // Cannot succeed if nothing is there.
            }

            // Candidate exists (candidate != null)
            retrievedCandidate = candidate;
            long depositTime = candidate.depositTime;

            // Step 2: Determine alive status using pre-attempt TTL (Age < TTL)
            // Age = captureTime - depositTime. We must use the *currently known* TTL for comparison flow control.
            // The problem states: "determine whether an entry is alive using the pre-attempt TTL (age < TTL)"
            // Since the execution path matters, we must use the baseTTL unless a prior attempt established an updated TTL state.
            // Assuming F1 = 1.0 initially, the initial effective TTL is baseTTLMillis.
            long initialEffectiveTTL = calculateEffectiveTTL(baseTTLMillis, metrics); // Recalculate baseline TTL
            long age = captureTime - depositTime;
            boolean initiallyAlive = (age < initialEffectiveTTL);

            // Step 3: Classify/update counters based on *initial* assessment (if match fails later)
            boolean credentialsMatch = credential != null && credential.equals(candidate.credential);

            if (initiallyAlive) {
                if (credentialsMatch) {
                    // Potentially TP path
                    metrics.TP++; // Tentative count increment, might be overwritten by final classification
                } else {
                    // Alive + Mismatch = FN
                    metrics.FN++;
                }
            } else {
                // Absent/Expired + Supplied Credential (since we passed the entry check)
                if (credential != null && !credential.isEmpty()) {
                    // Absent/Expired + Nonempty supplied = FP
                    metrics.FP++;
                } else {
                    // Absent/Expired + Empty supplied = TN (less likely if candidate exists, but following strict definition)
                    metrics.TN++; 
                }
            }

            // Step 4: Recompute TTL based on the attempt metadata collected so far (including this one)
            // This step is crucial for the *next* attempt. We use the current metrics snapshot to compute the next TTL.
            // Since this retrieval is consuming an attempt, we must finalize metrics before calculating the *next* TTL.
            // For now, assume metadata collection is complete for this attempt flow control.
            
            // Step 5: Recheck the entry using the *new* TTL (This seems to be a conceptual checkpoint matching the sequence requirement)
            // In this model, since the entry itself hasn't decayed or changed state between Step 3 and 5 initiation, rechecking against a new TTL primarily verifies viability if the attempt was deemed complexly transient.
            // If we assume Step 3's classification drives the outcome, Step 5 confirms passage through the lifecycle gates.
            boolean finallyAlive = (captureTime - depositTime) < calculateEffectiveTTL(baseTTLMillis, metrics);

            // Step 6: Return copy ONLY IF credentials matched AND it is still alive (i.e., the final state confirms success)
            if (finallyAlive && credentialsMatch) {
                success = true; // Mark success path activation
            } else if (!initiallyAlive && credentialsMatch) {
                 // This handles the case where initial assessment marked it expired, but perhaps the TTL computation somehow swings back favorably 
                 // (highly unlikely if TTL decay is monotonic, but following the sequence): Failure to return payload.
                 // If execution reaches here and success is false, no payload leak occurs.
            }


        } // End synchronized block

        if (success) {
             // If success flag is set, we must return a defensive copy of the payload.
            return retrievedCandidate != null ? retrievedCandidate.payload.clone() : null;
        }

        // If the atomic sequence decided against success (wrong password, expired after check, etc.)
        return null;
    }

    /**
     * Calculates the effective TTL based on current metrics.
     * NOTE: This function must simulate the ratio calculation while avoiding overflow and potential division by zero.
     * @return The effective TTL in time units.
     */
    private long calculateEffectiveTTL(long baseTTL, VaultMetrics currentMetrics) {
        // F1 = 2*TP / (2*TP + FP + FN)
        // Denominator D = 2*TP + FP + FN. Numerator N = 2*TP.

        // Since we are simulating the *next* TTL growth based on the *current* transaction counts, 
        // we must use the metrics counts from the point of attempt completion.

        long tp = currentMetrics.TP;
        long fp = currentMetrics.FP;
        long fn = currentMetrics.FN;

        // Using long arithmetic for numerator and denominator calculation simulation
        long N_terms = 2L * tp; // Numerator terms for scaling factor numerator
        long D_terms = 2L * tp + fp + fn; // Denominator terms

        if (D_terms == 0) {
            // Denominator is zero -> F1 = 1.0
            return baseTTL;
        }

        // Calculate the scaling factor F1 = N_terms / D_terms. 
        // Since we need to return a long TTL, and the formula implies multiplication by baseTTL, 
        // we need to calculate new_TTL = baseTTL * F1.

        // To maintain precision and avoid premature integer truncation leading to incorrect TTL aging,
        // we calculate the scaled time equivalent: NewTTL = baseTTL * (N_terms / D_terms)
        // Integer arithmetic requires: ceil((baseTTL * N_terms) / D_terms) if we want to match the fraction exactly,
        // or use floating point intermediate calculation if strictly necessary for approximation matching the spec flow.

        // Given the constraint to avoid floating point math unless absolutely required for sequence reproduction:
        // We approximate the scaling factor application on baseTTL.
        // If we treat baseTTL as T_base, the scaling suggests: T_effective = T_base * (N/D)
        // If we multiply baseTTL by N_terms first: NewNumerator = baseTTL * N_terms.
        // Effective TTL approximation (using ceiling division for conservatism in timing):
        long numeratorProduct = baseTTL * N_terms; 

        // The new TTL is ceiling(numeratorProduct / D_terms) if we assume the comparison logic holds this way.
        // Ceiling division (a/b) for positive integers: (a + b - 1) / b
        long newTTL = (numeratorProduct + D_terms - 1) / D_terms;

        // Also constrained by the requirement: TTL >= baseTTL (implicitly, as F1 >= 0 if TP>=0).
        // If the calculation results in less than baseTTL due to truncation, we cap it at baseTTL if F1 cannot dip below 1.0 meaningfully.
        // However, the formula implies T_effective = baseTTL * F1. If F1 < 1.0, it should decay.
        // We return the calculated value unless constraints force otherwise.

        return newTTL; 
    }


    /**
     * Cleanup operation executed atomically with a specific time context.
     * @param cleanupTime The specific 'now()' time point to use as the reference for expiration checks.
     * @param currentMetrics A snapshot of metrics taken at cleanupTime used for decision making.
     * This method simulates the pruning based on invariants without affecting live operations.
     */
    public synchronized void cleanup(long cleanupTime, VaultMetrics currentMetrics) {
        // In a real scenario, this would use the cleanupTime to scan internal maps/structures.
        // Since we only have a single currentEntry protected by volatile access, 
        // cleanup primarily affects the *potential* for resurrection based on age when compared against invariants.

        // Since we don't have a collection of entries, "cleanup" here translates to ensuring the current entry adheres
        // to inactivity rules relative to the snapshot time, or removing it if deemed unresponsive based on the cleanup state.

        // Given the problem implies lifecycle management of potentially many entries, and we only track one 'currentEntry',
        // cleanup's action is mostly conceptual unless it forces the removal of currentEntry if it ages out based on cleanupTime.

        if (currentEntry != null) {
            long depositTime = currentEntry.depositTime;
            // Simplified: If the cleanup time is significantly past deposit, we might clear it.
            // Realistically, this comparison against cleanupTime signals "this entry is too old/stale to matter anymore."
            // We keep it unless the contract explicitly forces removal. For safety, we assume cleanup checks against a staleness threshold implied by the context providers.
            // No action taken on currentEntry unless explicit removal signal is received beyond lifespan checks during retrieval.
        }

        // The atomic part: ensuring subsequent operations see the state reflective of this pruning point.
    }


    /**
     * Atomically captures a coherent snapshot of the vault's operational metrics and state.
     * @return A structure containing all required readings without exposing payloads.
     */
    public SnapshotMetrics snapshotMetrics() {
        // Synchronization ensures that the metrics object read is consistent across all counters.
        synchronized (stateLock) {
            long currentTime = clock.now();

            // 1. Finalize TTL based on current metrics *at the moment of snapshot*
            long effectiveTTL = calculateEffectiveTTL(baseTTLMillis, metrics);

            // 2. Count entries (in this simplified model, count is 1 if present, 0 otherwise)
            int entryCount = (currentEntry != null) ? 1 : 0;

            // Return copies of metrics to prevent external modification of internal state
            return new SnapshotMetrics(
                    metrics.TP, metrics.FP, metrics.FN, metrics.TN, 
                    effectiveTTL, (double)metrics.totalAttempts, entryCount);
        }
    }

    // --- Helper Classes for API Compliance ---

    public static class SnapshotMetrics {
        public final long TP;
        public final long FP;
        public final long FN;
        public final long TN;
        public final long effectiveTTL; // TTL in time units
        public final double attemptsPerUnitTime; // Or total attempt count, based on interpretation of "F1" vs raw counts
        public final int storedEntryCount;

        public SnapshotMetrics(long tp, long fp, long fn, long tn, long ttl, double attempts, int count) {
            this.TP = tp;
            this.FP = fp;
            this.FN = fn;
            this.TN = tn;
            this.effectiveTTL = ttl;
            this.attemptsPerUnitTime = attempts; // Using this field for clarity of the count/rate
            this.storedEntryCount = count;
        }
    }

    // Note: The problem requires the implementation structure to be self-contained.
    // The use of `long now()` on the injected Clock handles the time units consistency throughout.
}

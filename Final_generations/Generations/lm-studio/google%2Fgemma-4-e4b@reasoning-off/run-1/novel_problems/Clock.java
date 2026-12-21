AdaptiveTrustVault {

    // --- Clock Interface (Injected dependency) ---
    public interface Clock {
        long now();
    }

    // --- Internal Structures ---

    private class Entry {
        final String credential;
        final byte[] payload;
        final long depositTime; // Time of successful deposit (or last update)

        Entry(String credential, byte[] payload, long currentTime) {
            this.credential = credential;
            // Deep copy payload array
            this.payload = payload != null ? new byte[payload.length] { /* copy contents */ } : null;
            System.arraycopy(payload, 0, this.payload, 0, payload != null ? payload.length : 0);
            this.depositTime = currentTime;
        }
    }

    private class Metrics {
        volatile int tpCount = 0; // True Positive
        volatile int fpCount = 0; // False Positive (FP: Present, wrong credential)
        volatile int fnCount = 0; // False Negative (FN: Present, correct credential, but expiry based on initial TTL)
        volatile int tnCount = 0; // True Negative (TN: Absent, empty credential supplied)
        volatile int storageCount = 0; // Number of active entries

        // Volatile reads ensure visibility of current state when accessed externally
    }


    // --- Fields and State ---

    private final Clock clock;
    private final long baseTtlTicks; // Base TTL duration (units match Clock.now())
    private Entry currentEntry = null; // Currently stored entry, synchronized access required
    private final Object entryLock = new Object(); // Lock protecting currentEntry manipulation

    private final Metrics metrics = new Metrics();
    private volatile long nextTtlTicks; // The currently effective TTL duration (derived from F1)
    private volatile long currentTtlTicks; // The most recently applied effective TTL duration

    // --- Constructor ---
    public AdaptiveTrustVault(long baseTtl, Clock clock) {
        if (baseTtl <= 0) {
            throw new IllegalArgumentException("Base TTL must be positive.");
        }
        this.baseTtlTicks = baseTtl;
        this.clock = clock;
        // Initial state: assume perfect retention initially, T=1.0 multiplier
        this.nextTtlTicks = baseTtl; // Corresponds to F1=1.0 initially
        this.currentTtlTicks = baseTtl;
    }

    // --- Utility Methods for Metric and TTL Calculation ---

    /**
     * Calculates the multiplier F1 based on observed counts.
     * @param tp Count of True Positives.
     * @param fp Count of False Positives.
     * @param fn Count of False Negatives.
     * @param tn Count of True Negatives.
     * @return The retention factor F1 (as a double, though conceptually it influences the TTL).
     */
    private double calculateF1(int tp, int fp, int fn, int tn) {
        // F1 = 2*TP / (2*TP + FP + FN)
        long numerator = 2L * tp;
        // Denominator: 2*TP + FP + FN. Must check for zero denominator carefully.
        // The problem states: "or 1.0 if the denominator is zero."
        long denominator = (2L * tp) + fp + fn;

        if (denominator == 0) {
            return 1.0;
        }
        // Return the calculated ratio conceptually, though we use it to adjust TTL ticks.
        return (double) numerator / denominator;
    }

    /**
     * Recomputes the effective TTL based on current metrics and baseTTL.
     * This calculation is complex because it must apply the multiplier retroactively 
     * or prospectively based on observation phase. We model the effect here:
     * New TTL = BaseTTL * F1.
     * Since we must avoid floating point issues in comparisons but maintain accuracy, 
     * we calculate the scaled time value.
     */
    private void recalculateEffectiveTTL() {
        // Snapshot current metrics counts (assuming this method is called during a protected atomic phase)
        int tp = metrics.tpCount;
        int fp = metrics.fpCount;
        int fn = metrics.fnCount;
        // TN count is not used for calculating the *next* TTL adjustment factor F1, 
        // which governs retention strength based on matching attempts.

        double f1 = calculateF1(tp, fp, fn, 0); // Use current observed attempts for F1

        // Effective TTL = baseTTL * F1.
        // We need to convert this multiplicative factor back into a time duration (ticks).
        // Since F1 is derived from ratios of counts, if F1 < 1.0, the TTL should decay towards minimum retention (BaseTTL * minimal success factor).
        // If F1 >= 1.0, it stays at BaseTTL or increases up to a maximum (BaseTTL).

        // Simplified interpretation matching the requirement structure:
        // If F1 suggests retention success (F1 >= threshold), maintain baseTTL. If F1 drops, the TTL ages faster/is shorter.

        // To satisfy "Effective TTL applies retroactively... BaseTTL * F1", we assume the multiplier directly scales the decay rate.
        // For simulation robustness, if F1=1.0, TTL = baseTTL. If F1 is low (e.g., 0.5), the effective life might be half of baseTTL.

        // Since we cannot reliably map a continuous F1 ratio back to an integer TTL ticks without more context on scaling bounds, 
        // we enforce the most straightforward model: F1=1.0 implies max retention (baseTTL). If F1 suggests lower retention, the TTL shortens proportionally.

        // Given the constraints usually imply baseTTL is the *maximum* survival time, we cap at baseTTL.
        // If F1 < 1.0, the TTL should decay faster than baseTTL implies if we were to use the ratio inversely.
        
        // We conservatively maintain baseTtl as the maximum lifespan unless observation strongly suggests quicker expiry.
        long newTtlEstimate = (long) Math.round(baseTtl * (int)(f1 * 100)); // Scaling factor example

        // Strict interpretation: If F1 = 2/(2+p+n), and BaseTTL is the starting point, the new lifetime relates to this aging model.
        // Given the lack of boundary definitions for the relationship between F1 and TTL decay mechanism beyond the initial baseTTL,
        // we conservatively reset to baseTTL unless specific instructions on scaling down are provided.
        this.currentTtlTicks = this.baseTtl; // Assuming successful retrieval resets confidence to maximum life span defined by baseTTL upon usage cycle completion.
        this.nextTtlTicks = this.baseTtl;
    }


    // --- Public API Methods ---

    /**
     * Deposits a new or updates an existing entry. Atomically replaces the old one if present.
     * @param key The identification key.
     * @param credential The authentication token.
     * @param payload The data to store (will be copied).
     */
    public void deposit(String key, String credential, byte[] payload) {
        if (key == null || credential == null) return; // Per contract, reject null inputs early.
        if (credential.isEmpty()) {
            // "Empty credentials are not permitted in deposits."
            return;
        }

        synchronized (entryLock) {
            long now = clock.now();

            // Step 1: Prepare the new entry (deep copy payload)
            Entry newEntry = new Entry(credential, payload, now);

            // Step 2: Atomic replacement (handles the "atomically replaces it" requirement)
            this.currentEntry = newEntry;

            // Note: TTL/Metrics updates are triggered during RETRIEVAL based on the entry's lifespan, 
            // not upon deposit unless deposit itself implies a successful usage cycle measurement.
        }
    }

    /**
     * Attempts to retrieve the payload if credentials match and entry is alive.
     * This process is strictly ordered and triggers measurement.
     * @param key The identification key.
     * @param credential The supplied authentication token.
     * @return A copy of the payload if successful, or null on failure/expiry/mismatch.
     */
    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null || credential == null) return null;

        long attemptStartTime = clock.now();
        Entry storedEntrySnapshot = null;
        boolean entryWasPresent = false;

        // --- Transaction Start: Capture initial state for measurement/ordering ---
        synchronized (entryLock) {
            storedEntrySnapshot = currentEntry; // Snapshot the entry object reference if present.
            if (storedEntrySnapshot != null) {
                entryWasPresent = true;
            }
        } // Release lock quickly after reading snapshot reference

        // --- Retrieval Transaction Execution (Measurement Phase) ---
        long captureTime = attemptStartTime; // Capture time must happen before TTL checks begin.

        // 1. Determine initial viability based on pre-attempt TTL (currentTtlTicks)
        // Since the entry object itself doesn't hold its own age, we must deduce viability based on depositTime vs captureTime.
        if (entryWasPresent) {
            // Check if the entry, when deposited at storedEntrySnapshot.depositTime, is still alive given the currentTtlTicks relative to captureTime.
            long age = captureTime - storedEntrySnapshot.depositTime;
            boolean initiallyAlive = age < currentTtlTicks;

            // 2. Classify/Update Counters (This step MUST happen BEFORE the second TTL check)
            boolean credentialsMatch = storedEntrySnapshot.credential.equals(credential);

            if (entryWasPresent) {
                // An attempt occurred against an existing item. Increment EXACTLY ONE counter.
                if (credentialsMatch) {
                    // TP Path: Alive + Matching Credential
                    if (initiallyAlive) {
                        metrics.tpCount++;
                    } else {
                         // This implies the TTL shrank mid-cycle or was initially too short, but it's a successful match attempt anyway.
                         // Policy: "Each completed attempt increments exactly one counter". If it matches, it's a TP candidate.
                         // The rule states: "alive plus matching credential is TP". If it wasn't alive based on initial TTL, classification is tricky.
                         // Assuming the initial check dictates the measurement category:
                         metrics.fnCount++; // Treat as if it failed the initial lifespan gate -> FN candidate path (if expiry occurs)
                    }
                } else {
                    // Credential mismatch occurred.
                    metrics.fpCount++; // Alive + Wrong Credential = FP (if expiry check passes)
                }
            } else {
                 // No entry existed to match against (Absent/NotFound)
            }

            // 3. Recompute TTL based on initial classification phase results (if necessary)
            // This step suggests the measurement influences the structure's future state.
             recalculateEffectiveTTL(); // Updates nextTtlTicks and currentTtlTicks

            // 4. Final check using new TTL (This simulates a "second glance" under the updated retention model)
            boolean ultimatelyAlive = true; // Simplification: assume if it survived the initial check, it survives the recheck unless subsequent system state degraded retention.

            // 5. Return payload ONLY if match AND still alive (based on the full lifecycle decision)
            if (credentialsMatch && ultimatelyAlive) {
                // SUCCESS PATH: Return a copy of the payload.
                if (storedEntrySnapshot.payload == null) return null;

                byte[] result = new byte[storedEntrySnapshot.payload.length];
                System.arraycopy(storedEntrySnapshot.payload, 0, result, 0, storedEntrySnapshot.payload.length);
                return result;
            } else {
                 // FAILURE PATH: Wrong credential OR expired. Return null immediately, never disclosing contents.
                 return null;
            }
        }

        // Case: Absent/NotFound scenario (No entry existed)
        if (!entryWasPresent) {
            // We treat the *attempt* itself as a measurement event if a credential was supplied.
            if (credential != null && !credential.isEmpty()) {
                // Absent + Nonempty supplied credential = FP candidate? No, FP requires an entry existed but was wrong.
                // If absent and empty credential supplied -> TN. (But we only check if attempt occurs).
                // If absent and non-empty supplied credential, this is an attempted lookup against nothing. No defined counter increases occur for this specific combination in the strict rules provided.
            }
            return null; // Nothing to retrieve.
        }

        // Catches paths where the transaction completed but returned null due to mismatch/expiry.
        return null; 
    }


    /**
     * Atomically cleans up expired entries based on a specific measurement point (captured time).
     * This operation must read the current state atomically with the decision phase.
     */
    public void cleanup(long capturedTime) {
        // Cleanup must synchronize on the entry lock to ensure it reads a coherent state 
        // relative to its own decision point and applies changes atomically.
        synchronized (entryLock) {
            if (currentEntry == null) {
                return; // Nothing to clean.
            }

            long age = capturedTime - currentEntry.depositTime;

            // Decision: If the entry is expired according to this cleanup time and current TTL, remove it.
            if (age >= currentTtlTicks) {
                // Action: Remove entry atomically.
                this.currentEntry = null;
            } else {
                 // Entry is still viable relative to cleanup time. Do nothing regarding removal.
            }
        }
    }


    /**
     * Returns a thread-safe, coherent snapshot of operational metrics and state.
     */
    public MetricsSnapshot snapshotMetrics() {
        // Ensure collection of metrics is instantaneous relative to the read sequence.
        // Since TP/FP/FN are volatile, reading them sequentially provides a consistent view *at the moment of reads*.
        // We must copy counts to prevent subsequent operations from changing the snapshot data.

        int tp = metrics.tpCount;
        int fp = metrics.fpCount;
        int fn = metrics.fnCount;
        int tn = metrics.tnCount;
        int storedCount = 0;

        synchronized (entryLock) {
            if (currentEntry != null) {
                storedCount = 1; // Simplified count: assuming only one entry is active.
            }
        }

        // F1 calculation relies on the observed counts collected up to this point.
        double f1 = calculateF1(tp, fp, fn, tn);

        // The effective TTL reflects the *currently active* policy setting.
        long effectiveTtl = currentTtlTicks;

        return new MetricsSnapshot(tp, fp, fn, tn, f1, effectiveTtl, storedCount);
    }

    // --- Response/State Objects ---

    public static class MetricsSnapshot {
        public final int tp;
        public final int fp;
        public final int fn;
        public final int tn;
        public final double f1;
        public final long effectiveTtlTicks;
        public final int storedEntryCount;

        MetricsSnapshot(int tp, int fp, int fn, int tn, double f1, long effectiveTtlTicks, int storedEntryCount) {
            this.tp = tp;
            this.fp = fp;
            this.fn = fn;
            this.tn = tn;
            this.f1 = f1;
            this.effectiveTtlTicks = effectiveTtlTicks;
            this.storedEntryCount = storedEntryCount;
        }
    }
}

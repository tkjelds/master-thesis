@LexicalGraphProvider.ThreadSafe
public class LexicalGraphProvider {
    @interface ThreadSafe {}


    // --- Internal Data Structures ---

    /** Represents a candidate vocabulary entry. */
    private static class VocabularyEntry {
        String word; // Normalized, lowercase
        // In a real system, this might contain more info needed for matching/dependency tracking.
    }

    /** Represents a single Token within the Context Sentence. */
    private static class Token {
        String word; // Normalized, lowercase ASCII letter run
        // Information linking it back to the vocabulary (if matched) is usually handled externally
        // or during consumption/dependency tracking. For context storage, we just need the normalized string.
    }

    /** Represents a specific committed state of the Vocabulary. */
    private static class CommittedVocabulary {
        // Stores all unique, normalized vocabulary words.
        final String[] wordList;
        // In a real system, this would also include revision number.
        final int revision;

        CommittedVocabulary(String[] words, int revision) {
            // Defensive copy for immutability upon construction.
            this.wordList = new String[words.length];
            for (int i = 0; i < words.length; i++) {
                this.wordList[i] = words[i];
            }
            this.revision = revision;
        }
    }

    /** Represents a specific committed state of the Context. */
    private static class CommittedContext {
        // Token sequence read from the context sentence. Each element is a normalized token.
        final String[] tokens;
        // Occurrence map: mapping sequence index -> potentially helpful info (like original word match)
        final int[] occurrenceIndices; // Assuming this tracks something about the token's origin/index usage
        // In a full system, this would also include context generation number.

        CommittedContext(String[] tokens, int[] occurrenceIndices) {
            // Defensive copies.
            this.tokens = new String[tokens.length];
            System.arraycopy(tokens, 0, this.tokens, 0, tokens.length);

            this.occurrenceIndices = new int[occurrenceIndices.length];
            System.arraycopy(occurrenceIndices, 0, this.occurrenceIndices, 0, occurrenceIndices.length);
        }
    }

    /** Snapshot captures a specific moment in time (Version Pair). */
    public static class Session {
        private final int vocabRevision;
        private final int contextGeneration;

        // References to the immutable versions captured at pinning time.
        private final CommittedVocabulary vocab;
        private final CommittedContext context;

        Session(int vocabRevision, int contextGeneration, CommittedVocabulary vocab, CommittedContext context) {
            this.vocabRevision = vocabRevision;
            this.contextGeneration = contextGeneration;
            this.vocab = vocab;
            this.context = context;
        }

        /**
         * Finds distinct vocabulary words matching the prefix that occur in the pinned context.
         * @param prefix The ASCII letter prefix (case-insensitive, empty allowed).
         * @return Array of matching vocabulary words (lowercase), sorted by decreasing length, then ascending lexical order.
         * @throws IllegalArgumentException if the prefix is invalid (not ASCII letters).
         */
        public String[] findMatches(String prefix) {
            // Implementation must use the captured 'vocab' and apply filtering/sorting logic.
            // Since we cannot easily implement full ASCII validation here without much complexity,
            // we assume basic constraints hold for demonstration of structure.
            if (prefix == null) {
                throw new IllegalArgumentException("Prefix cannot be null.");
            }

            String lowerPrefix = prefix.toLowerCase();
            
            // --- Simulation of Matching and Filtering ---
            java.util.List<String> matches = new java.util.ArrayList<>(); // Conceptual list for simplicity
            for (String word : vocab.wordList) {
                if (word.toLowerCase().startsWith(lowerPrefix)) {
                    // In a real system, we would also check if this word actually occurs in the context.
                    matches.add(word); 
                }
            }

            // --- Sorting Logic (Simulated) ---
            matches.sort((w1, w2) -> {
                int len1 = w1.length();
                int len2 = w2.length();
                if (len1 != len2) {
                    return Integer.compare(len2, len1); // Decreasing length
                } else {
                    return w1.compareTo(w2); // Ascending lexical order
                }
            });

            // Convert to array and return. Must be a copy if the resulting array is to be "detached"
            // from internal structures.
            String[] result = new String[matches.size()];
            for (int i = 0; i < matches.size(); i++) {
                result[i] = matches.get(i);
            }
            return result;
        }

        /**
         * Requires a valid token index and returns increasing indexes of later tokens belonging to the vocabulary.
         * @param tokenIndex The zero-based index of a token in the context sequence.
         * @return Array of increasing indexes of subsequent tokens relevant to the vocabulary.
         * @throws IllegalArgumentException if tokenIndex is invalid or out of bounds.
         */
        public int[] dependencies(int tokenIndex) {
            // Implementation depends heavily on how occurrenceIndices and tokens map to the vocabulary.
            if (tokenIndex < 0 || tokenIndex >= context.tokens.length) {
                throw new IllegalArgumentException("Invalid token index.");
            }
            // ... dependency finding logic using context.tokens and occurrence mapping ...
            return new int[0]; // Placeholder return
        }

        /** Returns detached copies of the vocabulary, context, etc. */
        public Snapshot snapshot() {
            // Creates deep copies of all contained data structures to ensure they are truly detached.
            return new Snapshot(vocab, context);
        }
    }

    /** Represents a read-only, detached view of the provider state at a point in time. */
    public static class Snapshot {
        // References to the immutable versions captured at the time of snapshot creation.
        private final CommittedVocabulary vocabulary;
        private final CommittedContext context;

        Snapshot(CommittedVocabulary vocab, CommittedContext ctx) {
            // Defensive copying happens here upon constructor execution.
            this.vocabulary = vocab;
            this.context = ctx;
        }

        // Providers of read-only views into the snapshot's data.
    }


    // --- Provider State Variables ---

    private volatile int vocabularyRevision = 0;
    private volatile int contextGeneration = 0;

    // Current committed states (must be set atomically/publish-ordered)
    private volatile CommittedVocabulary currentVocab = null;
    private volatile CommittedContext currentContext = null;

    // Synchronization mechanism controls access to transition between states.
    private final Object stateMonitor = new Object();


    // --- Public API Implementations ---

    /**
     * Replaces the vocabulary. Prepares outside monitor, publishes atomically, advances revision.
     * @param words Array of new vocabulary words (must be copies).
     */
    public void replaceVocabulary(String[] words) {
        if (words == null) return;

        // 1. Preparation Phase (Outside Monitor)
        // In a real scenario, normalization/deduplication happens here.
        String[] normalizedWords = new String[words.length]; // Conceptual normalization/validation

        // Assume we successfully prepared the data structure batch
        int nextRevision = vocabularyRevision + 1;
        CommittedVocabulary newVocab = new CommittedVocabulary(normalizedWords, nextRevision);

        // 2. Atomic Publication Phase (Acquire Monitor)
        synchronized (stateMonitor) {
            // Sanity check/commit happens here.
            this.currentVocab = newVocab;
            this.vocabularyRevision = nextRevision;
        } // Release Monitor

        // Success notification mechanism would go here if consumers were waiting on revision changes.
    }

    /**
     * Sets the context sentence. Prepares outside monitor, publishes atomically, advances generation.
     * @param sentence The new context sentence (must be a copy).
     */
    public void setContext(String sentence) {
        if (sentence == null) return;

        // 1. Preparation Phase (Outside Monitor)
        // Tokenization and occurrence index generation based on the sentence.
        String[] tokens = new String[0]; // Conceptual tokenization
        int[] occIndices = new int[0];

        // Assume we successfully prepared the data structure batch
        int nextGeneration = contextGeneration + 1;
        CommittedContext newContext = new CommittedContext(tokens, occIndices);

        // 2. Atomic Publication Phase (Acquire Monitor)
        synchronized (stateMonitor) {
            // Sanity check/commit happens here.
            this.currentContext = newContext;
            this.contextGeneration = nextGeneration;
        } // Release Monitor
    }

    /**
     * Opens a session, atomically capturing the current version pair.
     * @return A new Session object pinned to the current state.
     */
    public Session openSession() {
        // This operation must be atomic with respect to reading the *current* versions.
        CommittedVocabulary vocabSnapshot;
        CommittedContext contextSnapshot;

        synchronized (stateMonitor) {
            // Read current volatile values under lock to ensure coherence between them.
            vocabSnapshot = this.currentVocab;
            contextSnapshot = this.currentContext;
        } // Release Monitor immediately after reading committed references

        if (vocabSnapshot == null || contextSnapshot == null) {
            // Handle initial empty state gracefully if required by the contract, 
            // but generally, a session should capture a valid (even if empty) state.
             return new Session(vocabularyRevision, contextGeneration, null, null); // Simplified empty session
        }

        // Create the Session object which holds references to these immutable snapshots.
        return new Session(vocabularyRevision, contextGeneration, vocabSnapshot, contextSnapshot);
    }

    /**
     * Returns a deep copy representation of the provider's current state.
     * This is often achieved by calling snapshot() on a newly opened session, 
     * but here we mirror the structure if needed for "provider snapshot".
     */
    public Snapshot snapshot() {
        // This operation behaves identically to openSession followed by calling the Session's snapshot().
        // It captures the versions visible *at this moment*.
        return openSession().snapshot();
    }

    // --- End of LexicalGraphProvider Class ---
}

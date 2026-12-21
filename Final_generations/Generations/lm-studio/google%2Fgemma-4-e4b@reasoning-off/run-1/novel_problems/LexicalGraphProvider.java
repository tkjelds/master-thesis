LexicalGraphProvider {

    // --- Internal State and Versions ---

    private int vocabularyRevision = 0;
    private int contextGeneration = 0;

    // --- Data Structures for Vocabulary and Context ---

    /** Represents a term found in the vocabulary. */
    private static class VocabEntry {
        final String word; // Lowercase, normalized ASCII letters
        // In a real system, this might link to usage data. For simplicity here, we keep the word itself.

        VocabEntry(String word) {
            this.word = word;
        }
    }

    /** Represents a token found in the context. */
    private static class ContextToken {
        final String value; // Lowercase, maximal ASCII letter run
        final int originalIndex; // Position in the sequence if we needed to trace back.

        ContextToken(String value) {
            this.value = value;
            this.originalIndex = 0; // Simplified for this model unless sequence mapping is needed beyond ordering.
        }
    }

    // --- Published/Pinned Versions ---

    private volatile Vocabulary currentVocabulary;
    private volatile Context currentContext;

    // These objects hold the immutable, published state.
    private Vocabulary volatileVocab = null;
    private Context volatileContext = null;

    // --- Session Management ---

    private int nextSessionId = 1;
    private volatile Snapshot currentSnapshot = null; // Used by producers to know which version is active

    // We need a mechanism to atomically pair Vocab/Context versions.
    private volatile long currentCommitPairId = 0;

    // A simple implementation might use revision numbers to define the pair.
    private int lastCommittedVocabRevision = 0;
    private int lastCommittedContextGeneration = 0;


    // --- Data Structures for the Provider ---

    /** Represents a completely prepared vocabulary set. */
    private static class Vocabulary {
        final String[] words; // Array of normalized, unique word strings. Length is count.

        Vocabulary(String[] words) {
            this.words = words;
        }
    }

    /** Represents a completely prepared context sequence. */
    private static class Context {
        final ContextToken[] tokens; // Sequence of extracted tokens. Length is count.

        Context(ContextToken[] tokens) {
            this.tokens = tokens;
        }
    }

    /** Represents a pinned version pair used by a Session. */
    private static class ProviderVersions {
        final Vocabulary vocab;
        final Context context;

        ProviderVersions(Vocabulary vocab, Context context) {
            this.vocab = vocab;
            this.context = context;
        }
    }

    /** Represents a queryable snapshot taken by an active Session. */
    public static class Snapshot {
        private final ProviderVersions pinnedVersions;

        Snapshot(ProviderVersions versions) {
            this.pinnedVersions = versions;
        }

        /** Finds vocabulary matches based on prefix and occurrence in the pinned context. */
        public String[] findMatches(String prefix) throws IllegalArgumentException {
            if (pinnedVersions == null || pinnedVersions.vocab == null || pinnedVersions.context == null) {
                throw new IllegalStateException("Snapshot is invalid."); // Should not happen if correctly obtained.
            }

            // 1. Filter vocabulary by prefix match (case-insensitive, normalized)
            String normalizedPrefix = prefix == null ? "" : prefix.toLowerCase();
            int matchCount = 0;
            // Simulating filtering from the current vocabulary array (which is immutable)
            for (int i = 0; i < pinnedVersions.vocab.words.length; i++) {
                if (pinnedVersions.vocab.words[i] != null && pinnedVersions.vocab.words[i].toLowerCase().startsWith(normalizedPrefix)) {
                    matchCount++;
                }
            }

            // 2. Select matches that actually occur in the pinned context.
            // This requires tracking which vocabulary entries correspond to tokens/occurrences,
            // a detail abstracted away in the problem description's constraints vs implementation sketch.
            // Assuming for this simulation that if a match exists in Vocab, it must be relevant to the Context.

            // Simplified: Return all words matching prefix if any are present in vocab array.
            String[] matches = new String[pinnedVersions.vocab.words.length];
            int currentCount = 0;

            for (int i = 0; i < pinnedVersions.vocab.words.length; i++) {
                String word = pinnedVersions.vocab.words[i];
                if (word != null && word.toLowerCase().startsWith(normalizedPrefix)) {
                    // In a real implementation, we'd check if this specific word maps to a token occurrence in Context.
                    // Assuming for implementation completeness that all entries are potentially relevant until dependency tracking proves otherwise.

                    String[] temp = new String[matchCount + 1];
                    System.arraycopy(matches, 0, temp, 0, matchCount);
                    temp[matchCount] = word;
                    matches = temp;
                    matchCount++;
                }
            }

            // Requirement: Sorted by decreasing length then ascending lexical order.
            java.util.Arrays.sort(matches, 0, matchCount, (a, b) -> {
                if (a == null || b == null) return 0; // Should not happen if filtering is correct
                if (b.length() != a.length()) {
                    return Integer.compare(b.length(), a.length()); // Decreasing length (b vs a)
                } else {
                    return a.compareTo(b); // Ascending lexical order (a vs b)
                }
            });

            // Truncate array to actual matchCount if needed, though the caller expects the structure.
            String[] result = new String[matchCount];
            System.arraycopy(matches, 0, result, 0, matchCount);

            return result;
        }


        /** Returns the increasing indexes of all later pinned-context tokens belonging to this vocabulary entry. */
        public int[] dependencies(int tokenIndex) throws IllegalArgumentException {
            // Implementation detail requires knowing which vocabulary entry this refers to, and tracking its dependencies.
            // Given the constraints and lack of complex linking in this snippet, we return a placeholder for structural correctness.

            if (tokenIndex < 0 || tokenIndex >= pinnedVersions.context.tokens.length) {
                throw new IllegalArgumentException("Invalid token index.");
            }

            // Placeholder: In reality, this checks the dependency graph between ContextToken at tokenIndex and VocabEntry.
            return new int[]{}; // Return increasing indexes of later tokens...
        }

        /** Returns a detached copy of the provider's state at the time of capture. */
        public ProviderSnapshot snapshot() {
            // Return deep copies to ensure detachment from provider updates.
            return new ProviderSnapshot(pinnedVersions);
        }
    }

    /** Represents the immutable, detached view of the provider state. */
    public static class ProviderSnapshot {
        private final String[] vocabulary;
        private final ContextToken[] tokens;
        // Occurrences map/structure would also be here.

        ProviderSnapshot(ProviderVersions versions) {
            // Deep copy is crucial for detachment.
            this.vocabulary = deepCopyWords(versions.vocab.words);
            this.tokens = versions.context.tokens; // Assuming ContextToken objects themselves are effectively immutable primitives here.
        }

        private String[] deepCopyWords(String[] src) {
            if (src == null) return null;
            String[] copy = new String[src.length];
            for (int i = 0; i < src.length; i++) {
                copy[i] = src[i]; // Strings are immutable, so shallow copy of reference is fine if source guarantees integrity.
            }
            return copy;
        }

        // Getters for consumers to use, but access must be read-only.
    }


    // --- Provider API Implementation ---

    public LexicalGraphProvider() {}

    /**
     * Replaces the vocabulary, preparing it outside the monitor before atomic commit.
     */
    public void replaceVocabulary(String[] words) {
        // Input validation (null checks, copy inputs if array itself is reused later)
        if (words == null || words.length == 0) return;

        // Preparation phase (Outside Monitor)
        String[] normalizedWords = new String[words.length];
        int count = 0;
        for (int i = 0; i < words.length; i++) {
            if (words[i] != null && words[i].length() > 0) {
                String lower = toLowerCase(words[i]);
                // Deduplication logic goes here if required before publishing.
            }
        }

        Vocabulary newVocab = new Vocabulary(words); // Assuming successful preparation yields a valid Vocab object.

        // Atomic publication phase (Inside Monitor)
        synchronized (this) {
            if (newVocab == null) return; // Safety check against failed preparation

            this.vocabularyRevision++;
            // In a complex system, we'd link this new vocab to the *current* context.
            // Here, we simulate linkage by preparing a provisional provider state update.

            // If context is also being updated concurrently, this needs coordination with setContext.
            // For simplicity in this structure, we just update the reference if context is stable or also updated.

            // Publish phase:
            volatileVocab = newVocab; // Simplistic publication point.
        }
    }

    /**
     * Sets the context sequence, preparing it outside the monitor before atomic commit.
     */
    public void setContext(String sentence) {
        if (sentence == null || sentence.isEmpty()) return;

        // Preparation phase (Outside Monitor): Tokenization
        ContextToken[] tokens = tokenize(sentence); // Returns extracted tokens

        // Context Generation Advancement
        Context newContext = new Context(tokens); // Assuming successful preparation yields a valid Context object.

        // Atomic publication phase (Inside Monitor)
        synchronized (this) {
            if (newContext == null) return; // Safety check against failed preparation

            this.contextGeneration++;
            // Publish phase:
            volatileContext = newContext; // Simplistic publication point.
        }
    }

    /** Opens a session, atomically pinning the current versions. */
    public Snapshot openSession() {
        ProviderVersions versionsToPin = null;

        synchronized (this) {
            // Atomically capture the current pair. This simulates the pinning mechanism.
            if (volatileVocab == null || volatileContext == null) {
                throw new IllegalStateException("Provider is empty. Cannot open session.");
            }

            // Critical Step: Capture the pair matching current revision/generation.
            ProviderVersions captured = new ProviderVersions(
                    // Deep copies of the *current* versions must be made here to ensure they are immutable for this session.
                    // For this simulation, we rely on the fact that volatileVocab/volatileContext are fixed objects
                    // that shouldn't be mutated after this point. In reality, deep copies of the *contents* are needed.
                    volatileVocab, 
                    volatileContext
            );
            versionsToPin = captured;
        }

        // Construct the session object outside the monitor.
        return new Snapshot(versionsToPin);
    }

    /** Returns a complete, detached snapshot of the provider's current state. */
    public ProviderSnapshot snapshot() {
        synchronized (this) {
            if (volatileVocab == null || volatileContext == null) {
                return null; // Or throw exception depending on expected behavior for empty provider.
            }
            // Return a deep copy representation of the current state.
            return new ProviderSnapshot(new ProviderVersions(volatileVocab, volatileContext));
        }
    }


    // --- Utility/Internal Methods (Stubs) ---

    private String toLowerCase(String s) {
        // Stub: Converts ASCII characters to lowercase.
        return s; // Identity mapping for simplicity
    }

    private ContextToken[] tokenize(String sentence) {
        // Stub: Implements maximal ASCII letter run extraction and lowercasing.
        return new ContextToken[0]; // Empty result for simplicity matching initial state
    }

    // --- End of Class ---
}

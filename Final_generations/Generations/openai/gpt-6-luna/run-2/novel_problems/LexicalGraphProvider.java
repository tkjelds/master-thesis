@LexicalGraphProvider.ThreadSafe
public final class LexicalGraphProvider {
    @interface ThreadSafe {}

    private final Object stateMonitor = new Object();

    private String[] vocabulary = new String[0];
    private ContextData context = ContextData.empty();
    private long vocabularyRevision = 0L;
    private long contextGeneration = 0L;

    public LexicalGraphProvider() {
    }

    public void replaceVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("Vocabulary must not be null");
        }

        String[] inputCopy = (String[]) words.clone();
        String[] preparedVocabulary = prepareVocabulary(inputCopy);

        synchronized (stateMonitor) {
            if (vocabularyRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("Vocabulary revision overflow");
            }
            vocabulary = preparedVocabulary;
            vocabularyRevision++;
        }
    }

    public void setContext(String sentence) {
        if (sentence == null) {
            throw new IllegalArgumentException("Context must not be null");
        }

        ContextData preparedContext = prepareContext(sentence);

        synchronized (stateMonitor) {
            if (contextGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("Context generation overflow");
            }
            context = preparedContext;
            contextGeneration++;
        }
    }

    public Session openSession() {
        String[] capturedVocabulary;
        ContextData capturedContext;
        long capturedVocabularyRevision;
        long capturedContextGeneration;

        synchronized (stateMonitor) {
            capturedVocabulary = vocabulary;
            capturedContext = context;
            capturedVocabularyRevision = vocabularyRevision;
            capturedContextGeneration = contextGeneration;
        }

        return new Session(
                capturedVocabulary,
                capturedContext,
                capturedVocabularyRevision,
                capturedContextGeneration);
    }

    public Snapshot snapshot() {
        String[] capturedVocabulary;
        ContextData capturedContext;
        long capturedVocabularyRevision;
        long capturedContextGeneration;

        synchronized (stateMonitor) {
            capturedVocabulary = vocabulary;
            capturedContext = context;
            capturedVocabularyRevision = vocabularyRevision;
            capturedContextGeneration = contextGeneration;
        }

        return makeSnapshot(
                capturedVocabulary,
                capturedContext,
                capturedVocabularyRevision,
                capturedContextGeneration);
    }

    public static final class Session {
        private final String[] vocabulary;
        private final ContextData context;
        private final long vocabularyRevision;
        private final long contextGeneration;

        private Session(
                String[] vocabulary,
                ContextData context,
                long vocabularyRevision,
                long contextGeneration) {
            this.vocabulary = vocabulary;
            this.context = context;
            this.vocabularyRevision = vocabularyRevision;
            this.contextGeneration = contextGeneration;
        }

        public String[] findMatches(String prefix) {
            String normalizedPrefix = normalizePrefix(prefix);
            String[] matches = new String[vocabulary.length];
            int count = 0;

            for (int i = 0; i < vocabulary.length; i++) {
                String word = vocabulary[i];
                if (word.startsWith(normalizedPrefix)
                        && context.occurrences.contains(word)) {
                    matches[count++] = word;
                }
            }

            String[] result = new String[count];
            for (int i = 0; i < count; i++) {
                result[i] = matches[i];
            }
            sortMatches(result, new String[result.length], 0, result.length);
            return result;
        }

        public int[] dependencies(int tokenIndex) {
            if (tokenIndex < 0 || tokenIndex >= context.tokens.length) {
                throw new IllegalArgumentException("Invalid token index");
            }

            int[] result = new int[context.tokens.length - tokenIndex - 1];
            int count = 0;
            for (int i = tokenIndex + 1; i < context.tokens.length; i++) {
                if (containsSorted(vocabulary, context.tokens[i])) {
                    result[count++] = i;
                }
            }

            int[] trimmed = new int[count];
            for (int i = 0; i < count; i++) {
                trimmed[i] = result[i];
            }
            return trimmed;
        }

        public Snapshot snapshot() {
            return makeSnapshot(
                    vocabulary,
                    context,
                    vocabularyRevision,
                    contextGeneration);
        }
    }

    public static final class Snapshot {
        public final String[] vocabulary;
        public final String[] tokens;
        public final String[] occurrenceWords;
        public final int[][] occurrenceIndexes;
        public final long vocabularyRevision;
        public final long contextGeneration;

        private Snapshot(
                String[] vocabulary,
                String[] tokens,
                String[] occurrenceWords,
                int[][] occurrenceIndexes,
                long vocabularyRevision,
                long contextGeneration) {
            this.vocabulary = vocabulary;
            this.tokens = tokens;
            this.occurrenceWords = occurrenceWords;
            this.occurrenceIndexes = occurrenceIndexes;
            this.vocabularyRevision = vocabularyRevision;
            this.contextGeneration = contextGeneration;
        }

        public String[] getVocabulary() {
            return (String[]) vocabulary.clone();
        }

        public String[] getTokens() {
            return (String[]) tokens.clone();
        }

        public String[] getOccurrenceWords() {
            return (String[]) occurrenceWords.clone();
        }

        public int[][] getOccurrenceIndexes() {
            int[][] copy = new int[occurrenceIndexes.length][];
            for (int i = 0; i < occurrenceIndexes.length; i++) {
                copy[i] = (int[]) occurrenceIndexes[i].clone();
            }
            return copy;
        }
    }

    private static final class ContextData {
        final String[] tokens;
        final Occurrences occurrences;

        ContextData(String[] tokens, Occurrences occurrences) {
            this.tokens = tokens;
            this.occurrences = occurrences;
        }

        static ContextData empty() {
            return new ContextData(new String[0], Occurrences.build(new String[0]));
        }
    }

    private static final class Occurrences {
        final String[] keys;
        final int[][] positions;
        final int size;

        Occurrences(String[] keys, int[][] positions, int size) {
            this.keys = keys;
            this.positions = positions;
            this.size = size;
        }

        boolean contains(String word) {
            int mask = keys.length - 1;
            int slot = hash(word) & mask;
            while (keys[slot] != null) {
                if (keys[slot].equals(word)) {
                    return true;
                }
                slot = (slot + 1) & mask;
            }
            return false;
        }

        static Occurrences build(String[] tokens) {
            int capacity = tableCapacity(tokens.length);
            String[] keys = new String[capacity];
            int[] counts = new int[capacity];
            int mask = capacity - 1;
            int uniqueCount = 0;

            for (int i = 0; i < tokens.length; i++) {
                String word = tokens[i];
                int slot = hash(word) & mask;
                while (keys[slot] != null && !keys[slot].equals(word)) {
                    slot = (slot + 1) & mask;
                }
                if (keys[slot] == null) {
                    keys[slot] = word;
                    uniqueCount++;
                }
                counts[slot]++;
            }

            int[][] positions = new int[capacity][];
            for (int i = 0; i < capacity; i++) {
                if (keys[i] != null) {
                    positions[i] = new int[counts[i]];
                }
            }

            int[] next = new int[capacity];
            for (int i = 0; i < tokens.length; i++) {
                String word = tokens[i];
                int slot = hash(word) & mask;
                while (!keys[slot].equals(word)) {
                    slot = (slot + 1) & mask;
                }
                positions[slot][next[slot]++] = i;
            }

            return new Occurrences(keys, positions, uniqueCount);
        }
    }

    private static String[] prepareVocabulary(String[] words) {
        String[] normalized = new String[words.length];

        for (int i = 0; i < words.length; i++) {
            String word = words[i];
            if (word == null || word.length() == 0) {
                throw new IllegalArgumentException("Vocabulary words must be nonempty");
            }

            char[] chars = new char[word.length()];
            for (int j = 0; j < word.length(); j++) {
                char c = word.charAt(j);
                if (!isAsciiLetter(c)) {
                    throw new IllegalArgumentException("Invalid vocabulary word");
                }
                chars[j] = toLowerAscii(c);
            }
            normalized[i] = new String(chars);
        }

        sortStrings(normalized, new String[normalized.length], 0, normalized.length);

        int uniqueCount = 0;
        for (int i = 0; i < normalized.length; i++) {
            if (i == 0 || !normalized[i].equals(normalized[i - 1])) {
                normalized[uniqueCount++] = normalized[i];
            }
        }

        String[] result = new String[uniqueCount];
        for (int i = 0; i < uniqueCount; i++) {
            result[i] = normalized[i];
        }
        return result;
    }

    private static ContextData prepareContext(String sentence) {
        int tokenCount = 0;
        boolean inRun = false;

        for (int i = 0; i < sentence.length(); i++) {
            if (isAsciiLetter(sentence.charAt(i))) {
                if (!inRun) {
                    tokenCount++;
                    inRun = true;
                }
            } else {
                inRun = false;
            }
        }

        String[] tokens = new String[tokenCount];
        int tokenNumber = 0;
        int runStart = -1;

        for (int i = 0; i <= sentence.length(); i++) {
            boolean letter = i < sentence.length()
                    && isAsciiLetter(sentence.charAt(i));
            if (letter && runStart < 0) {
                runStart = i;
            } else if (!letter && runStart >= 0) {
                int length = i - runStart;
                char[] chars = new char[length];
                for (int j = 0; j < length; j++) {
                    chars[j] = toLowerAscii(sentence.charAt(runStart + j));
                }
                tokens[tokenNumber++] = new String(chars);
                runStart = -1;
            }
        }

        return new ContextData(tokens, Occurrences.build(tokens));
    }

    private static String normalizePrefix(String prefix) {
        if (prefix == null) {
            throw new IllegalArgumentException("Prefix must not be null");
        }

        char[] chars = new char[prefix.length()];
        for (int i = 0; i < prefix.length(); i++) {
            char c = prefix.charAt(i);
            if (!isAsciiLetter(c)) {
                throw new IllegalArgumentException("Invalid prefix");
            }
            chars[i] = toLowerAscii(c);
        }
        return new String(chars);
    }

    private static Snapshot makeSnapshot(
            String[] vocabulary,
            ContextData context,
            long vocabularyRevision,
            long contextGeneration) {
        String[] vocabularyCopy = (String[]) vocabulary.clone();
        String[] tokenCopy = (String[]) context.tokens.clone();
        String[] occurrenceWords = new String[context.occurrences.size];
        int[][] occurrenceIndexes = new int[context.occurrences.size][];

        int out = 0;
        for (int i = 0; i < context.occurrences.keys.length; i++) {
            if (context.occurrences.keys[i] != null) {
                occurrenceWords[out] = context.occurrences.keys[i];
                occurrenceIndexes[out] =
                        (int[]) context.occurrences.positions[i].clone();
                out++;
            }
        }

        return new Snapshot(
                vocabularyCopy,
                tokenCopy,
                occurrenceWords,
                occurrenceIndexes,
                vocabularyRevision,
                contextGeneration);
    }

    private static boolean containsSorted(String[] sorted, String value) {
        int low = 0;
        int high = sorted.length - 1;

        while (low <= high) {
            int middle = low + ((high - low) >>> 1);
            int comparison = sorted[middle].compareTo(value);
            if (comparison == 0) {
                return true;
            }
            if (comparison < 0) {
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }
        return false;
    }

    private static void sortStrings(String[] values, String[] temporary, int low, int high) {
        if (high - low < 2) {
            return;
        }
        int middle = low + ((high - low) >>> 1);
        sortStrings(values, temporary, low, middle);
        sortStrings(values, temporary, middle, high);

        int left = low;
        int right = middle;
        int out = low;
        while (left < middle && right < high) {
            if (values[left].compareTo(values[right]) <= 0) {
                temporary[out++] = values[left++];
            } else {
                temporary[out++] = values[right++];
            }
        }
        while (left < middle) {
            temporary[out++] = values[left++];
        }
        while (right < high) {
            temporary[out++] = values[right++];
        }
        for (int i = low; i < high; i++) {
            values[i] = temporary[i];
        }
    }

    private static void sortMatches(
            String[] values, String[] temporary, int low, int high) {
        if (high - low < 2) {
            return;
        }
        int middle = low + ((high - low) >>> 1);
        sortMatches(values, temporary, low, middle);
        sortMatches(values, temporary, middle, high);

        int left = low;
        int right = middle;
        int out = low;
        while (left < middle && right < high) {
            if (compareMatches(values[left], values[right]) <= 0) {
                temporary[out++] = values[left++];
            } else {
                temporary[out++] = values[right++];
            }
        }
        while (left < middle) {
            temporary[out++] = values[left++];
        }
        while (right < high) {
            temporary[out++] = values[right++];
        }
        for (int i = low; i < high; i++) {
            values[i] = temporary[i];
        }
    }

    private static int compareMatches(String left, String right) {
        if (left.length() != right.length()) {
            return left.length() > right.length() ? -1 : 1;
        }
        return left.compareTo(right);
    }

    private static int tableCapacity(int count) {
        long target = count <= 0 ? 2L : (long) count * 2L;
        int capacity = 2;
        while ((long) capacity < target) {
            if (capacity == (1 << 30)) {
                throw new OutOfMemoryError("Occurrence index is too large");
            }
            capacity <<= 1;
        }
        return capacity;
    }

    private static int hash(String value) {
        int result = value.hashCode();
        result ^= result >>> 16;
        return result;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static char toLowerAscii(char c) {
        if (c >= 'A' && c <= 'Z') {
            return (char) (c + ('a' - 'A'));
        }
        return c;
    }
}

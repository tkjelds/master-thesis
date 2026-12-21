@LexicalGraphProvider.ThreadSafe
public final class LexicalGraphProvider {
    @interface ThreadSafe {}

    private final Object stateMonitor = new Object();

    private String[] vocabulary = new String[0];
    private String[] tokens = new String[0];
    private OccurrenceIndex occurrenceIndex =
            new OccurrenceIndex(new String[0], new int[0][]);
    private long vocabularyRevision = 0L;
    private long contextGeneration = 0L;

    public LexicalGraphProvider() {
    }

    public void replaceVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("Vocabulary must not be null");
        }

        String[] copiedWords = new String[words.length];
        for (int i = 0; i < words.length; i++) {
            copiedWords[i] = words[i];
        }

        String[] preparedVocabulary = prepareVocabulary(copiedWords);

        synchronized (stateMonitor) {
            if (vocabularyRevision == Long.MAX_VALUE) {
                throw new ArithmeticException("Vocabulary revision overflow");
            }
            vocabulary = preparedVocabulary;
            vocabularyRevision++;
        }
    }

    public void setContext(String sentence) {
        if (sentence == null) {
            throw new IllegalArgumentException("Sentence must not be null");
        }

        String[] preparedTokens = tokenize(sentence);
        OccurrenceIndex preparedIndex = buildOccurrenceIndex(preparedTokens);

        synchronized (stateMonitor) {
            if (contextGeneration == Long.MAX_VALUE) {
                throw new ArithmeticException("Context generation overflow");
            }
            tokens = preparedTokens;
            occurrenceIndex = preparedIndex;
            contextGeneration++;
        }
    }

    public Session openSession() {
        synchronized (stateMonitor) {
            return new Session(
                    vocabulary,
                    tokens,
                    occurrenceIndex,
                    vocabularyRevision,
                    contextGeneration);
        }
    }

    public Snapshot snapshot() {
        String[] capturedVocabulary;
        String[] capturedTokens;
        OccurrenceIndex capturedIndex;
        long capturedVocabularyRevision;
        long capturedContextGeneration;

        synchronized (stateMonitor) {
            capturedVocabulary = vocabulary;
            capturedTokens = tokens;
            capturedIndex = occurrenceIndex;
            capturedVocabularyRevision = vocabularyRevision;
            capturedContextGeneration = contextGeneration;
        }

        return new Snapshot(
                capturedVocabulary,
                capturedTokens,
                capturedIndex,
                capturedVocabularyRevision,
                capturedContextGeneration);
    }

    public static final class Session {
        private final String[] vocabulary;
        private final String[] tokens;
        private final OccurrenceIndex occurrenceIndex;
        private final long vocabularyRevision;
        private final long contextGeneration;

        private Session(
                String[] vocabulary,
                String[] tokens,
                OccurrenceIndex occurrenceIndex,
                long vocabularyRevision,
                long contextGeneration) {
            this.vocabulary = vocabulary;
            this.tokens = tokens;
            this.occurrenceIndex = occurrenceIndex;
            this.vocabularyRevision = vocabularyRevision;
            this.contextGeneration = contextGeneration;
        }

        public String[] findMatches(String prefix) {
            String normalizedPrefix = normalizePrefix(prefix);
            String[] matches = new String[vocabulary.length];
            int matchCount = 0;

            for (int i = 0; i < vocabulary.length; i++) {
                String word = vocabulary[i];
                if (startsWith(word, normalizedPrefix)
                        && findWord(occurrenceIndex.words, word) >= 0) {
                    matches[matchCount++] = word;
                }
            }

            String[] result = new String[matchCount];
            for (int i = 0; i < matchCount; i++) {
                result[i] = matches[i];
            }
            sortMatches(result);
            return result;
        }

        public int[] dependencies(int tokenIndex) {
            if (tokenIndex < 0 || tokenIndex >= tokens.length) {
                throw new IllegalArgumentException("Invalid token index");
            }

            int count = 0;
            for (int i = tokenIndex + 1; i < tokens.length; i++) {
                if (findWord(vocabulary, tokens[i]) >= 0) {
                    count++;
                }
            }

            int[] result = new int[count];
            int next = 0;
            for (int i = tokenIndex + 1; i < tokens.length; i++) {
                if (findWord(vocabulary, tokens[i]) >= 0) {
                    result[next++] = i;
                }
            }
            return result;
        }

        public Snapshot snapshot() {
            return new Snapshot(
                    vocabulary,
                    tokens,
                    occurrenceIndex,
                    vocabularyRevision,
                    contextGeneration);
        }
    }

    public static final class Snapshot {
        private final String[] vocabulary;
        private final String[] tokens;
        private final String[] occurrenceWords;
        private final int[][] occurrenceIndexes;
        private final long vocabularyRevision;
        private final long contextGeneration;

        private Snapshot(
                String[] vocabulary,
                String[] tokens,
                OccurrenceIndex occurrenceIndex,
                long vocabularyRevision,
                long contextGeneration) {
            this.vocabulary = copyStrings(vocabulary);
            this.tokens = copyStrings(tokens);
            this.occurrenceWords = copyStrings(occurrenceIndex.words);
            this.occurrenceIndexes = copyIntArrays(occurrenceIndex.positions);
            this.vocabularyRevision = vocabularyRevision;
            this.contextGeneration = contextGeneration;
        }

        public String[] vocabulary() {
            return copyStrings(vocabulary);
        }

        public String[] tokens() {
            return copyStrings(tokens);
        }

        public String[] occurrenceWords() {
            return copyStrings(occurrenceWords);
        }

        public int[][] occurrenceIndexes() {
            return copyIntArrays(occurrenceIndexes);
        }

        public long vocabularyRevision() {
            return vocabularyRevision;
        }

        public long contextGeneration() {
            return contextGeneration;
        }
    }

    private static final class OccurrenceIndex {
        private final String[] words;
        private final int[][] positions;

        private OccurrenceIndex(String[] words, int[][] positions) {
            this.words = words;
            this.positions = positions;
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

        sortStrings(normalized);

        int distinctCount = 0;
        for (int i = 0; i < normalized.length; i++) {
            if (i == 0 || !normalized[i].equals(normalized[i - 1])) {
                distinctCount++;
            }
        }

        String[] result = new String[distinctCount];
        int next = 0;
        for (int i = 0; i < normalized.length; i++) {
            if (i == 0 || !normalized[i].equals(normalized[i - 1])) {
                result[next++] = normalized[i];
            }
        }
        return result;
    }

    private static String[] tokenize(String sentence) {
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

        String[] result = new String[tokenCount];
        int nextToken = 0;
        int i = 0;

        while (i < sentence.length()) {
            if (!isAsciiLetter(sentence.charAt(i))) {
                i++;
                continue;
            }

            int start = i;
            while (i < sentence.length() && isAsciiLetter(sentence.charAt(i))) {
                i++;
            }

            char[] chars = new char[i - start];
            for (int j = start; j < i; j++) {
                chars[j - start] = toLowerAscii(sentence.charAt(j));
            }
            result[nextToken++] = new String(chars);
        }

        return result;
    }

    private static OccurrenceIndex buildOccurrenceIndex(String[] tokens) {
        if (tokens.length == 0) {
            return new OccurrenceIndex(new String[0], new int[0][]);
        }

        String[] sortedTokens = copyStrings(tokens);
        sortStrings(sortedTokens);

        int distinctCount = 0;
        for (int i = 0; i < sortedTokens.length; i++) {
            if (i == 0 || !sortedTokens[i].equals(sortedTokens[i - 1])) {
                distinctCount++;
            }
        }

        String[] words = new String[distinctCount];
        int nextWord = 0;
        for (int i = 0; i < sortedTokens.length; i++) {
            if (i == 0 || !sortedTokens[i].equals(sortedTokens[i - 1])) {
                words[nextWord++] = sortedTokens[i];
            }
        }

        int[] counts = new int[distinctCount];
        for (int i = 0; i < tokens.length; i++) {
            int wordIndex = findWord(words, tokens[i]);
            counts[wordIndex]++;
        }

        int[][] positions = new int[distinctCount][];
        for (int i = 0; i < distinctCount; i++) {
            positions[i] = new int[counts[i]];
        }

        int[] offsets = new int[distinctCount];
        for (int i = 0; i < tokens.length; i++) {
            int wordIndex = findWord(words, tokens[i]);
            positions[wordIndex][offsets[wordIndex]++] = i;
        }

        return new OccurrenceIndex(words, positions);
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

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static char toLowerAscii(char c) {
        if (c >= 'A' && c <= 'Z') {
            return (char) (c + ('a' - 'A'));
        }
        return c;
    }

    private static boolean startsWith(String value, String prefix) {
        if (prefix.length() > value.length()) {
            return false;
        }
        for (int i = 0; i < prefix.length(); i++) {
            if (value.charAt(i) != prefix.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static int findWord(String[] sortedWords, String word) {
        int low = 0;
        int high = sortedWords.length - 1;

        while (low <= high) {
            int middle = low + ((high - low) / 2);
            int comparison = sortedWords[middle].compareTo(word);
            if (comparison == 0) {
                return middle;
            }
            if (comparison < 0) {
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }
        return -1;
    }

    private static void sortStrings(String[] values) {
        if (values.length < 2) {
            return;
        }
        String[] temporary = new String[values.length];
        mergeSortStrings(values, temporary, 0, values.length);
    }

    private static void mergeSortStrings(
            String[] values, String[] temporary, int start, int end) {
        if (end - start < 2) {
            return;
        }

        int middle = start + ((end - start) / 2);
        mergeSortStrings(values, temporary, start, middle);
        mergeSortStrings(values, temporary, middle, end);

        int left = start;
        int right = middle;
        int output = start;

        while (left < middle && right < end) {
            if (values[left].compareTo(values[right]) <= 0) {
                temporary[output++] = values[left++];
            } else {
                temporary[output++] = values[right++];
            }
        }
        while (left < middle) {
            temporary[output++] = values[left++];
        }
        while (right < end) {
            temporary[output++] = values[right++];
        }
        for (int i = start; i < end; i++) {
            values[i] = temporary[i];
        }
    }

    private static void sortMatches(String[] values) {
        if (values.length < 2) {
            return;
        }
        String[] temporary = new String[values.length];
        mergeSortMatches(values, temporary, 0, values.length);
    }

    private static void mergeSortMatches(
            String[] values, String[] temporary, int start, int end) {
        if (end - start < 2) {
            return;
        }

        int middle = start + ((end - start) / 2);
        mergeSortMatches(values, temporary, start, middle);
        mergeSortMatches(values, temporary, middle, end);

        int left = start;
        int right = middle;
        int output = start;

        while (left < middle && right < end) {
            if (compareMatches(values[left], values[right]) <= 0) {
                temporary[output++] = values[left++];
            } else {
                temporary[output++] = values[right++];
            }
        }
        while (left < middle) {
            temporary[output++] = values[left++];
        }
        while (right < end) {
            temporary[output++] = values[right++];
        }
        for (int i = start; i < end; i++) {
            values[i] = temporary[i];
        }
    }

    private static int compareMatches(String left, String right) {
        if (left.length() > right.length()) {
            return -1;
        }
        if (left.length() < right.length()) {
            return 1;
        }
        return left.compareTo(right);
    }

    private static String[] copyStrings(String[] source) {
        String[] copy = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static int[][] copyIntArrays(int[][] source) {
        int[][] copy = new int[source.length][];
        for (int i = 0; i < source.length; i++) {
            int[] row = source[i];
            int[] rowCopy = new int[row.length];
            for (int j = 0; j < row.length; j++) {
                rowCopy[j] = row[j];
            }
            copy[i] = rowCopy;
        }
        return copy;
    }
}

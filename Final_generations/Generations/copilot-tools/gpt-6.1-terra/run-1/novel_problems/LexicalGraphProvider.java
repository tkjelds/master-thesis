@LexicalGraphProvider.ThreadSafe
public final class LexicalGraphProvider {
    @interface ThreadSafe {}

    private final Object stateMonitor = new Object();
    private Vocabulary vocabulary = new Vocabulary(new String[0]);
    private Context context = new Context(new String[0], new String[0], new int[0][]);
    private long vocabularyRevision;
    private long contextGeneration;

    public void replaceVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("Vocabulary must not be null");
        }

        String[] input = copyStrings(words);
        String[] normalized = new String[input.length];
        for (int i = 0; i < input.length; i++) {
            normalized[i] = normalizeLetters(input[i], false);
        }
        sortStrings(normalized, false);

        int uniqueCount = 0;
        for (int i = 0; i < normalized.length; i++) {
            if (i == 0 || !normalized[i].equals(normalized[i - 1])) {
                uniqueCount++;
            }
        }
        String[] unique = new String[uniqueCount];
        int next = 0;
        for (int i = 0; i < normalized.length; i++) {
            if (i == 0 || !normalized[i].equals(normalized[i - 1])) {
                unique[next++] = normalized[i];
            }
        }
        Vocabulary prepared = new Vocabulary(unique);

        synchronized (stateMonitor) {
            if (vocabularyRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("Vocabulary revision overflow");
            }
            vocabulary = prepared;
            vocabularyRevision++;
        }
    }

    public void setContext(String sentence) {
        if (sentence == null) {
            throw new IllegalArgumentException("Sentence must not be null");
        }

        Context prepared = prepareContext(sentence);
        synchronized (stateMonitor) {
            if (contextGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("Context generation overflow");
            }
            context = prepared;
            contextGeneration++;
        }
    }

    public Session openSession() {
        Vocabulary capturedVocabulary;
        Context capturedContext;
        long capturedRevision;
        long capturedGeneration;
        synchronized (stateMonitor) {
            capturedVocabulary = vocabulary;
            capturedContext = context;
            capturedRevision = vocabularyRevision;
            capturedGeneration = contextGeneration;
        }
        return new Session(
                capturedVocabulary, capturedContext, capturedRevision, capturedGeneration);
    }

    public Snapshot snapshot() {
        return openSession().snapshot();
    }

    public static final class Session {
        private final Vocabulary vocabulary;
        private final Context context;
        private final long vocabularyRevision;
        private final long contextGeneration;

        private Session(
                Vocabulary vocabulary,
                Context context,
                long vocabularyRevision,
                long contextGeneration) {
            this.vocabulary = vocabulary;
            this.context = context;
            this.vocabularyRevision = vocabularyRevision;
            this.contextGeneration = contextGeneration;
        }

        public String[] findMatches(String prefix) {
            String normalizedPrefix = normalizeLetters(prefix, true);
            String[] candidates = new String[vocabulary.words.length];
            int count = 0;
            for (int i = 0; i < vocabulary.words.length; i++) {
                String word = vocabulary.words[i];
                if (word.startsWith(normalizedPrefix)
                        && binarySearch(context.occurrenceWords, word) >= 0) {
                    candidates[count++] = word;
                }
            }

            String[] result = new String[count];
            for (int i = 0; i < count; i++) {
                result[i] = candidates[i];
            }
            sortStrings(result, true);
            return result;
        }

        public int[] dependencies(int tokenIndex) {
            if (tokenIndex < 0 || tokenIndex >= context.tokens.length) {
                throw new IllegalArgumentException("Invalid token index");
            }

            int count = 0;
            for (int i = tokenIndex + 1; i < context.tokens.length; i++) {
                if (binarySearch(vocabulary.words, context.tokens[i]) >= 0) {
                    count++;
                }
            }

            int[] result = new int[count];
            int next = 0;
            for (int i = tokenIndex + 1; i < context.tokens.length; i++) {
                if (binarySearch(vocabulary.words, context.tokens[i]) >= 0) {
                    result[next++] = i;
                }
            }
            return result;
        }

        public Snapshot snapshot() {
            return new Snapshot(
                    vocabulary.words,
                    context.tokens,
                    context.occurrenceWords,
                    context.occurrenceIndexes,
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
                String[] occurrenceWords,
                int[][] occurrenceIndexes,
                long vocabularyRevision,
                long contextGeneration) {
            this.vocabulary = copyStrings(vocabulary);
            this.tokens = copyStrings(tokens);
            this.occurrenceWords = copyStrings(occurrenceWords);
            this.occurrenceIndexes = copyIndexes(occurrenceIndexes);
            this.vocabularyRevision = vocabularyRevision;
            this.contextGeneration = contextGeneration;
        }

        public String[] getVocabulary() {
            return copyStrings(vocabulary);
        }

        public String[] getTokens() {
            return copyStrings(tokens);
        }

        // Each occurrence-index array corresponds to the word at the same position.
        public String[] getOccurrenceWords() {
            return copyStrings(occurrenceWords);
        }

        public int[][] getOccurrenceIndexes() {
            return copyIndexes(occurrenceIndexes);
        }

        public long getVocabularyRevision() {
            return vocabularyRevision;
        }

        public long getContextGeneration() {
            return contextGeneration;
        }
    }

    private static final class Vocabulary {
        private final String[] words;

        private Vocabulary(String[] words) {
            this.words = words;
        }
    }

    private static final class Context {
        private final String[] tokens;
        private final String[] occurrenceWords;
        private final int[][] occurrenceIndexes;

        private Context(String[] tokens, String[] occurrenceWords, int[][] occurrenceIndexes) {
            this.tokens = tokens;
            this.occurrenceWords = occurrenceWords;
            this.occurrenceIndexes = occurrenceIndexes;
        }
    }

    private static Context prepareContext(String sentence) {
        int tokenCount = 0;
        int position = 0;
        while (position < sentence.length()) {
            if (!isAsciiLetter(sentence.charAt(position))) {
                position++;
                continue;
            }
            tokenCount++;
            while (position < sentence.length() && isAsciiLetter(sentence.charAt(position))) {
                position++;
            }
        }

        String[] tokens = new String[tokenCount];
        position = 0;
        int tokenIndex = 0;
        while (position < sentence.length()) {
            if (!isAsciiLetter(sentence.charAt(position))) {
                position++;
                continue;
            }
            int start = position;
            while (position < sentence.length() && isAsciiLetter(sentence.charAt(position))) {
                position++;
            }
            char[] letters = new char[position - start];
            for (int i = 0; i < letters.length; i++) {
                letters[i] = toLowerAscii(sentence.charAt(start + i));
            }
            tokens[tokenIndex++] = new String(letters);
        }

        String[] sorted = copyStrings(tokens);
        sortStrings(sorted, false);
        int uniqueCount = 0;
        for (int i = 0; i < sorted.length; i++) {
            if (i == 0 || !sorted[i].equals(sorted[i - 1])) {
                uniqueCount++;
            }
        }

        String[] occurrenceWords = new String[uniqueCount];
        int[] counts = new int[uniqueCount];
        int uniqueIndex = -1;
        for (int i = 0; i < sorted.length; i++) {
            if (i == 0 || !sorted[i].equals(sorted[i - 1])) {
                occurrenceWords[++uniqueIndex] = sorted[i];
            }
            counts[uniqueIndex]++;
        }

        int[][] occurrenceIndexes = new int[uniqueCount][];
        for (int i = 0; i < uniqueCount; i++) {
            occurrenceIndexes[i] = new int[counts[i]];
            counts[i] = 0;
        }
        for (int i = 0; i < tokens.length; i++) {
            int wordIndex = binarySearch(occurrenceWords, tokens[i]);
            occurrenceIndexes[wordIndex][counts[wordIndex]++] = i;
        }
        return new Context(tokens, occurrenceWords, occurrenceIndexes);
    }

    private static String normalizeLetters(String value, boolean allowEmpty) {
        if (value == null || (!allowEmpty && value.length() == 0)) {
            throw new IllegalArgumentException("Invalid ASCII-letter string");
        }
        char[] result = new char[value.length()];
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!isAsciiLetter(c)) {
                throw new IllegalArgumentException("Invalid ASCII-letter string");
            }
            result[i] = toLowerAscii(c);
        }
        return new String(result);
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static char toLowerAscii(char c) {
        return c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c;
    }

    private static int binarySearch(String[] values, String target) {
        int low = 0;
        int high = values.length - 1;
        while (low <= high) {
            int middle = low + (high - low) / 2;
            int comparison = values[middle].compareTo(target);
            if (comparison < 0) {
                low = middle + 1;
            } else if (comparison > 0) {
                high = middle - 1;
            } else {
                return middle;
            }
        }
        return -1;
    }

    private static void sortStrings(String[] values, boolean byLength) {
        if (values.length > 1) {
            mergeSort(values, new String[values.length], 0, values.length, byLength);
        }
    }

    private static void mergeSort(
            String[] values, String[] buffer, int start, int end, boolean byLength) {
        if (end - start <= 1) {
            return;
        }
        int middle = start + (end - start) / 2;
        mergeSort(values, buffer, start, middle, byLength);
        mergeSort(values, buffer, middle, end, byLength);

        int left = start;
        int right = middle;
        int out = start;
        while (left < middle && right < end) {
            if (compare(values[left], values[right], byLength) <= 0) {
                buffer[out++] = values[left++];
            } else {
                buffer[out++] = values[right++];
            }
        }
        while (left < middle) {
            buffer[out++] = values[left++];
        }
        while (right < end) {
            buffer[out++] = values[right++];
        }
        for (int i = start; i < end; i++) {
            values[i] = buffer[i];
        }
    }

    private static int compare(String left, String right, boolean byLength) {
        if (byLength && left.length() != right.length()) {
            return left.length() > right.length() ? -1 : 1;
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

    private static int[][] copyIndexes(int[][] source) {
        int[][] copy = new int[source.length][];
        for (int i = 0; i < source.length; i++) {
            copy[i] = new int[source[i].length];
            for (int j = 0; j < source[i].length; j++) {
                copy[i][j] = source[i][j];
            }
        }
        return copy;
    }
}

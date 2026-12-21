@LexicalGraphProvider.ThreadSafe
public final class LexicalGraphProvider {
    @interface ThreadSafe {}

    private final Object stateMonitor = new Object();

    private String[] vocabulary = new String[0];
    private String[] tokens = new String[0];
    private String[] occurrenceWords = new String[0];
    private int[][] occurrenceIndexes = new int[0][];
    private long vocabularyRevision;
    private long contextGeneration;

    public LexicalGraphProvider() {
    }

    public void replaceVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("words must not be null");
        }

        String[] input = words.clone();
        String[] prepared = new String[input.length];
        for (int i = 0; i < input.length; i++) {
            prepared[i] = normalizeWord(input[i]);
        }

        heapSort(prepared, false);
        int uniqueCount = 0;
        for (int i = 0; i < prepared.length; i++) {
            if (i == 0 || !prepared[i].equals(prepared[i - 1])) {
                prepared[uniqueCount++] = prepared[i];
            }
        }

        String[] nextVocabulary = new String[uniqueCount];
        System.arraycopy(prepared, 0, nextVocabulary, 0, uniqueCount);

        synchronized (stateMonitor) {
            if (vocabularyRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("vocabulary revision overflow");
            }
            vocabulary = nextVocabulary;
            vocabularyRevision++;
        }
    }

    public void setContext(String sentence) {
        if (sentence == null) {
            throw new IllegalArgumentException("sentence must not be null");
        }

        String[] nextTokens = tokenize(sentence);
        String[] sortedTokens = nextTokens.clone();
        heapSort(sortedTokens, false);

        int uniqueCount = 0;
        for (int i = 0; i < sortedTokens.length; i++) {
            if (i == 0 || !sortedTokens[i].equals(sortedTokens[i - 1])) {
                uniqueCount++;
            }
        }

        String[] nextOccurrenceWords = new String[uniqueCount];
        int wordIndex = 0;
        for (int i = 0; i < sortedTokens.length; i++) {
            if (i == 0 || !sortedTokens[i].equals(sortedTokens[i - 1])) {
                nextOccurrenceWords[wordIndex++] = sortedTokens[i];
            }
        }

        int[] counts = new int[uniqueCount];
        for (int i = 0; i < nextTokens.length; i++) {
            int index = binarySearch(nextOccurrenceWords, nextTokens[i]);
            counts[index]++;
        }

        int[][] nextOccurrenceIndexes = new int[uniqueCount][];
        for (int i = 0; i < uniqueCount; i++) {
            nextOccurrenceIndexes[i] = new int[counts[i]];
        }

        int[] positions = new int[uniqueCount];
        for (int i = 0; i < nextTokens.length; i++) {
            int index = binarySearch(nextOccurrenceWords, nextTokens[i]);
            nextOccurrenceIndexes[index][positions[index]++] = i;
        }

        synchronized (stateMonitor) {
            if (contextGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("context generation overflow");
            }
            tokens = nextTokens;
            occurrenceWords = nextOccurrenceWords;
            occurrenceIndexes = nextOccurrenceIndexes;
            contextGeneration++;
        }
    }

    public Session openSession() {
        String[] capturedVocabulary;
        String[] capturedTokens;
        String[] capturedOccurrenceWords;
        int[][] capturedOccurrenceIndexes;
        long capturedVocabularyRevision;
        long capturedContextGeneration;

        synchronized (stateMonitor) {
            capturedVocabulary = vocabulary;
            capturedTokens = tokens;
            capturedOccurrenceWords = occurrenceWords;
            capturedOccurrenceIndexes = occurrenceIndexes;
            capturedVocabularyRevision = vocabularyRevision;
            capturedContextGeneration = contextGeneration;
        }

        return new Session(
            capturedVocabulary,
            capturedTokens,
            capturedOccurrenceWords,
            capturedOccurrenceIndexes,
            capturedVocabularyRevision,
            capturedContextGeneration
        );
    }

    public Snapshot snapshot() {
        String[] capturedVocabulary;
        String[] capturedTokens;
        String[] capturedOccurrenceWords;
        int[][] capturedOccurrenceIndexes;
        long capturedVocabularyRevision;
        long capturedContextGeneration;

        synchronized (stateMonitor) {
            capturedVocabulary = vocabulary;
            capturedTokens = tokens;
            capturedOccurrenceWords = occurrenceWords;
            capturedOccurrenceIndexes = occurrenceIndexes;
            capturedVocabularyRevision = vocabularyRevision;
            capturedContextGeneration = contextGeneration;
        }

        return new Snapshot(
            capturedVocabulary,
            capturedTokens,
            capturedOccurrenceWords,
            capturedOccurrenceIndexes,
            capturedVocabularyRevision,
            capturedContextGeneration
        );
    }

    public static final class Session {
        private final String[] vocabulary;
        private final String[] tokens;
        private final String[] occurrenceWords;
        private final int[][] occurrenceIndexes;
        private final long vocabularyRevision;
        private final long contextGeneration;

        private Session(
            String[] vocabulary,
            String[] tokens,
            String[] occurrenceWords,
            int[][] occurrenceIndexes,
            long vocabularyRevision,
            long contextGeneration
        ) {
            this.vocabulary = vocabulary;
            this.tokens = tokens;
            this.occurrenceWords = occurrenceWords;
            this.occurrenceIndexes = occurrenceIndexes;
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
                    && binarySearch(occurrenceWords, word) >= 0) {
                    matches[matchCount++] = word;
                }
            }

            String[] result = new String[matchCount];
            System.arraycopy(matches, 0, result, 0, matchCount);
            heapSort(result, true);
            return result;
        }

        public int[] dependencies(int tokenIndex) {
            if (tokenIndex < 0 || tokenIndex >= tokens.length) {
                throw new IllegalArgumentException("invalid token index");
            }

            int count = 0;
            for (int i = tokenIndex + 1; i < tokens.length; i++) {
                if (binarySearch(vocabulary, tokens[i]) >= 0) {
                    count++;
                }
            }

            int[] result = new int[count];
            int position = 0;
            for (int i = tokenIndex + 1; i < tokens.length; i++) {
                if (binarySearch(vocabulary, tokens[i]) >= 0) {
                    result[position++] = i;
                }
            }
            return result;
        }

        public Snapshot snapshot() {
            return new Snapshot(
                vocabulary,
                tokens,
                occurrenceWords,
                occurrenceIndexes,
                vocabularyRevision,
                contextGeneration
            );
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
            long contextGeneration
        ) {
            this.vocabulary = vocabulary.clone();
            this.tokens = tokens.clone();
            this.occurrenceWords = occurrenceWords.clone();
            this.occurrenceIndexes = new int[occurrenceIndexes.length][];
            for (int i = 0; i < occurrenceIndexes.length; i++) {
                this.occurrenceIndexes[i] = occurrenceIndexes[i].clone();
            }
            this.vocabularyRevision = vocabularyRevision;
            this.contextGeneration = contextGeneration;
        }

        public String[] getVocabulary() {
            return vocabulary.clone();
        }

        public String[] getTokens() {
            return tokens.clone();
        }

        public String[] getOccurrenceWords() {
            return occurrenceWords.clone();
        }

        public int[][] getOccurrenceIndexes() {
            int[][] copy = new int[occurrenceIndexes.length][];
            for (int i = 0; i < occurrenceIndexes.length; i++) {
                copy[i] = occurrenceIndexes[i].clone();
            }
            return copy;
        }

        public long getVocabularyRevision() {
            return vocabularyRevision;
        }

        public long getContextGeneration() {
            return contextGeneration;
        }
    }

    private static String normalizeWord(String word) {
        if (word == null || word.length() == 0) {
            throw new IllegalArgumentException("vocabulary words must be nonempty ASCII letters");
        }

        char[] chars = word.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            if (!isAsciiLetter(chars[i])) {
                throw new IllegalArgumentException("vocabulary words must be nonempty ASCII letters");
            }
            chars[i] = toLowerAscii(chars[i]);
        }
        return new String(chars);
    }

    private static String normalizePrefix(String prefix) {
        if (prefix == null) {
            throw new IllegalArgumentException("prefix must not be null");
        }

        char[] chars = prefix.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            if (!isAsciiLetter(chars[i])) {
                throw new IllegalArgumentException("prefix must contain only ASCII letters");
            }
            chars[i] = toLowerAscii(chars[i]);
        }
        return new String(chars);
    }

    private static String[] tokenize(String sentence) {
        int count = 0;
        boolean inRun = false;
        for (int i = 0; i < sentence.length(); i++) {
            if (isAsciiLetter(sentence.charAt(i))) {
                if (!inRun) {
                    count++;
                    inRun = true;
                }
            } else {
                inRun = false;
            }
        }

        String[] result = new String[count];
        int tokenIndex = 0;
        int start = -1;
        for (int i = 0; i <= sentence.length(); i++) {
            boolean isLetter = i < sentence.length() && isAsciiLetter(sentence.charAt(i));
            if (isLetter) {
                if (start < 0) {
                    start = i;
                }
            } else if (start >= 0) {
                char[] chars = new char[i - start];
                for (int j = start; j < i; j++) {
                    chars[j - start] = toLowerAscii(sentence.charAt(j));
                }
                result[tokenIndex++] = new String(chars);
                start = -1;
            }
        }
        return result;
    }

    private static boolean isAsciiLetter(char value) {
        return (value >= 'A' && value <= 'Z') || (value >= 'a' && value <= 'z');
    }

    private static char toLowerAscii(char value) {
        if (value >= 'A' && value <= 'Z') {
            return (char) (value + ('a' - 'A'));
        }
        return value;
    }

    private static boolean startsWith(String word, String prefix) {
        if (prefix.length() > word.length()) {
            return false;
        }
        for (int i = 0; i < prefix.length(); i++) {
            if (word.charAt(i) != prefix.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static int binarySearch(String[] sorted, String value) {
        int low = 0;
        int high = sorted.length - 1;
        while (low <= high) {
            int middle = low + ((high - low) >>> 1);
            int comparison = sorted[middle].compareTo(value);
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

    private static void heapSort(String[] values, boolean matchOrder) {
        int length = values.length;
        for (int start = length / 2 - 1; start >= 0; start--) {
            siftDown(values, start, length, matchOrder);
        }
        for (int end = length - 1; end > 0; end--) {
            String value = values[0];
            values[0] = values[end];
            values[end] = value;
            siftDown(values, 0, end, matchOrder);
        }
    }

    private static void siftDown(String[] values, int start, int end, boolean matchOrder) {
        int root = start;
        while (root * 2 + 1 < end) {
            int child = root * 2 + 1;
            int swap = root;
            if (compare(values[swap], values[child], matchOrder) < 0) {
                swap = child;
            }
            if (child + 1 < end
                && compare(values[swap], values[child + 1], matchOrder) < 0) {
                swap = child + 1;
            }
            if (swap == root) {
                return;
            }
            String value = values[root];
            values[root] = values[swap];
            values[swap] = value;
            root = swap;
        }
    }

    private static int compare(String first, String second, boolean matchOrder) {
        if (matchOrder) {
            int lengthComparison = Integer.compare(second.length(), first.length());
            if (lengthComparison != 0) {
                return lengthComparison;
            }
        }
        return first.compareTo(second);
    }
}

@LexicalGraphProvider.ThreadSafe
public final class LexicalGraphProvider {
    @interface ThreadSafe {}

    private final Object stateMonitor = new Object();

    private String[] vocabulary = new String[0];
    private String[] tokens = new String[0];
    private String[] occurrenceWords = new String[0];
    private int[][] occurrenceIndexes = new int[0][];
    private long vocabularyRevision = 0L;
    private long contextGeneration = 0L;

    public LexicalGraphProvider() {
    }

    public void replaceVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("Vocabulary must not be null");
        }

        String[] inputCopy = new String[words.length];
        for (int i = 0; i < words.length; i++) {
            inputCopy[i] = words[i];
        }

        String[] preparedVocabulary = prepareVocabulary(inputCopy);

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
            throw new IllegalArgumentException("Context must not be null");
        }

        String[] preparedTokens = tokenize(sentence);
        OccurrenceIndex preparedIndex = buildOccurrenceIndex(preparedTokens);

        synchronized (stateMonitor) {
            if (contextGeneration == Long.MAX_VALUE) {
                throw new ArithmeticException("Context generation overflow");
            }
            tokens = preparedTokens;
            occurrenceWords = preparedIndex.words;
            occurrenceIndexes = preparedIndex.indexes;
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
                capturedContextGeneration);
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
                capturedContextGeneration);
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
                long contextGeneration) {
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
            int count = 0;

            for (int i = 0; i < vocabulary.length; i++) {
                String word = vocabulary[i];
                if (word.startsWith(normalizedPrefix)
                        && findOccurrenceWord(occurrenceWords, word) >= 0) {
                    matches[count++] = word;
                }
            }

            sortMatches(matches, 0, count - 1);
            return copyStringRange(matches, count);
        }

        public int[] dependencies(int tokenIndex) {
            if (tokenIndex < 0 || tokenIndex >= tokens.length) {
                throw new IllegalArgumentException("Invalid token index");
            }

            int count = 0;
            for (int i = tokenIndex + 1; i < tokens.length; i++) {
                if (findVocabularyWord(vocabulary, tokens[i]) >= 0) {
                    count++;
                }
            }

            int[] result = new int[count];
            int out = 0;
            for (int i = tokenIndex + 1; i < tokens.length; i++) {
                if (findVocabularyWord(vocabulary, tokens[i]) >= 0) {
                    result[out++] = i;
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
            this.vocabulary = copyStringArray(vocabulary);
            this.tokens = copyStringArray(tokens);
            this.occurrenceWords = copyStringArray(occurrenceWords);
            this.occurrenceIndexes = copyIntMatrix(occurrenceIndexes);
            this.vocabularyRevision = vocabularyRevision;
            this.contextGeneration = contextGeneration;
        }

        public String[] getVocabulary() {
            return copyStringArray(vocabulary);
        }

        public String[] getTokens() {
            return copyStringArray(tokens);
        }

        public String[] getOccurrenceWords() {
            return copyStringArray(occurrenceWords);
        }

        public int[][] getOccurrenceIndexes() {
            return copyIntMatrix(occurrenceIndexes);
        }

        public long getVocabularyRevision() {
            return vocabularyRevision;
        }

        public long getContextGeneration() {
            return contextGeneration;
        }
    }

    private static final class OccurrenceIndex {
        private final String[] words;
        private final int[][] indexes;

        private OccurrenceIndex(String[] words, int[][] indexes) {
            this.words = words;
            this.indexes = indexes;
        }
    }

    private static final class OccurrenceRecord {
        private final String word;
        private final int index;

        private OccurrenceRecord(String word, int index) {
            this.word = word;
            this.index = index;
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
                    throw new IllegalArgumentException("Vocabulary words must contain ASCII letters only");
                }
                chars[j] = toLowerAscii(c);
            }
            normalized[i] = new String(chars);
        }

        sortStrings(normalized, 0, normalized.length - 1);

        int uniqueCount = 0;
        for (int i = 0; i < normalized.length; i++) {
            if (uniqueCount == 0 || !normalized[i].equals(normalized[uniqueCount - 1])) {
                normalized[uniqueCount++] = normalized[i];
            }
        }
        return copyStringRange(normalized, uniqueCount);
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
        int tokenNumber = 0;
        int start = -1;

        for (int i = 0; i <= sentence.length(); i++) {
            boolean letter = i < sentence.length() && isAsciiLetter(sentence.charAt(i));
            if (letter && start < 0) {
                start = i;
            } else if (!letter && start >= 0) {
                char[] chars = new char[i - start];
                for (int j = start; j < i; j++) {
                    chars[j - start] = toLowerAscii(sentence.charAt(j));
                }
                result[tokenNumber++] = new String(chars);
                start = -1;
            }
        }
        return result;
    }

    private static OccurrenceIndex buildOccurrenceIndex(String[] tokens) {
        OccurrenceRecord[] records = new OccurrenceRecord[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            records[i] = new OccurrenceRecord(tokens[i], i);
        }

        sortRecords(records, 0, records.length - 1);

        int distinctCount = 0;
        for (int i = 0; i < records.length; i++) {
            if (i == 0 || !records[i].word.equals(records[i - 1].word)) {
                distinctCount++;
            }
        }

        String[] words = new String[distinctCount];
        int[][] indexes = new int[distinctCount][];
        int group = -1;
        int position = 0;

        while (position < records.length) {
            int end = position + 1;
            while (end < records.length
                    && records[position].word.equals(records[end].word)) {
                end++;
            }

            group++;
            words[group] = records[position].word;
            indexes[group] = new int[end - position];
            for (int i = position; i < end; i++) {
                indexes[group][i - position] = records[i].index;
            }
            position = end;
        }

        return new OccurrenceIndex(words, indexes);
    }

    private static String normalizePrefix(String prefix) {
        if (prefix == null) {
            throw new IllegalArgumentException("Prefix must not be null");
        }

        char[] chars = new char[prefix.length()];
        for (int i = 0; i < prefix.length(); i++) {
            char c = prefix.charAt(i);
            if (!isAsciiLetter(c)) {
                throw new IllegalArgumentException("Prefix must contain ASCII letters only");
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

    private static int findVocabularyWord(String[] sortedVocabulary, String word) {
        int low = 0;
        int high = sortedVocabulary.length - 1;
        while (low <= high) {
            int middle = low + (high - low) / 2;
            int comparison = sortedVocabulary[middle].compareTo(word);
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

    private static int findOccurrenceWord(String[] sortedWords, String word) {
        int low = 0;
        int high = sortedWords.length - 1;
        while (low <= high) {
            int middle = low + (high - low) / 2;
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

    private static void sortStrings(String[] values, int low, int high) {
        int left = low;
        int right = high;
        if (low >= high) {
            return;
        }

        String pivot = values[low + (high - low) / 2];
        while (left <= right) {
            while (values[left].compareTo(pivot) < 0) {
                left++;
            }
            while (values[right].compareTo(pivot) > 0) {
                right--;
            }
            if (left <= right) {
                String temporary = values[left];
                values[left] = values[right];
                values[right] = temporary;
                left++;
                right--;
            }
        }

        if (low < right) {
            sortStrings(values, low, right);
        }
        if (left < high) {
            sortStrings(values, left, high);
        }
    }

    private static void sortRecords(OccurrenceRecord[] values, int low, int high) {
        int left = low;
        int right = high;
        if (low >= high) {
            return;
        }

        OccurrenceRecord pivot = values[low + (high - low) / 2];
        while (left <= right) {
            while (compareRecords(values[left], pivot) < 0) {
                left++;
            }
            while (compareRecords(values[right], pivot) > 0) {
                right--;
            }
            if (left <= right) {
                OccurrenceRecord temporary = values[left];
                values[left] = values[right];
                values[right] = temporary;
                left++;
                right--;
            }
        }

        if (low < right) {
            sortRecords(values, low, right);
        }
        if (left < high) {
            sortRecords(values, left, high);
        }
    }

    private static int compareRecords(OccurrenceRecord first, OccurrenceRecord second) {
        int comparison = first.word.compareTo(second.word);
        if (comparison != 0) {
            return comparison;
        }
        if (first.index < second.index) {
            return -1;
        }
        if (first.index > second.index) {
            return 1;
        }
        return 0;
    }

    private static void sortMatches(String[] values, int low, int high) {
        int left = low;
        int right = high;
        if (low >= high) {
            return;
        }

        String pivot = values[low + (high - low) / 2];
        while (left <= right) {
            while (compareMatches(values[left], pivot) < 0) {
                left++;
            }
            while (compareMatches(values[right], pivot) > 0) {
                right--;
            }
            if (left <= right) {
                String temporary = values[left];
                values[left] = values[right];
                values[right] = temporary;
                left++;
                right--;
            }
        }

        if (low < right) {
            sortMatches(values, low, right);
        }
        if (left < high) {
            sortMatches(values, left, high);
        }
    }

    private static int compareMatches(String first, String second) {
        if (first.length() > second.length()) {
            return -1;
        }
        if (first.length() < second.length()) {
            return 1;
        }
        return first.compareTo(second);
    }

    private static String[] copyStringArray(String[] source) {
        String[] result = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static String[] copyStringRange(String[] source, int length) {
        String[] result = new String[length];
        for (int i = 0; i < length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static int[][] copyIntMatrix(int[][] source) {
        int[][] result = new int[source.length][];
        for (int i = 0; i < source.length; i++) {
            result[i] = new int[source[i].length];
            for (int j = 0; j < source[i].length; j++) {
                result[i][j] = source[i][j];
            }
        }
        return result;
    }
}

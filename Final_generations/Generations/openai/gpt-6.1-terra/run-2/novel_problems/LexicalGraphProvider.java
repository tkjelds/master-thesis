@LexicalGraphProvider.ThreadSafe
public final class LexicalGraphProvider {
    @interface ThreadSafe {}

    private final Object stateMonitor = new Object();

    private Vocabulary vocabulary;
    private Context context;
    private long vocabularyRevision;
    private long contextGeneration;

    public LexicalGraphProvider() {
        vocabulary = new Vocabulary(new String[0]);
        context = new Context(new String[0], new String[0], new int[0][]);
    }

    public void replaceVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("Vocabulary must not be null");
        }

        String[] input = words.clone();
        String[] normalized = new String[input.length];
        for (int i = 0; i < input.length; i++) {
            normalized[i] = normalizeLetters(input[i], false);
        }

        sortStrings(normalized, false);
        int distinctCount = 0;
        for (int i = 0; i < normalized.length; i++) {
            if (i == 0 || !normalized[i].equals(normalized[i - 1])) {
                distinctCount++;
            }
        }

        String[] distinct = new String[distinctCount];
        int destination = 0;
        for (int i = 0; i < normalized.length; i++) {
            if (i == 0 || !normalized[i].equals(normalized[i - 1])) {
                distinct[destination++] = normalized[i];
            }
        }
        Vocabulary prepared = new Vocabulary(distinct);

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
                capturedVocabulary, capturedContext,
                capturedRevision, capturedGeneration);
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
                Vocabulary vocabulary, Context context,
                long vocabularyRevision, long contextGeneration) {
            this.vocabulary = vocabulary;
            this.context = context;
            this.vocabularyRevision = vocabularyRevision;
            this.contextGeneration = contextGeneration;
        }

        public String[] findMatches(String prefix) {
            String normalizedPrefix = normalizeLetters(prefix, true);
            String[] words = vocabulary.words;
            int start = lowerBound(words, normalizedPrefix);
            int end = start;

            while (end < words.length && words[end].startsWith(normalizedPrefix)) {
                end++;
            }

            String[] candidates = new String[end - start];
            int count = 0;
            for (int i = start; i < end; i++) {
                if (contains(context.occurrenceWords, words[i])) {
                    candidates[count++] = words[i];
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
            String[] tokens = context.tokens;
            if (tokenIndex < 0 || tokenIndex >= tokens.length) {
                throw new IllegalArgumentException("Invalid token index");
            }

            int[] candidates = new int[tokens.length - tokenIndex - 1];
            int count = 0;
            for (int i = tokenIndex + 1; i < tokens.length; i++) {
                if (contains(vocabulary.words, tokens[i])) {
                    candidates[count++] = i;
                }
            }

            int[] result = new int[count];
            for (int i = 0; i < count; i++) {
                result[i] = candidates[i];
            }
            return result;
        }

        public Snapshot snapshot() {
            return new Snapshot(
                    vocabulary.words, context.tokens,
                    context.occurrenceWords, context.occurrenceIndexes,
                    vocabularyRevision, contextGeneration);
        }
    }

    /*
     * occurrenceWords is in ascending lexical order. occurrenceIndexes[i]
     * contains the increasing token indexes for occurrenceWords[i].
     * All arrays in a snapshot are detached from the provider and sessions.
     */
    public static final class Snapshot {
        public final String[] vocabulary;
        public final String[] tokens;
        public final String[] occurrenceWords;
        public final int[][] occurrenceIndexes;
        public final long vocabularyRevision;
        public final long contextGeneration;

        private Snapshot(
                String[] vocabulary, String[] tokens,
                String[] occurrenceWords, int[][] occurrenceIndexes,
                long vocabularyRevision, long contextGeneration) {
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

        private Context(
                String[] tokens, String[] occurrenceWords,
                int[][] occurrenceIndexes) {
            this.tokens = tokens;
            this.occurrenceWords = occurrenceWords;
            this.occurrenceIndexes = occurrenceIndexes;
        }
    }

    private static Context prepareContext(String sentence) {
        int tokenCount = 0;
        int position = 0;

        while (position < sentence.length()) {
            if (isAsciiLetter(sentence.charAt(position))) {
                tokenCount++;
                do {
                    position++;
                } while (position < sentence.length()
                        && isAsciiLetter(sentence.charAt(position)));
            } else {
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
            do {
                position++;
            } while (position < sentence.length()
                    && isAsciiLetter(sentence.charAt(position)));

            char[] letters = new char[position - start];
            for (int i = 0; i < letters.length; i++) {
                letters[i] = lowerAscii(sentence.charAt(start + i));
            }
            tokens[tokenIndex++] = new String(letters);
        }

        String[] sortedWords = tokens.clone();
        int[] sortedIndexes = new int[tokenCount];
        for (int i = 0; i < tokenCount; i++) {
            sortedIndexes[i] = i;
        }
        sortOccurrences(sortedWords, sortedIndexes);

        int distinctCount = 0;
        for (int i = 0; i < tokenCount; i++) {
            if (i == 0 || !sortedWords[i].equals(sortedWords[i - 1])) {
                distinctCount++;
            }
        }

        String[] occurrenceWords = new String[distinctCount];
        int[][] occurrenceIndexes = new int[distinctCount][];
        int group = 0;
        int start = 0;
        while (start < tokenCount) {
            int end = start + 1;
            while (end < tokenCount && sortedWords[start].equals(sortedWords[end])) {
                end++;
            }

            occurrenceWords[group] = sortedWords[start];
            int[] indexes = new int[end - start];
            for (int i = start; i < end; i++) {
                indexes[i - start] = sortedIndexes[i];
            }
            occurrenceIndexes[group] = indexes;
            group++;
            start = end;
        }

        return new Context(tokens, occurrenceWords, occurrenceIndexes);
    }

    private static String normalizeLetters(String value, boolean allowEmpty) {
        if (value == null || (!allowEmpty && value.length() == 0)) {
            throw new IllegalArgumentException("Invalid letters");
        }

        char[] normalized = new char[value.length()];
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!isAsciiLetter(c)) {
                throw new IllegalArgumentException("Invalid letters");
            }
            normalized[i] = lowerAscii(c);
        }
        return new String(normalized);
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static char lowerAscii(char c) {
        if (c >= 'A' && c <= 'Z') {
            return (char) (c + ('a' - 'A'));
        }
        return c;
    }

    private static int lowerBound(String[] words, String target) {
        int low = 0;
        int high = words.length;
        while (low < high) {
            int middle = low + (high - low) / 2;
            if (words[middle].compareTo(target) < 0) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }

    private static boolean contains(String[] words, String target) {
        int index = lowerBound(words, target);
        return index < words.length && words[index].equals(target);
    }

    private static void sortStrings(String[] words, boolean matchesOrder) {
        if (words.length > 1) {
            mergeSortStrings(words, new String[words.length], 0, words.length, matchesOrder);
        }
    }

    private static void mergeSortStrings(
            String[] words, String[] temporary, int from, int to,
            boolean matchesOrder) {
        if (to - from <= 1) {
            return;
        }
        int middle = from + (to - from) / 2;
        mergeSortStrings(words, temporary, from, middle, matchesOrder);
        mergeSortStrings(words, temporary, middle, to, matchesOrder);

        int left = from;
        int right = middle;
        int output = from;
        while (left < middle && right < to) {
            if (compareWords(words[left], words[right], matchesOrder) <= 0) {
                temporary[output++] = words[left++];
            } else {
                temporary[output++] = words[right++];
            }
        }
        while (left < middle) {
            temporary[output++] = words[left++];
        }
        while (right < to) {
            temporary[output++] = words[right++];
        }
        for (int i = from; i < to; i++) {
            words[i] = temporary[i];
        }
    }

    private static int compareWords(String left, String right, boolean matchesOrder) {
        if (matchesOrder && left.length() != right.length()) {
            return left.length() > right.length() ? -1 : 1;
        }
        return left.compareTo(right);
    }

    private static void sortOccurrences(String[] words, int[] indexes) {
        if (words.length > 1) {
            mergeSortOccurrences(
                    words, indexes, new String[words.length],
                    new int[indexes.length], 0, words.length);
        }
    }

    private static void mergeSortOccurrences(
            String[] words, int[] indexes, String[] temporaryWords,
            int[] temporaryIndexes, int from, int to) {
        if (to - from <= 1) {
            return;
        }
        int middle = from + (to - from) / 2;
        mergeSortOccurrences(
                words, indexes, temporaryWords, temporaryIndexes, from, middle);
        mergeSortOccurrences(
                words, indexes, temporaryWords, temporaryIndexes, middle, to);

        int left = from;
        int right = middle;
        int output = from;
        while (left < middle && right < to) {
            int source;
            if (words[left].compareTo(words[right]) <= 0) {
                source = left++;
            } else {
                source = right++;
            }
            temporaryWords[output] = words[source];
            temporaryIndexes[output++] = indexes[source];
        }
        while (left < middle) {
            temporaryWords[output] = words[left];
            temporaryIndexes[output++] = indexes[left++];
        }
        while (right < to) {
            temporaryWords[output] = words[right];
            temporaryIndexes[output++] = indexes[right++];
        }
        for (int i = from; i < to; i++) {
            words[i] = temporaryWords[i];
            indexes[i] = temporaryIndexes[i];
        }
    }
}

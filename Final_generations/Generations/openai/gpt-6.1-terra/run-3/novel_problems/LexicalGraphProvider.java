@LexicalGraphProvider.ThreadSafe
public class LexicalGraphProvider {
    @interface ThreadSafe {}

    private final Object stateMonitor = new Object();

    private Vocabulary vocabulary = new Vocabulary(new String[0]);
    private Context context = new Context(
            new String[0], new String[0], new int[0][]);
    private long vocabularyRevision = 0;
    private long contextGeneration = 0;

    /**
     * Replaces the vocabulary. Each successful replacement advances the
     * vocabulary revision, including replacements with equivalent contents.
     */
    public void replaceVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("Vocabulary must not be null");
        }

        String[] prepared = new String[words.length];
        for (int i = 0; i < words.length; i++) {
            prepared[i] = normalizeLetters(words[i], false);
        }

        sortStrings(prepared, false);

        int distinctCount = 0;
        for (int i = 0; i < prepared.length; i++) {
            if (distinctCount == 0
                    || !prepared[i].equals(prepared[distinctCount - 1])) {
                prepared[distinctCount++] = prepared[i];
            }
        }

        String[] distinct = new String[distinctCount];
        for (int i = 0; i < distinctCount; i++) {
            distinct[i] = prepared[i];
        }
        Vocabulary replacement = new Vocabulary(distinct);

        synchronized (stateMonitor) {
            if (vocabularyRevision == 9223372036854775807L) {
                throw new IllegalStateException("Vocabulary revision overflow");
            }
            vocabulary = replacement;
            vocabularyRevision++;
        }
    }

    /**
     * Replaces the context. Each successful replacement advances the
     * context generation, including replacements with equivalent contents.
     */
    public void setContext(String sentence) {
        if (sentence == null) {
            throw new IllegalArgumentException("Sentence must not be null");
        }

        Context replacement = prepareContext(sentence);

        synchronized (stateMonitor) {
            if (contextGeneration == 9223372036854775807L) {
                throw new IllegalStateException("Context generation overflow");
            }
            context = replacement;
            contextGeneration++;
        }
    }

    /**
     * Captures both components and their versions at one instant.
     */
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

    /**
     * Returns a detached snapshot of one atomically captured state.
     */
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

        /**
         * Returns distinct matching words, ordered by decreasing length and
         * then ascending lexical order.
         */
        public String[] findMatches(String prefix) {
            String normalized = normalizeLetters(prefix, true);
            String[] words = vocabulary.words;
            int start = lowerBound(words, normalized);
            int end = start;

            while (end < words.length && words[end].startsWith(normalized)) {
                end++;
            }

            int count = 0;
            for (int i = start; i < end; i++) {
                if (contains(context.occurrenceWords, words[i])) {
                    count++;
                }
            }

            String[] matches = new String[count];
            int destination = 0;
            for (int i = start; i < end; i++) {
                if (contains(context.occurrenceWords, words[i])) {
                    matches[destination++] = words[i];
                }
            }

            sortStrings(matches, true);
            return matches;
        }

        /**
         * Returns the indexes of all later tokens present in the vocabulary.
         */
        public int[] dependencies(int tokenIndex) {
            String[] tokens = context.tokens;
            if (tokenIndex < 0 || tokenIndex >= tokens.length) {
                throw new IllegalArgumentException("Invalid token index");
            }

            int count = 0;
            for (int i = tokenIndex + 1; i < tokens.length; i++) {
                if (contains(vocabulary.words, tokens[i])) {
                    count++;
                }
            }

            int[] result = new int[count];
            int destination = 0;
            for (int i = tokenIndex + 1; i < tokens.length; i++) {
                if (contains(vocabulary.words, tokens[i])) {
                    result[destination++] = i;
                }
            }
            return result;
        }

        public Snapshot snapshot() {
            return makeSnapshot(
                    vocabulary, context,
                    vocabularyRevision, contextGeneration);
        }
    }

    /**
     * Arrays in a snapshot belong to that snapshot and are detached from
     * the provider and all sessions. occurrenceWords[i] corresponds to
     * occurrenceIndexes[i]. Vocabulary and occurrence words are lexical.
     */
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
    }

    private static final class Vocabulary {
        final String[] words;

        Vocabulary(String[] words) {
            this.words = words;
        }
    }

    private static final class Context {
        final String[] tokens;
        final String[] occurrenceWords;
        final int[][] occurrenceIndexes;

        Context(String[] tokens, String[] occurrenceWords,
                int[][] occurrenceIndexes) {
            this.tokens = tokens;
            this.occurrenceWords = occurrenceWords;
            this.occurrenceIndexes = occurrenceIndexes;
        }
    }

    private static Snapshot makeSnapshot(
            Vocabulary vocabulary,
            Context context,
            long vocabularyRevision,
            long contextGeneration) {
        String[] wordsCopy = vocabulary.words.clone();
        String[] tokensCopy = context.tokens.clone();
        String[] occurrenceWordsCopy = context.occurrenceWords.clone();
        int[][] occurrenceIndexesCopy = new int[context.occurrenceIndexes.length][];

        for (int i = 0; i < occurrenceIndexesCopy.length; i++) {
            occurrenceIndexesCopy[i] = context.occurrenceIndexes[i].clone();
        }

        return new Snapshot(
                wordsCopy, tokensCopy, occurrenceWordsCopy,
                occurrenceIndexesCopy, vocabularyRevision, contextGeneration);
    }

    private static Context prepareContext(String sentence) {
        int tokenCount = 0;
        int position = 0;

        while (position < sentence.length()) {
            if (!isAsciiLetter(sentence.charAt(position))) {
                position++;
            } else {
                tokenCount++;
                do {
                    position++;
                } while (position < sentence.length()
                        && isAsciiLetter(sentence.charAt(position)));
            }
        }

        String[] tokens = new String[tokenCount];
        int tokenPosition = 0;
        position = 0;

        while (position < sentence.length()) {
            if (!isAsciiLetter(sentence.charAt(position))) {
                position++;
            } else {
                int start = position;
                do {
                    position++;
                } while (position < sentence.length()
                        && isAsciiLetter(sentence.charAt(position)));

                char[] characters = new char[position - start];
                for (int i = 0; i < characters.length; i++) {
                    characters[i] = asciiLowercase(sentence.charAt(start + i));
                }
                tokens[tokenPosition++] = new String(characters);
            }
        }

        int[] orderedIndexes = new int[tokenCount];
        for (int i = 0; i < tokenCount; i++) {
            orderedIndexes[i] = i;
        }
        if (tokenCount > 1) {
            int[] temporary = new int[tokenCount];
            sortTokenIndexes(orderedIndexes, temporary, tokens, 0, tokenCount);
        }

        int distinctCount = 0;
        for (int i = 0; i < tokenCount; i++) {
            if (i == 0 || !tokens[orderedIndexes[i]]
                    .equals(tokens[orderedIndexes[i - 1]])) {
                distinctCount++;
            }
        }

        String[] occurrenceWords = new String[distinctCount];
        int[][] occurrenceIndexes = new int[distinctCount][];
        int group = 0;
        int start = 0;

        while (start < tokenCount) {
            String word = tokens[orderedIndexes[start]];
            int end = start + 1;
            while (end < tokenCount
                    && word.equals(tokens[orderedIndexes[end]])) {
                end++;
            }

            occurrenceWords[group] = word;
            int[] indexes = new int[end - start];
            for (int i = start; i < end; i++) {
                indexes[i - start] = orderedIndexes[i];
            }
            occurrenceIndexes[group] = indexes;
            group++;
            start = end;
        }

        return new Context(tokens, occurrenceWords, occurrenceIndexes);
    }

    private static String normalizeLetters(String value, boolean allowEmpty) {
        if (value == null || (!allowEmpty && value.length() == 0)) {
            throw new IllegalArgumentException("Invalid letter string");
        }

        char[] normalized = new char[value.length()];
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!isAsciiLetter(c)) {
                throw new IllegalArgumentException("Invalid letter string");
            }
            normalized[i] = asciiLowercase(c);
        }
        return new String(normalized);
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static char asciiLowercase(char c) {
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

    private static boolean contains(String[] sortedWords, String word) {
        int index = lowerBound(sortedWords, word);
        return index < sortedWords.length && sortedWords[index].equals(word);
    }

    private static void sortStrings(String[] values, boolean matchOrder) {
        if (values.length > 1) {
            String[] temporary = new String[values.length];
            mergeSortStrings(values, temporary, 0, values.length, matchOrder);
        }
    }

    private static void mergeSortStrings(
            String[] values, String[] temporary,
            int from, int to, boolean matchOrder) {
        if (to - from <= 1) {
            return;
        }

        int middle = from + (to - from) / 2;
        mergeSortStrings(values, temporary, from, middle, matchOrder);
        mergeSortStrings(values, temporary, middle, to, matchOrder);

        int left = from;
        int right = middle;
        int destination = from;
        while (left < middle && right < to) {
            if (compareStrings(values[left], values[right], matchOrder) <= 0) {
                temporary[destination++] = values[left++];
            } else {
                temporary[destination++] = values[right++];
            }
        }
        while (left < middle) {
            temporary[destination++] = values[left++];
        }
        while (right < to) {
            temporary[destination++] = values[right++];
        }
        for (int i = from; i < to; i++) {
            values[i] = temporary[i];
        }
    }

    private static int compareStrings(String first, String second,
                                      boolean matchOrder) {
        if (matchOrder && first.length() != second.length()) {
            return first.length() > second.length() ? -1 : 1;
        }
        return first.compareTo(second);
    }

    /**
     * Stable sorting preserves increasing indexes within each word group.
     */
    private static void sortTokenIndexes(
            int[] indexes, int[] temporary, String[] tokens,
            int from, int to) {
        if (to - from <= 1) {
            return;
        }

        int middle = from + (to - from) / 2;
        sortTokenIndexes(indexes, temporary, tokens, from, middle);
        sortTokenIndexes(indexes, temporary, tokens, middle, to);

        int left = from;
        int right = middle;
        int destination = from;
        while (left < middle && right < to) {
            if (tokens[indexes[left]].compareTo(tokens[indexes[right]]) <= 0) {
                temporary[destination++] = indexes[left++];
            } else {
                temporary[destination++] = indexes[right++];
            }
        }
        while (left < middle) {
            temporary[destination++] = indexes[left++];
        }
        while (right < to) {
            temporary[destination++] = indexes[right++];
        }
        for (int i = from; i < to; i++) {
            indexes[i] = temporary[i];
        }
    }
}

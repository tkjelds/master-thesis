@LexicalGraphProvider.ThreadSafe
public class LexicalGraphProvider {
    @interface ThreadSafe {}

    private final Object stateMonitor = new Object();
    private State state = new State(new String[0], new String[0],
            new String[0], new int[0][], 0L, 0L);

    public void replaceVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("words must not be null");
        }

        String[] copiedWords = words.clone();
        String[] vocabulary = prepareVocabulary(copiedWords);

        synchronized (stateMonitor) {
            if (state.vocabularyRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("Vocabulary revision overflow");
            }
            state = new State(vocabulary, state.tokens, state.occurrenceWords,
                    state.occurrenceIndexes, state.vocabularyRevision + 1,
                    state.contextGeneration);
        }
    }

    public void setContext(String sentence) {
        if (sentence == null) {
            throw new IllegalArgumentException("sentence must not be null");
        }

        String[] tokens = tokenize(sentence);
        Occurrences occurrences = prepareOccurrences(tokens);

        synchronized (stateMonitor) {
            if (state.contextGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("Context generation overflow");
            }
            state = new State(state.vocabulary, tokens, occurrences.words,
                    occurrences.indexes, state.vocabularyRevision,
                    state.contextGeneration + 1);
        }
    }

    public Session openSession() {
        State captured;
        synchronized (stateMonitor) {
            captured = state;
        }
        return new Session(captured);
    }

    public Snapshot snapshot() {
        State captured;
        synchronized (stateMonitor) {
            captured = state;
        }
        return new Snapshot(captured);
    }

    public final class Session {
        private final State pinnedState;

        private Session(State pinnedState) {
            this.pinnedState = pinnedState;
        }

        public String[] findMatches(String prefix) {
            String normalizedPrefix = normalizePrefix(prefix);
            String[] matches = new String[pinnedState.vocabulary.length];
            int count = 0;

            for (String word : pinnedState.vocabulary) {
                if (word.startsWith(normalizedPrefix)
                        && findWord(pinnedState.occurrenceWords, word) >= 0) {
                    matches[count++] = word;
                }
            }

            String[] result = new String[count];
            for (int i = 0; i < count; i++) {
                result[i] = matches[i];
            }
            sortMatches(result);
            return result;
        }

        public int[] dependencies(int tokenIndex) {
            if (tokenIndex < 0 || tokenIndex >= pinnedState.tokens.length) {
                throw new IllegalArgumentException("Invalid token index");
            }

            int[] result = new int[pinnedState.tokens.length - tokenIndex - 1];
            int count = 0;
            for (int i = tokenIndex + 1; i < pinnedState.tokens.length; i++) {
                if (findWord(pinnedState.vocabulary, pinnedState.tokens[i]) >= 0) {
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
            return new Snapshot(pinnedState);
        }
    }

    public static final class Snapshot {
        private final String[] vocabulary;
        private final String[] tokens;
        private final String[] occurrenceWords;
        private final int[][] occurrenceIndexes;
        private final long vocabularyRevision;
        private final long contextGeneration;

        private Snapshot(State state) {
            vocabulary = copyStrings(state.vocabulary);
            tokens = copyStrings(state.tokens);
            occurrenceWords = copyStrings(state.occurrenceWords);
            occurrenceIndexes = copyInts(state.occurrenceIndexes);
            vocabularyRevision = state.vocabularyRevision;
            contextGeneration = state.contextGeneration;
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
            return copyInts(occurrenceIndexes);
        }

        public long vocabularyRevision() {
            return vocabularyRevision;
        }

        public long contextGeneration() {
            return contextGeneration;
        }
    }

    private static final class State {
        private final String[] vocabulary;
        private final String[] tokens;
        private final String[] occurrenceWords;
        private final int[][] occurrenceIndexes;
        private final long vocabularyRevision;
        private final long contextGeneration;

        private State(String[] vocabulary, String[] tokens,
                      String[] occurrenceWords, int[][] occurrenceIndexes,
                      long vocabularyRevision, long contextGeneration) {
            this.vocabulary = vocabulary;
            this.tokens = tokens;
            this.occurrenceWords = occurrenceWords;
            this.occurrenceIndexes = occurrenceIndexes;
            this.vocabularyRevision = vocabularyRevision;
            this.contextGeneration = contextGeneration;
        }
    }

    private static final class Occurrences {
        private final String[] words;
        private final int[][] indexes;

        private Occurrences(String[] words, int[][] indexes) {
            this.words = words;
            this.indexes = indexes;
        }
    }

    private static String[] prepareVocabulary(String[] words) {
        String[] normalized = new String[words.length];
        for (int i = 0; i < words.length; i++) {
            String word = words[i];
            if (word == null || word.length() == 0) {
                throw new IllegalArgumentException("Vocabulary words must be nonempty");
            }
            normalized[i] = normalizeLetters(word, "Invalid vocabulary word");
        }

        sortStrings(normalized);
        int uniqueCount = 0;
        for (String word : normalized) {
            if (uniqueCount == 0 || !word.equals(normalized[uniqueCount - 1])) {
                normalized[uniqueCount++] = word;
            }
        }

        String[] vocabulary = new String[uniqueCount];
        for (int i = 0; i < uniqueCount; i++) {
            vocabulary[i] = normalized[i];
        }
        return vocabulary;
    }

    private static String[] tokenize(String sentence) {
        int count = 0;
        boolean inToken = false;
        for (int i = 0; i < sentence.length(); i++) {
            if (isAsciiLetter(sentence.charAt(i))) {
                if (!inToken) {
                    count++;
                    inToken = true;
                }
            } else {
                inToken = false;
            }
        }

        String[] tokens = new String[count];
        int tokenIndex = 0;
        int start = -1;
        for (int i = 0; i <= sentence.length(); i++) {
            boolean letter = i < sentence.length()
                    && isAsciiLetter(sentence.charAt(i));
            if (letter && start < 0) {
                start = i;
            } else if (!letter && start >= 0) {
                StringBuilder token = new StringBuilder(i - start);
                for (int j = start; j < i; j++) {
                    token.append(toLowerAscii(sentence.charAt(j)));
                }
                tokens[tokenIndex++] = token.toString();
                start = -1;
            }
        }
        return tokens;
    }

    private static Occurrences prepareOccurrences(String[] tokens) {
        String[] sortedWords = copyStrings(tokens);
        sortStrings(sortedWords);

        int uniqueCount = 0;
        for (String word : sortedWords) {
            if (uniqueCount == 0 || !word.equals(sortedWords[uniqueCount - 1])) {
                sortedWords[uniqueCount++] = word;
            }
        }

        String[] words = new String[uniqueCount];
        for (int i = 0; i < uniqueCount; i++) {
            words[i] = sortedWords[i];
        }

        int[] counts = new int[uniqueCount];
        for (String token : tokens) {
            counts[findWord(words, token)]++;
        }

        int[][] indexes = new int[uniqueCount][];
        int[] positions = new int[uniqueCount];
        for (int i = 0; i < uniqueCount; i++) {
            indexes[i] = new int[counts[i]];
        }
        for (int i = 0; i < tokens.length; i++) {
            int wordIndex = findWord(words, tokens[i]);
            indexes[wordIndex][positions[wordIndex]++] = i;
        }
        return new Occurrences(words, indexes);
    }

    private static String normalizePrefix(String prefix) {
        if (prefix == null) {
            throw new IllegalArgumentException("Prefix must not be null");
        }
        return normalizeLetters(prefix, "Invalid prefix");
    }

    private static String normalizeLetters(String value, String errorMessage) {
        StringBuilder normalized = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (!isAsciiLetter(character)) {
                throw new IllegalArgumentException(errorMessage);
            }
            normalized.append(toLowerAscii(character));
        }
        return normalized.toString();
    }

    private static boolean isAsciiLetter(char character) {
        return (character >= 'A' && character <= 'Z')
                || (character >= 'a' && character <= 'z');
    }

    private static char toLowerAscii(char character) {
        if (character >= 'A' && character <= 'Z') {
            return (char) (character + ('a' - 'A'));
        }
        return character;
    }

    private static int findWord(String[] words, String target) {
        int low = 0;
        int high = words.length - 1;
        while (low <= high) {
            int middle = low + (high - low) / 2;
            int comparison = words[middle].compareTo(target);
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

    private static String[] copyStrings(String[] source) {
        String[] copy = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static int[][] copyInts(int[][] source) {
        int[][] copy = new int[source.length][];
        for (int i = 0; i < source.length; i++) {
            copy[i] = new int[source[i].length];
            for (int j = 0; j < source[i].length; j++) {
                copy[i][j] = source[i][j];
            }
        }
        return copy;
    }

    private static void sortStrings(String[] values) {
        if (values.length < 2) {
            return;
        }
        String[] temporary = new String[values.length];
        mergeSortStrings(values, temporary, 0, values.length);
    }

    private static void mergeSortStrings(String[] values, String[] temporary,
                                         int start, int end) {
        if (end - start < 2) {
            return;
        }
        int middle = start + (end - start) / 2;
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

    private static void mergeSortMatches(String[] values, String[] temporary,
                                         int start, int end) {
        if (end - start < 2) {
            return;
        }
        int middle = start + (end - start) / 2;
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

    private static int compareMatches(String first, String second) {
        if (first.length() != second.length()) {
            return first.length() > second.length() ? -1 : 1;
        }
        return first.compareTo(second);
    }
}

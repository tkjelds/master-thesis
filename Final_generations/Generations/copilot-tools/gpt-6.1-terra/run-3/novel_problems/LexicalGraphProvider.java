@LexicalGraphProvider.ThreadSafe
public final class LexicalGraphProvider {
    @interface ThreadSafe {}

    private final Object stateMonitor = new Object();
    private Vocabulary vocabulary = new Vocabulary(new String[0]);
    private Context context = new Context(
            new String[0], new String[0], new int[0][]);
    private long vocabularyRevision;
    private long contextGeneration;

    public void replaceVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("words must not be null");
        }

        String[] input = words.clone();
        for (int i = 0; i < input.length; i++) {
            input[i] = normalizeLetters(input[i], false);
        }
        sort(input, false);

        int uniqueCount = 0;
        for (int i = 0; i < input.length; i++) {
            if (i == 0 || !input[i].equals(input[i - 1])) {
                uniqueCount++;
            }
        }

        String[] unique = new String[uniqueCount];
        int next = 0;
        for (int i = 0; i < input.length; i++) {
            if (i == 0 || !input[i].equals(input[i - 1])) {
                unique[next++] = input[i];
            }
        }
        Vocabulary prepared = new Vocabulary(unique);

        synchronized (stateMonitor) {
            if (vocabularyRevision == 0x7fffffffffffffffL) {
                throw new IllegalStateException("vocabulary revision overflow");
            }
            vocabulary = prepared;
            vocabularyRevision++;
        }
    }

    public void setContext(String sentence) {
        if (sentence == null) {
            throw new IllegalArgumentException("sentence must not be null");
        }

        String[] tokens = tokenize(sentence);
        String[] sortedTokens = tokens.clone();
        sort(sortedTokens, false);

        int uniqueCount = 0;
        for (int i = 0; i < sortedTokens.length; i++) {
            if (i == 0 || !sortedTokens[i].equals(sortedTokens[i - 1])) {
                uniqueCount++;
            }
        }

        String[] occurrenceWords = new String[uniqueCount];
        int[] counts = new int[uniqueCount];
        int wordIndex = -1;
        for (int i = 0; i < sortedTokens.length; i++) {
            if (i == 0 || !sortedTokens[i].equals(sortedTokens[i - 1])) {
                occurrenceWords[++wordIndex] = sortedTokens[i];
            }
            counts[wordIndex]++;
        }

        int[][] occurrences = new int[uniqueCount][];
        for (int i = 0; i < uniqueCount; i++) {
            occurrences[i] = new int[counts[i]];
            counts[i] = 0;
        }
        for (int i = 0; i < tokens.length; i++) {
            int index = binarySearch(occurrenceWords, tokens[i]);
            occurrences[index][counts[index]++] = i;
        }
        Context prepared = new Context(tokens, occurrenceWords, occurrences);

        synchronized (stateMonitor) {
            if (contextGeneration == 0x7fffffffffffffffL) {
                throw new IllegalStateException("context generation overflow");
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
            String normalized = normalizeLetters(prefix, true);
            String[] words = vocabulary.words;
            int start = lowerBound(words, normalized);
            int end = start;
            int count = 0;

            while (end < words.length && words[end].startsWith(normalized)) {
                if (binarySearch(context.occurrenceWords, words[end]) >= 0) {
                    count++;
                }
                end++;
            }

            String[] matches = new String[count];
            int next = 0;
            for (int i = start; i < end; i++) {
                if (binarySearch(context.occurrenceWords, words[i]) >= 0) {
                    matches[next++] = words[i];
                }
            }
            sort(matches, true);
            return matches;
        }

        public int[] dependencies(int tokenIndex) {
            if (tokenIndex < 0 || tokenIndex >= context.tokens.length) {
                throw new IllegalArgumentException("invalid token index");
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
                    vocabulary, context, vocabularyRevision, contextGeneration);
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
                Vocabulary vocabulary, Context context,
                long vocabularyRevision, long contextGeneration) {
            this.vocabulary = vocabulary.words.clone();
            this.tokens = context.tokens.clone();
            this.occurrenceWords = context.occurrenceWords.clone();
            this.occurrenceIndexes = copyIndexes(context.occurrences);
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
        private final int[][] occurrences;

        private Context(
                String[] tokens, String[] occurrenceWords, int[][] occurrences) {
            this.tokens = tokens;
            this.occurrenceWords = occurrenceWords;
            this.occurrences = occurrences;
        }
    }

    private static int[][] copyIndexes(int[][] indexes) {
        int[][] copy = new int[indexes.length][];
        for (int i = 0; i < indexes.length; i++) {
            copy[i] = indexes[i].clone();
        }
        return copy;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static char lowercase(char c) {
        return c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c;
    }

    private static String normalizeLetters(String value, boolean allowEmpty) {
        if (value == null || (!allowEmpty && value.length() == 0)) {
            throw new IllegalArgumentException("invalid letter string");
        }
        char[] normalized = new char[value.length()];
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!isAsciiLetter(c)) {
                throw new IllegalArgumentException("invalid letter string");
            }
            normalized[i] = lowercase(c);
        }
        return new String(normalized);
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
        int next = 0;
        int position = 0;
        while (position < sentence.length()) {
            if (!isAsciiLetter(sentence.charAt(position))) {
                position++;
                continue;
            }

            int start = position;
            while (position < sentence.length()
                    && isAsciiLetter(sentence.charAt(position))) {
                position++;
            }
            char[] token = new char[position - start];
            for (int i = 0; i < token.length; i++) {
                token[i] = lowercase(sentence.charAt(start + i));
            }
            tokens[next++] = new String(token);
        }
        return tokens;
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

    private static int binarySearch(String[] words, String target) {
        int index = lowerBound(words, target);
        return index < words.length && words[index].equals(target) ? index : -1;
    }

    private static void sort(String[] words, boolean matchOrder) {
        if (words.length > 1) {
            mergeSort(words, new String[words.length], 0, words.length, matchOrder);
        }
    }

    private static void mergeSort(
            String[] words, String[] temporary, int start, int end,
            boolean matchOrder) {
        if (end - start <= 1) {
            return;
        }
        int middle = start + (end - start) / 2;
        mergeSort(words, temporary, start, middle, matchOrder);
        mergeSort(words, temporary, middle, end, matchOrder);

        int left = start;
        int right = middle;
        int next = start;
        while (left < middle && right < end) {
            if (compare(words[left], words[right], matchOrder) <= 0) {
                temporary[next++] = words[left++];
            } else {
                temporary[next++] = words[right++];
            }
        }
        while (left < middle) {
            temporary[next++] = words[left++];
        }
        while (right < end) {
            temporary[next++] = words[right++];
        }
        for (int i = start; i < end; i++) {
            words[i] = temporary[i];
        }
    }

    private static int compare(String left, String right, boolean matchOrder) {
        if (matchOrder && left.length() != right.length()) {
            return left.length() > right.length() ? -1 : 1;
        }
        return left.compareTo(right);
    }
}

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

        String[] copy = words.clone();
        for (int i = 0; i < copy.length; i++) {
            copy[i] = normalizeLetters(copy[i], false);
        }
        sort(copy, false);

        int uniqueCount = 0;
        for (int i = 0; i < copy.length; i++) {
            if (i == 0 || !copy[i].equals(copy[i - 1])) {
                uniqueCount++;
            }
        }

        String[] unique = new String[uniqueCount];
        int position = 0;
        for (int i = 0; i < copy.length; i++) {
            if (i == 0 || !copy[i].equals(copy[i - 1])) {
                unique[position++] = copy[i];
            }
        }
        Vocabulary prepared = new Vocabulary(unique);

        synchronized (stateMonitor) {
            if (vocabularyRevision == 9223372036854775807L) {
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
            if (contextGeneration == 9223372036854775807L) {
                throw new IllegalStateException("Context generation overflow");
            }
            context = prepared;
            contextGeneration++;
        }
    }

    public Session openSession() {
        synchronized (stateMonitor) {
            return new Session(vocabulary, context, vocabularyRevision, contextGeneration);
        }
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
            String normalized = normalizeLetters(prefix, true);
            String[] words = vocabulary.words;
            int start = lowerBound(words, normalized);
            int end = start;
            while (end < words.length && words[end].startsWith(normalized)) {
                end++;
            }

            String[] matches = new String[end - start];
            int count = 0;
            for (int i = start; i < end; i++) {
                if (contains(context.occurrenceWords, words[i])) {
                    matches[count++] = words[i];
                }
            }

            String[] result = new String[count];
            for (int i = 0; i < count; i++) {
                result[i] = matches[i];
            }
            sort(result, true);
            return result;
        }

        public int[] dependencies(int tokenIndex) {
            if (tokenIndex < 0 || tokenIndex >= context.tokens.length) {
                throw new IllegalArgumentException("Invalid token index");
            }

            int count = 0;
            for (int i = tokenIndex + 1; i < context.tokens.length; i++) {
                if (contains(vocabulary.words, context.tokens[i])) {
                    count++;
                }
            }

            int[] result = new int[count];
            int position = 0;
            for (int i = tokenIndex + 1; i < context.tokens.length; i++) {
                if (contains(vocabulary.words, context.tokens[i])) {
                    result[position++] = i;
                }
            }
            return result;
        }

        public Snapshot snapshot() {
            String[] words = vocabulary.words.clone();
            String[] tokens = context.tokens.clone();
            String[] occurrenceWords = context.occurrenceWords.clone();
            int[][] occurrenceIndexes = new int[context.occurrenceIndexes.length][];
            for (int i = 0; i < occurrenceIndexes.length; i++) {
                occurrenceIndexes[i] = context.occurrenceIndexes[i].clone();
            }
            return new Snapshot(
                    words, tokens, occurrenceWords, occurrenceIndexes,
                    vocabularyRevision, contextGeneration);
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
        int i = 0;
        while (i < sentence.length()) {
            if (!isLetter(sentence.charAt(i))) {
                i++;
            } else {
                tokenCount++;
                while (i < sentence.length() && isLetter(sentence.charAt(i))) {
                    i++;
                }
            }
        }

        String[] tokens = new String[tokenCount];
        int tokenPosition = 0;
        i = 0;
        while (i < sentence.length()) {
            if (!isLetter(sentence.charAt(i))) {
                i++;
            } else {
                int start = i;
                while (i < sentence.length() && isLetter(sentence.charAt(i))) {
                    i++;
                }
                char[] letters = new char[i - start];
                for (int j = 0; j < letters.length; j++) {
                    letters[j] = lowerAscii(sentence.charAt(start + j));
                }
                tokens[tokenPosition++] = new String(letters);
            }
        }

        String[] sorted = tokens.clone();
        sort(sorted, false);
        int uniqueCount = 0;
        for (i = 0; i < sorted.length; i++) {
            if (i == 0 || !sorted[i].equals(sorted[i - 1])) {
                uniqueCount++;
            }
        }

        String[] occurrenceWords = new String[uniqueCount];
        int position = 0;
        for (i = 0; i < sorted.length; i++) {
            if (i == 0 || !sorted[i].equals(sorted[i - 1])) {
                occurrenceWords[position++] = sorted[i];
            }
        }

        int[] counts = new int[uniqueCount];
        for (i = 0; i < tokens.length; i++) {
            counts[lowerBound(occurrenceWords, tokens[i])]++;
        }
        int[][] occurrenceIndexes = new int[uniqueCount][];
        for (i = 0; i < uniqueCount; i++) {
            occurrenceIndexes[i] = new int[counts[i]];
            counts[i] = 0;
        }
        for (i = 0; i < tokens.length; i++) {
            int wordIndex = lowerBound(occurrenceWords, tokens[i]);
            occurrenceIndexes[wordIndex][counts[wordIndex]++] = i;
        }
        return new Context(tokens, occurrenceWords, occurrenceIndexes);
    }

    private static String normalizeLetters(String value, boolean allowEmpty) {
        if (value == null || (!allowEmpty && value.length() == 0)) {
            throw new IllegalArgumentException("Invalid letter string");
        }
        char[] normalized = new char[value.length()];
        for (int i = 0; i < normalized.length; i++) {
            char c = value.charAt(i);
            if (!isLetter(c)) {
                throw new IllegalArgumentException("Invalid letter string");
            }
            normalized[i] = lowerAscii(c);
        }
        return new String(normalized);
    }

    private static boolean isLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static char lowerAscii(char c) {
        return c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c;
    }

    private static boolean contains(String[] sorted, String value) {
        int index = lowerBound(sorted, value);
        return index < sorted.length && sorted[index].equals(value);
    }

    private static int lowerBound(String[] sorted, String value) {
        int low = 0;
        int high = sorted.length;
        while (low < high) {
            int middle = low + (high - low) / 2;
            if (sorted[middle].compareTo(value) < 0) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }

    private static void sort(String[] values, boolean lengthFirst) {
        if (values.length > 1) {
            mergeSort(values, new String[values.length], 0, values.length, lengthFirst);
        }
    }

    private static void mergeSort(
            String[] values, String[] scratch, int start, int end, boolean lengthFirst) {
        if (end - start <= 1) {
            return;
        }
        int middle = start + (end - start) / 2;
        mergeSort(values, scratch, start, middle, lengthFirst);
        mergeSort(values, scratch, middle, end, lengthFirst);

        int left = start;
        int right = middle;
        for (int i = start; i < end; i++) {
            if (left < middle
                    && (right >= end || compare(values[left], values[right], lengthFirst) <= 0)) {
                scratch[i] = values[left++];
            } else {
                scratch[i] = values[right++];
            }
        }
        for (int i = start; i < end; i++) {
            values[i] = scratch[i];
        }
    }

    private static int compare(String left, String right, boolean lengthFirst) {
        if (lengthFirst && left.length() != right.length()) {
            return left.length() > right.length() ? -1 : 1;
        }
        return left.compareTo(right);
    }
}

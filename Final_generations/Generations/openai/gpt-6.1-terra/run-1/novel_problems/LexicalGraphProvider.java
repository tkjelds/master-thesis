@LexicalGraphProvider.ThreadSafe
public class LexicalGraphProvider {
    @interface ThreadSafe {}

    private final Object stateMonitor = new Object();

    private Vocabulary vocabulary = new Vocabulary(new String[0]);
    private Context context = new Context(
            new String[0], new String[0], new int[0][]);
    private long vocabularyRevision = 0L;
    private long contextGeneration = 0L;

    public void replaceVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("Vocabulary must not be null");
        }

        String[] input = words.clone();
        String[] normalized = new String[input.length];
        for (int i = 0; i < input.length; i++) {
            normalized[i] = normalizeLetters(input[i], false);
        }

        sortLexically(normalized);
        int distinctCount = 0;
        for (int i = 0; i < normalized.length; i++) {
            if (distinctCount == 0
                    || !normalized[i].equals(normalized[distinctCount - 1])) {
                normalized[distinctCount++] = normalized[i];
            }
        }

        String[] distinct = new String[distinctCount];
        for (int i = 0; i < distinctCount; i++) {
            distinct[i] = normalized[i];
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
            sortMatches(result);
            return result;
        }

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
            int next = 0;
            for (int i = tokenIndex + 1; i < tokens.length; i++) {
                if (contains(vocabulary.words, tokens[i])) {
                    result[next++] = i;
                }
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
     * Each snapshot owns its arrays. occurrenceWords is lexically sorted;
     * occurrenceIndexes[i] contains all indexes of occurrenceWords[i], in
     * increasing order. Modifying a snapshot does not affect the provider,
     * a session, or another snapshot.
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

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static char lowercase(char c) {
        if (c >= 'A' && c <= 'Z') {
            return (char) (c + ('a' - 'A'));
        }
        return c;
    }

    private static String normalizeLetters(String value, boolean allowEmpty) {
        if (value == null || (!allowEmpty && value.length() == 0)) {
            throw new IllegalArgumentException("Invalid letter string");
        }
        char[] chars = new char[value.length()];
        for (int i = 0; i < chars.length; i++) {
            char c = value.charAt(i);
            if (!isAsciiLetter(c)) {
                throw new IllegalArgumentException("Invalid letter string");
            }
            chars[i] = lowercase(c);
        }
        return new String(chars);
    }

    private static Context prepareContext(String sentence) {
        int tokenCount = 0;
        boolean inToken = false;
        for (int i = 0; i < sentence.length(); i++) {
            if (isAsciiLetter(sentence.charAt(i))) {
                if (!inToken) {
                    tokenCount++;
                    inToken = true;
                }
            } else {
                inToken = false;
            }
        }

        String[] tokens = new String[tokenCount];
        int tokenNumber = 0;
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
            char[] chars = new char[position - start];
            for (int i = 0; i < chars.length; i++) {
                chars[i] = lowercase(sentence.charAt(start + i));
            }
            tokens[tokenNumber++] = new String(chars);
        }

        int[] order = new int[tokenCount];
        for (int i = 0; i < tokenCount; i++) {
            order[i] = i;
        }
        sortTokenIndexes(order, tokens);

        int groupCount = 0;
        for (int i = 0; i < order.length; i++) {
            if (i == 0 || !tokens[order[i]].equals(tokens[order[i - 1]])) {
                groupCount++;
            }
        }

        String[] occurrenceWords = new String[groupCount];
        int[][] occurrenceIndexes = new int[groupCount][];
        int group = 0;
        int start = 0;
        while (start < order.length) {
            int end = start + 1;
            String word = tokens[order[start]];
            while (end < order.length && word.equals(tokens[order[end]])) {
                end++;
            }
            occurrenceWords[group] = word;
            int[] indexes = new int[end - start];
            for (int i = start; i < end; i++) {
                indexes[i - start] = order[i];
            }
            occurrenceIndexes[group] = indexes;
            group++;
            start = end;
        }

        return new Context(tokens, occurrenceWords, occurrenceIndexes);
    }

    private static int lowerBound(String[] words, String target) {
        int low = 0;
        int high = words.length;
        while (low < high) {
            int middle = low + ((high - low) >>> 1);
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

    private static void sortLexically(String[] words) {
        if (words.length > 1) {
            mergeSortStrings(words, new String[words.length], 0, words.length, false);
        }
    }

    private static void sortMatches(String[] words) {
        if (words.length > 1) {
            mergeSortStrings(words, new String[words.length], 0, words.length, true);
        }
    }

    private static int compareStrings(String left, String right, boolean matchOrder) {
        if (matchOrder && left.length() != right.length()) {
            return left.length() > right.length() ? -1 : 1;
        }
        return left.compareTo(right);
    }

    private static void mergeSortStrings(
            String[] values, String[] buffer, int from, int to,
            boolean matchOrder) {
        if (to - from <= 1) {
            return;
        }
        int middle = from + ((to - from) >>> 1);
        mergeSortStrings(values, buffer, from, middle, matchOrder);
        mergeSortStrings(values, buffer, middle, to, matchOrder);

        int left = from;
        int right = middle;
        int out = from;
        while (left < middle && right < to) {
            if (compareStrings(values[left], values[right], matchOrder) <= 0) {
                buffer[out++] = values[left++];
            } else {
                buffer[out++] = values[right++];
            }
        }
        while (left < middle) {
            buffer[out++] = values[left++];
        }
        while (right < to) {
            buffer[out++] = values[right++];
        }
        for (int i = from; i < to; i++) {
            values[i] = buffer[i];
        }
    }

    private static void sortTokenIndexes(int[] indexes, String[] tokens) {
        if (indexes.length > 1) {
            mergeSortTokenIndexes(
                    indexes, new int[indexes.length], tokens, 0, indexes.length);
        }
    }

    private static void mergeSortTokenIndexes(
            int[] indexes, int[] buffer, String[] tokens, int from, int to) {
        if (to - from <= 1) {
            return;
        }
        int middle = from + ((to - from) >>> 1);
        mergeSortTokenIndexes(indexes, buffer, tokens, from, middle);
        mergeSortTokenIndexes(indexes, buffer, tokens, middle, to);

        int left = from;
        int right = middle;
        int out = from;
        while (left < middle && right < to) {
            // Stable merging preserves increasing indexes for equal tokens.
            if (tokens[indexes[left]].compareTo(tokens[indexes[right]]) <= 0) {
                buffer[out++] = indexes[left++];
            } else {
                buffer[out++] = indexes[right++];
            }
        }
        while (left < middle) {
            buffer[out++] = indexes[left++];
        }
        while (right < to) {
            buffer[out++] = indexes[right++];
        }
        for (int i = from; i < to; i++) {
            indexes[i] = buffer[i];
        }
    }
}

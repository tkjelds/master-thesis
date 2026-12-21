@LexicalGraphProvider.ThreadSafe
public final class LexicalGraphProvider {
    @interface ThreadSafe {}

    private final Object stateMonitor = new Object();
    private Vocabulary vocabulary = new Vocabulary(new String[0]);
    private Context context = Context.empty();
    private long vocabularyRevision;
    private long contextGeneration;

    public void replaceVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("words must not be null");
        }

        String[] prepared = new String[words.length];
        for (int i = 0; i < words.length; i++) {
            prepared[i] = normalizeLetters(words[i], false);
        }
        heapSortStrings(prepared);

        int uniqueCount = 0;
        for (int i = 0; i < prepared.length; i++) {
            if (i == 0 || !prepared[i].equals(prepared[i - 1])) {
                prepared[uniqueCount++] = prepared[i];
            }
        }

        String[] uniqueWords = new String[uniqueCount];
        for (int i = 0; i < uniqueCount; i++) {
            uniqueWords[i] = prepared[i];
        }
        Vocabulary next = new Vocabulary(uniqueWords);

        synchronized (stateMonitor) {
            if (vocabularyRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("vocabulary revision overflow");
            }
            vocabulary = next;
            vocabularyRevision++;
        }
    }

    public void setContext(String sentence) {
        if (sentence == null) {
            throw new IllegalArgumentException("sentence must not be null");
        }

        Context next = Context.create(sentence);

        synchronized (stateMonitor) {
            if (contextGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("context generation overflow");
            }
            context = next;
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
            capturedVocabulary,
            capturedContext,
            capturedRevision,
            capturedGeneration
        );
    }

    public Snapshot snapshot() {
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

        return new Snapshot(
            capturedVocabulary.words,
            capturedContext.tokens,
            capturedContext.words,
            capturedContext.occurrences,
            capturedRevision,
            capturedGeneration
        );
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
            long contextGeneration
        ) {
            this.vocabulary = vocabulary;
            this.context = context;
            this.vocabularyRevision = vocabularyRevision;
            this.contextGeneration = contextGeneration;
        }

        public String[] findMatches(String prefix) {
            String normalizedPrefix = normalizeLetters(prefix, true);
            String[] matches = new String[vocabulary.words.length];
            int count = 0;

            for (String word : vocabulary.words) {
                if (startsWith(word, normalizedPrefix)
                    && context.findWord(word) >= 0) {
                    matches[count++] = word;
                }
            }

            String[] result = new String[count];
            for (int i = 0; i < count; i++) {
                result[i] = matches[i];
            }
            heapSortMatches(result);
            return result;
        }

        public int[] dependencies(int tokenIndex) {
            if (tokenIndex < 0 || tokenIndex >= context.tokens.length) {
                throw new IllegalArgumentException("invalid token index");
            }

            int count = 0;
            for (int i = tokenIndex + 1; i < context.tokens.length; i++) {
                if (vocabulary.contains(context.tokens[i])) {
                    count++;
                }
            }

            int[] result = new int[count];
            int position = 0;
            for (int i = tokenIndex + 1; i < context.tokens.length; i++) {
                if (vocabulary.contains(context.tokens[i])) {
                    result[position++] = i;
                }
            }
            return result;
        }

        public Snapshot snapshot() {
            return new Snapshot(
                vocabulary.words,
                context.tokens,
                context.words,
                context.occurrences,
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

        private boolean contains(String word) {
            int low = 0;
            int high = words.length - 1;
            while (low <= high) {
                int middle = low + (high - low) / 2;
                int comparison = words[middle].compareTo(word);
                if (comparison == 0) {
                    return true;
                }
                if (comparison < 0) {
                    low = middle + 1;
                } else {
                    high = middle - 1;
                }
            }
            return false;
        }
    }

    private static final class Context {
        private final String[] tokens;
        private final String[] words;
        private final int[][] occurrences;
        private final int[] slots;

        private Context(
            String[] tokens,
            String[] words,
            int[][] occurrences,
            int[] slots
        ) {
            this.tokens = tokens;
            this.words = words;
            this.occurrences = occurrences;
            this.slots = slots;
        }

        private static Context empty() {
            return new Context(new String[0], new String[0], new int[0][], new int[1]);
        }

        private static Context create(String sentence) {
            int tokenCount = 0;
            boolean inRun = false;
            for (int i = 0; i < sentence.length(); i++) {
                boolean letter = isAsciiLetter(sentence.charAt(i));
                if (letter && !inRun) {
                    tokenCount++;
                }
                inRun = letter;
            }

            String[] tokens = new String[tokenCount];
            int tokenPosition = 0;
            int runStart = -1;
            for (int i = 0; i <= sentence.length(); i++) {
                boolean letter = i < sentence.length()
                    && isAsciiLetter(sentence.charAt(i));
                if (letter && runStart < 0) {
                    runStart = i;
                } else if (!letter && runStart >= 0) {
                    tokens[tokenPosition++] = lowercase(
                        sentence.substring(runStart, i)
                    );
                    runStart = -1;
                }
            }

            int capacity = tableCapacity(tokenCount);
            int[] slots = new int[capacity];
            String[] temporaryWords = new String[tokenCount];
            int[] counts = new int[tokenCount];
            int uniqueCount = 0;

            for (String token : tokens) {
                int slot = findSlot(token, temporaryWords, slots);
                int entry = slots[slot] - 1;
                if (entry < 0) {
                    entry = uniqueCount++;
                    temporaryWords[entry] = token;
                    slots[slot] = entry + 1;
                }
                counts[entry]++;
            }

            String[] words = new String[uniqueCount];
            int[][] occurrences = new int[uniqueCount][];
            for (int i = 0; i < uniqueCount; i++) {
                words[i] = temporaryWords[i];
                occurrences[i] = new int[counts[i]];
            }

            int[] positions = new int[uniqueCount];
            for (int i = 0; i < tokens.length; i++) {
                int slot = findSlot(tokens[i], words, slots);
                int entry = slots[slot] - 1;
                occurrences[entry][positions[entry]++] = i;
            }

            return new Context(tokens, words, occurrences, slots);
        }

        private int findWord(String word) {
            int mask = slots.length - 1;
            int slot = hash(word) & mask;
            while (slots[slot] != 0) {
                int entry = slots[slot] - 1;
                if (words[entry].equals(word)) {
                    return entry;
                }
                slot = (slot + 1) & mask;
            }
            return -1;
        }
    }

    private static String normalizeLetters(String value, boolean allowEmpty) {
        if (value == null || (!allowEmpty && value.length() == 0)) {
            throw new IllegalArgumentException("invalid word or prefix");
        }

        char[] normalized = new char[value.length()];
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (!isAsciiLetter(character)) {
                throw new IllegalArgumentException("only ASCII letters are allowed");
            }
            normalized[i] = lowercase(character);
        }
        return new String(normalized);
    }

    private static boolean isAsciiLetter(char character) {
        return (character >= 'A' && character <= 'Z')
            || (character >= 'a' && character <= 'z');
    }

    private static char lowercase(char character) {
        return character >= 'A' && character <= 'Z'
            ? (char) (character + ('a' - 'A'))
            : character;
    }

    private static String lowercase(String value) {
        char[] result = new char[value.length()];
        for (int i = 0; i < value.length(); i++) {
            result[i] = lowercase(value.charAt(i));
        }
        return new String(result);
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

    private static int tableCapacity(int count) {
        long required = (long) count * 2L;
        if (required <= 1L) {
            return 1;
        }
        if (required > (1L << 30)) {
            throw new IllegalArgumentException("context is too large");
        }
        int capacity = 1;
        while (capacity < required) {
            capacity <<= 1;
        }
        return capacity;
    }

    private static int findSlot(String word, String[] words, int[] slots) {
        int mask = slots.length - 1;
        int slot = hash(word) & mask;
        while (slots[slot] != 0) {
            int entry = slots[slot] - 1;
            if (words[entry].equals(word)) {
                return slot;
            }
            slot = (slot + 1) & mask;
        }
        return slot;
    }

    private static int hash(String value) {
        return value.hashCode();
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
            int[] row = new int[source[i].length];
            for (int j = 0; j < source[i].length; j++) {
                row[j] = source[i][j];
            }
            copy[i] = row;
        }
        return copy;
    }

    private static void heapSortStrings(String[] values) {
        for (int start = values.length / 2 - 1; start >= 0; start--) {
            siftDownStrings(values, start, values.length);
        }
        for (int end = values.length - 1; end > 0; end--) {
            String value = values[0];
            values[0] = values[end];
            values[end] = value;
            siftDownStrings(values, 0, end);
        }
    }

    private static void siftDownStrings(String[] values, int root, int size) {
        while (root * 2 + 1 < size) {
            int child = root * 2 + 1;
            if (child + 1 < size && values[child].compareTo(values[child + 1]) < 0) {
                child++;
            }
            if (values[root].compareTo(values[child]) >= 0) {
                return;
            }
            String value = values[root];
            values[root] = values[child];
            values[child] = value;
            root = child;
        }
    }

    private static void heapSortMatches(String[] values) {
        for (int start = values.length / 2 - 1; start >= 0; start--) {
            siftDownMatches(values, start, values.length);
        }
        for (int end = values.length - 1; end > 0; end--) {
            String value = values[0];
            values[0] = values[end];
            values[end] = value;
            siftDownMatches(values, 0, end);
        }
    }

    private static void siftDownMatches(String[] values, int root, int size) {
        while (root * 2 + 1 < size) {
            int child = root * 2 + 1;
            if (child + 1 < size
                && compareMatches(values[child], values[child + 1]) < 0) {
                child++;
            }
            if (compareMatches(values[root], values[child]) >= 0) {
                return;
            }
            String value = values[root];
            values[root] = values[child];
            values[child] = value;
            root = child;
        }
    }

    private static int compareMatches(String left, String right) {
        if (left.length() != right.length()) {
            return left.length() > right.length() ? -1 : 1;
        }
        return left.compareTo(right);
    }
}

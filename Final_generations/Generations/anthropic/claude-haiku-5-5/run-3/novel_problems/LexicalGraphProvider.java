@LexicalGraphProvider.ThreadSafe
public final class LexicalGraphProvider {
    @interface ThreadSafe {}


    /*
     * Concurrency policy:
     * - All published state is immutable. Writers prepare new immutable components
     *   outside the monitor and publish them with a single reference assignment
     *   inside a short synchronized block that also advances the version counter.
     * - The commit order is the order of publication under the monitor, so versions
     *   are assigned in commit order rather than invocation order.
     * - Sessions pin the immutable vocabulary and context components current at
     *   capture time. Their queries never take the monitor and never observe a
     *   mixture of old and new components.
     * - No operation blocks waiting for another. If a version counter would overflow,
     *   the replacement is rejected with IllegalStateException before any publication.
     * - Invalid input is rejected with IllegalArgumentException before any mutation.
     */

    private final Object lock = new Object();

    // Guarded by lock. Reference reads/writes are the only shared mutable state.
    private VocabularyState vocabulary;
    private ContextState context;

    public LexicalGraphProvider() {
        vocabulary = new VocabularyState(new String[0], 0L);
        context = new ContextState(new String[0], new String[0], new int[0][], 0L);
    }

    public void replaceVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("words must not be null");
        }
        String[] normalized = new String[words.length];
        for (int i = 0; i < words.length; i++) {
            String w = words[i];
            if (w == null) {
                throw new IllegalArgumentException("vocabulary entry must not be null");
            }
            if (!isNonEmptyAsciiLetters(w)) {
                throw new IllegalArgumentException("invalid vocabulary word: " + w);
            }
            normalized[i] = toLowerAscii(w);
        }
        sortWords(normalized, false);
        int distinct = 0;
        for (int i = 0; i < normalized.length; i++) {
            if (i == 0 || !normalized[i].equals(normalized[i - 1])) {
                normalized[distinct++] = normalized[i];
            }
        }
        String[] distinctWords = new String[distinct];
        System.arraycopy(normalized, 0, distinctWords, 0, distinct);

        synchronized (lock) {
            long current = vocabulary.revision;
            if (current == Long.MAX_VALUE) {
                throw new IllegalStateException("vocabulary revision counter overflow");
            }
            vocabulary = new VocabularyState(distinctWords, current + 1L);
        }
    }

    public void setContext(String sentence) {
        if (sentence == null) {
            throw new IllegalArgumentException("sentence must not be null");
        }
        String[] tokens = tokenize(sentence);
        ContextIndex index = buildIndex(tokens);

        synchronized (lock) {
            long current = context.generation;
            if (current == Long.MAX_VALUE) {
                throw new IllegalStateException("context generation counter overflow");
            }
            context = new ContextState(tokens, index.types, index.positions, current + 1L);
        }
    }

    public Session openSession() {
        VocabularyState v;
        ContextState c;
        synchronized (lock) {
            v = vocabulary;
            c = context;
        }
        return new Session(v, c);
    }

    public Snapshot snapshot() {
        VocabularyState v;
        ContextState c;
        synchronized (lock) {
            v = vocabulary;
            c = context;
        }
        return new Snapshot(v, c);
    }

    // ------------------------------------------------------------------
    // Immutable components
    // ------------------------------------------------------------------

    private static final class VocabularyState {
        final String[] words; // sorted ascending, distinct, lowercase
        final long revision;

        VocabularyState(String[] words, long revision) {
            this.words = words;
            this.revision = revision;
        }

        boolean contains(String w) {
            return lowerBound(words, w) < words.length && words[lowerBound(words, w)].equals(w);
        }
    }

    private static final class ContextState {
        final String[] tokens;     // ordered token sequence
        final String[] types;      // sorted distinct tokens
        final int[][] positions;   // positions[k] = ascending occurrence indexes of types[k]
        final long generation;

        ContextState(String[] tokens, String[] types, int[][] positions, long generation) {
            this.tokens = tokens;
            this.types = types;
            this.positions = positions;
            this.generation = generation;
        }

        int typeIndex(String w) {
            int i = lowerBound(types, w);
            if (i < types.length && types[i].equals(w)) {
                return i;
            }
            return -1;
        }
    }

    private static final class ContextIndex {
        final String[] types;
        final int[][] positions;

        ContextIndex(String[] types, int[][] positions) {
            this.types = types;
            this.positions = positions;
        }
    }

    // ------------------------------------------------------------------
    // Session
    // ------------------------------------------------------------------

    public static final class Session {
        private final VocabularyState vocab;
        private final ContextState ctx;

        Session(VocabularyState vocab, ContextState ctx) {
            this.vocab = vocab;
            this.ctx = ctx;
        }

        public String[] findMatches(String prefix) {
            if (prefix == null || !isAsciiLetters(prefix)) {
                throw new IllegalArgumentException("prefix must be ASCII letters");
            }
            String p = toLowerAscii(prefix);
            String[] words = vocab.words;
            int lo = lowerBound(words, p);
            String[] buf = new String[words.length - lo];
            int count = 0;
            for (int i = lo; i < words.length && words[i].startsWith(p); i++) {
                if (ctx.typeIndex(words[i]) >= 0) {
                    buf[count++] = words[i];
                }
            }
            String[] result = new String[count];
            System.arraycopy(buf, 0, result, 0, count);
            sortWords(result, true);
            return result;
        }

        public int[] dependencies(int tokenIndex) {
            String[] tokens = ctx.tokens;
            if (tokenIndex < 0 || tokenIndex >= tokens.length) {
                throw new IllegalArgumentException("token index out of range: " + tokenIndex);
            }
            int[] buf = new int[tokens.length - tokenIndex - 1];
            int count = 0;
            for (int j = tokenIndex + 1; j < tokens.length; j++) {
                if (vocab.contains(tokens[j])) {
                    buf[count++] = j;
                }
            }
            int[] result = new int[count];
            System.arraycopy(buf, 0, result, 0, count);
            return result;
        }

        public Snapshot snapshot() {
            return new Snapshot(vocab, ctx);
        }
    }

    // ------------------------------------------------------------------
    // Snapshot (detached copies)
    // ------------------------------------------------------------------

    public static final class Snapshot {
        private final long vocabularyRevision;
        private final long contextGeneration;
        private final String[] vocabulary;
        private final String[] tokens;
        private final String[] occurrenceWords;
        private final int[][] occurrenceIndexes;

        private Snapshot(VocabularyState v, ContextState c) {
            this.vocabularyRevision = v.revision;
            this.contextGeneration = c.generation;
            this.vocabulary = v.words.clone();
            this.tokens = c.tokens.clone();
            this.occurrenceWords = c.types.clone();
            this.occurrenceIndexes = new int[c.positions.length][];
            for (int i = 0; i < c.positions.length; i++) {
                this.occurrenceIndexes[i] = c.positions[i].clone();
            }
        }

        public long getVocabularyRevision() {
            return vocabularyRevision;
        }

        public long getContextGeneration() {
            return contextGeneration;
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
    }

    // ------------------------------------------------------------------
    // Preparation helpers (no shared state touched)
    // ------------------------------------------------------------------

    private static String[] tokenize(String s) {
        int len = s.length();
        int count = 0;
        boolean inRun = false;
        for (int i = 0; i < len; i++) {
            if (isAsciiLetter(s.charAt(i))) {
                if (!inRun) {
                    count++;
                    inRun = true;
                }
            } else {
                inRun = false;
            }
        }
        String[] tokens = new String[count];
        int t = 0;
        int i = 0;
        while (i < len) {
            if (isAsciiLetter(s.charAt(i))) {
                int start = i;
                while (i < len && isAsciiLetter(s.charAt(i))) {
                    i++;
                }
                tokens[t++] = toLowerAscii(s.substring(start, i));
            } else {
                i++;
            }
        }
        return tokens;
    }

    private static ContextIndex buildIndex(String[] tokens) {
        int n = tokens.length;
        int[] order = new int[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
        }
        sortIndexes(order, new int[n], 0, n, tokens);

        int d = 0;
        for (int k = 0; k < n; k++) {
            if (k == 0 || !tokens[order[k]].equals(tokens[order[k - 1]])) {
                d++;
            }
        }
        String[] types = new String[d];
        int[] sizes = new int[d];
        int g = -1;
        for (int k = 0; k < n; k++) {
            if (k == 0 || !tokens[order[k]].equals(tokens[order[k - 1]])) {
                g++;
                types[g] = tokens[order[k]];
            }
            sizes[g]++;
        }
        int[][] positions = new int[d][];
        for (int i = 0; i < d; i++) {
            positions[i] = new int[sizes[i]];
        }
        int[] fill = new int[d];
        g = -1;
        for (int k = 0; k < n; k++) {
            if (k == 0 || !tokens[order[k]].equals(tokens[order[k - 1]])) {
                g++;
            }
            // Stable sort keeps original indexes ascending within each group.
            positions[g][fill[g]++] = order[k];
        }
        return new ContextIndex(types, positions);
    }

    private static void sortWords(String[] a, boolean byLengthThenLex) {
        String[] tmp = new String[a.length];
        mergeSortWords(a, tmp, 0, a.length, byLengthThenLex);
    }

    private static void mergeSortWords(String[] a, String[] tmp, int lo, int hi, boolean mode) {
        if (hi - lo < 2) {
            return;
        }
        int mid = (lo + hi) >>> 1;
        mergeSortWords(a, tmp, lo, mid, mode);
        mergeSortWords(a, tmp, mid, hi, mode);
        int i = lo;
        int j = mid;
        int k = lo;
        while (i < mid && j < hi) {
            if (compareWords(a[j], a[i], mode) < 0) {
                tmp[k++] = a[j++];
            } else {
                tmp[k++] = a[i++];
            }
        }
        while (i < mid) {
            tmp[k++] = a[i++];
        }
        while (j < hi) {
            tmp[k++] = a[j++];
        }
        System.arraycopy(tmp, lo, a, lo, hi - lo);
    }

    private static int compareWords(String x, String y, boolean byLengthThenLex) {
        if (byLengthThenLex && x.length() != y.length()) {
            return y.length() - x.length();
        }
        return x.compareTo(y);
    }

    private static void sortIndexes(int[] a, int[] tmp, int lo, int hi, String[] keys) {
        if (hi - lo < 2) {
            return;
        }
        int mid = (lo + hi) >>> 1;
        sortIndexes(a, tmp, lo, mid, keys);
        sortIndexes(a, tmp, mid, hi, keys);
        int i = lo;
        int j = mid;
        int k = lo;
        while (i < mid && j < hi) {
            if (keys[a[j]].compareTo(keys[a[i]]) < 0) {
                tmp[k++] = a[j++];
            } else {
                tmp[k++] = a[i++];
            }
        }
        while (i < mid) {
            tmp[k++] = a[i++];
        }
        while (j < hi) {
            tmp[k++] = a[j++];
        }
        System.arraycopy(tmp, lo, a, lo, hi - lo);
    }

    private static int lowerBound(String[] words, String key) {
        int lo = 0;
        int hi = words.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (words[mid].compareTo(key) < 0) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isAsciiLetters(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!isAsciiLetter(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isNonEmptyAsciiLetters(String s) {
        return s.length() > 0 && isAsciiLetters(s);
    }

    private static String toLowerAscii(String s) {
        char[] chars = s.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            char c = chars[i];
            if (c >= 'A' && c <= 'Z') {
                chars[i] = (char) (c + 32);
            }
        }
        return new String(chars);
    }
}

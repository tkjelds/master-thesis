@LexicalGraphProvider.ThreadSafe
public final class LexicalGraphProvider {
    @interface ThreadSafe {}


    private final Object stateLock = new Object();

    // Published state. Every array referenced here is immutable once published,
    // so readers may use references captured under the monitor without copying.
    private String[] vocabulary = new String[0];
    private long vocabularyRevision = 0L;
    private Context context = Context.EMPTY;
    private long contextGeneration = 0L;

    public LexicalGraphProvider() {
    }

    /**
     * Replaces the vocabulary. Validation and preparation happen outside the
     * state monitor; the monitor is held only to publish the new array and
     * advance the revision. Invalid input is rejected before any mutation.
     * Operations never block waiting for a resource; they fail fast instead.
     */
    public void replaceVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("words must not be null");
        }
        String[] copy = new String[words.length];
        for (int i = 0; i < words.length; i++) {
            if (words[i] == null) {
                throw new IllegalArgumentException("vocabulary entry must not be null");
            }
            copy[i] = normalizeWord(words[i]);
        }
        String[] prepared = dedupSorted(copy);

        synchronized (stateLock) {
            if (vocabularyRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("vocabulary revision counter overflow");
            }
            vocabulary = prepared;
            vocabularyRevision++;
        }
    }

    /**
     * Replaces the context sentence. Tokenization and the occurrence index are
     * built outside the monitor, then published atomically.
     */
    public void setContext(String sentence) {
        if (sentence == null) {
            throw new IllegalArgumentException("sentence must not be null");
        }
        Context prepared = buildContext(sentence);

        synchronized (stateLock) {
            if (contextGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("context generation counter overflow");
            }
            context = prepared;
            contextGeneration++;
        }
    }

    /**
     * Atomically captures one complete vocabulary, context and both versions.
     */
    public Session openSession() {
        String[] v;
        long vr;
        Context c;
        long cg;
        synchronized (stateLock) {
            v = vocabulary;
            vr = vocabularyRevision;
            c = context;
            cg = contextGeneration;
        }
        return new Session(v, vr, c, cg);
    }

    /**
     * Returns a detached snapshot of the current provider state.
     */
    public Snapshot snapshot() {
        String[] v;
        long vr;
        Context c;
        long cg;
        synchronized (stateLock) {
            v = vocabulary;
            vr = vocabularyRevision;
            c = context;
            cg = contextGeneration;
        }
        return new Snapshot(v, vr, c, cg);
    }

    // ------------------------------------------------------------------
    // Session: immutable pinned view of one vocabulary/context pair.
    // ------------------------------------------------------------------

    public static final class Session {
        private final String[] vocabulary;
        private final long vocabularyRevision;
        private final Context context;
        private final long contextGeneration;

        private Session(String[] vocabulary, long vocabularyRevision,
                        Context context, long contextGeneration) {
            this.vocabulary = vocabulary;
            this.vocabularyRevision = vocabularyRevision;
            this.context = context;
            this.contextGeneration = contextGeneration;
        }

        /**
         * Returns distinct vocabulary words with the given ASCII-letter prefix
         * that occur in the pinned context, sorted by decreasing length and then
         * ascending lexical order.
         */
        public String[] findMatches(String prefix) {
            if (prefix == null) {
                throw new IllegalArgumentException("prefix must not be null");
            }
            for (int i = 0; i < prefix.length(); i++) {
                if (!isAsciiLetter(prefix.charAt(i))) {
                    throw new IllegalArgumentException("prefix must contain only ASCII letters");
                }
            }
            String p = lowerAscii(prefix);

            String[] buf = new String[vocabulary.length];
            int m = 0;
            for (int i = 0; i < vocabulary.length; i++) {
                String w = vocabulary[i];
                if (w.startsWith(p) && binarySearch(context.keys, w) >= 0) {
                    buf[m++] = w;
                }
            }
            String[] result = new String[m];
            System.arraycopy(buf, 0, result, 0, m);
            sortWords(result, true);
            return result;
        }

        /**
         * Returns ascending indexes of all later pinned-context tokens that belong
         * to the pinned vocabulary.
         */
        public int[] dependencies(int tokenIndex) {
            int n = context.tokens.length;
            if (tokenIndex < 0 || tokenIndex >= n) {
                throw new IllegalArgumentException("token index out of range: " + tokenIndex);
            }
            int[] buf = new int[n - 1 - tokenIndex];
            int m = 0;
            for (int j = tokenIndex + 1; j < n; j++) {
                if (binarySearch(vocabulary, context.tokens[j]) >= 0) {
                    buf[m++] = j;
                }
            }
            int[] result = new int[m];
            System.arraycopy(buf, 0, result, 0, m);
            return result;
        }

        public Snapshot snapshot() {
            return new Snapshot(vocabulary, vocabularyRevision, context, contextGeneration);
        }
    }

    // ------------------------------------------------------------------
    // Snapshot: detached, paired view of provider or session state.
    // Internal arrays are never exposed; accessors return fresh copies.
    // ------------------------------------------------------------------

    public static final class Snapshot {
        private final String[] vocabulary;
        private final long vocabularyRevision;
        private final String[] tokens;
        private final String[] indexedWords;
        private final int[][] occurrences;
        private final long contextGeneration;

        private Snapshot(String[] vocabulary, long vocabularyRevision,
                         Context context, long contextGeneration) {
            this.vocabulary = vocabulary;
            this.vocabularyRevision = vocabularyRevision;
            this.tokens = context.tokens;
            this.indexedWords = context.keys;
            this.occurrences = context.occurrences;
            this.contextGeneration = contextGeneration;
        }

        public long vocabularyRevision() {
            return vocabularyRevision;
        }

        public long contextGeneration() {
            return contextGeneration;
        }

        public String[] vocabulary() {
            return vocabulary.clone();
        }

        public String[] tokens() {
            return tokens.clone();
        }

        public String[] indexedWords() {
            return indexedWords.clone();
        }

        public int[][] occurrences() {
            int[][] copy = new int[occurrences.length][];
            for (int i = 0; i < occurrences.length; i++) {
                copy[i] = occurrences[i].clone();
            }
            return copy;
        }
    }

    // ------------------------------------------------------------------
    // Immutable prepared context.
    // ------------------------------------------------------------------

    private static final class Context {
        static final Context EMPTY = new Context(new String[0], new String[0], new int[0][]);

        final String[] tokens;      // lowercased tokens in order
        final String[] keys;        // distinct tokens, sorted ascending
        final int[][] occurrences;  // keys[i] occurs at occurrences[i] (ascending)

        Context(String[] tokens, String[] keys, int[][] occurrences) {
            this.tokens = tokens;
            this.keys = keys;
            this.occurrences = occurrences;
        }
    }

    // ------------------------------------------------------------------
    // Preparation helpers (no shared state, no monitor needed).
    // ------------------------------------------------------------------

    private static Context buildContext(String sentence) {
        String[] tokens = tokenize(sentence);
        int n = tokens.length;
        int[] order = sortIndexes(tokens);

        int distinct = 0;
        for (int i = 0; i < n; i++) {
            if (i == 0 || !tokens[order[i]].equals(tokens[order[i - 1]])) {
                distinct++;
            }
        }

        String[] keys = new String[distinct];
        int[][] occ = new int[distinct][];
        int g = 0;
        int i = 0;
        while (i < n) {
            String token = tokens[order[i]];
            int j = i;
            while (j < n && tokens[order[j]].equals(token)) {
                j++;
            }
            keys[g] = token;
            occ[g] = new int[j - i];
            for (int t = i; t < j; t++) {
                occ[g][t - i] = order[t];
            }
            g++;
            i = j;
        }
        return new Context(tokens, keys, occ);
    }

    private static String[] tokenize(String s) {
        int count = 0;
        boolean in = false;
        for (int i = 0; i < s.length(); i++) {
            boolean letter = isAsciiLetter(s.charAt(i));
            if (letter && !in) {
                count++;
            }
            in = letter;
        }
        String[] out = new String[count];
        int k = 0;
        int start = -1;
        for (int i = 0; i <= s.length(); i++) {
            boolean letter = i < s.length() && isAsciiLetter(s.charAt(i));
            if (letter) {
                if (start < 0) {
                    start = i;
                }
            } else if (start >= 0) {
                out[k++] = lowerAscii(s.substring(start, i));
                start = -1;
            }
        }
        return out;
    }

    private static String[] dedupSorted(String[] words) {
        sortWords(words, false);
        int distinct = 0;
        for (int i = 0; i < words.length; i++) {
            if (i == 0 || !words[i].equals(words[i - 1])) {
                distinct++;
            }
        }
        String[] out = new String[distinct];
        int k = 0;
        for (int i = 0; i < words.length; i++) {
            if (i == 0 || !words[i].equals(words[i - 1])) {
                out[k++] = words[i];
            }
        }
        return out;
    }

    /** Bottom-up merge sort. matchOrder=true means decreasing length, then ascending lexical. */
    private static void sortWords(String[] a, boolean matchOrder) {
        int n = a.length;
        String[] src = a;
        String[] dst = new String[n];
        for (int width = 1; width < n; width *= 2) {
            for (int lo = 0; lo < n; lo += 2 * width) {
                int mid = Math.min(lo + width, n);
                int hi = Math.min(lo + 2 * width, n);
                int i = lo;
                int j = mid;
                int k = lo;
                while (i < mid && j < hi) {
                    if (compareWords(src[j], src[i], matchOrder) < 0) {
                        dst[k++] = src[j++];
                    } else {
                        dst[k++] = src[i++];
                    }
                }
                while (i < mid) {
                    dst[k++] = src[i++];
                }
                while (j < hi) {
                    dst[k++] = src[j++];
                }
            }
            String[] t = src;
            src = dst;
            dst = t;
        }
        if (src != a) {
            System.arraycopy(src, 0, a, 0, n);
        }
    }

    private static int compareWords(String a, String b, boolean matchOrder) {
        if (matchOrder && a.length() != b.length()) {
            return b.length() - a.length();
        }
        return a.compareTo(b);
    }

    /** Stable merge sort of indexes by token string, so ties keep ascending index order. */
    private static int[] sortIndexes(String[] tokens) {
        int n = tokens.length;
        int[] src = new int[n];
        for (int i = 0; i < n; i++) {
            src[i] = i;
        }
        int[] dst = new int[n];
        for (int width = 1; width < n; width *= 2) {
            for (int lo = 0; lo < n; lo += 2 * width) {
                int mid = Math.min(lo + width, n);
                int hi = Math.min(lo + 2 * width, n);
                int i = lo;
                int j = mid;
                int k = lo;
                while (i < mid && j < hi) {
                    if (tokens[src[j]].compareTo(tokens[src[i]]) < 0) {
                        dst[k++] = src[j++];
                    } else {
                        dst[k++] = src[i++];
                    }
                }
                while (i < mid) {
                    dst[k++] = src[i++];
                }
                while (j < hi) {
                    dst[k++] = src[j++];
                }
            }
            int[] t = src;
            src = dst;
            dst = t;
        }
        return src;
    }

    /** Binary search in a sorted String array; returns index or -1. */
    private static int binarySearch(String[] sorted, String key) {
        int lo = 0;
        int hi = sorted.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int c = sorted[mid].compareTo(key);
            if (c < 0) {
                lo = mid + 1;
            } else if (c > 0) {
                hi = mid - 1;
            } else {
                return mid;
            }
        }
        return -1;
    }

    private static String normalizeWord(String w) {
        if (w.isEmpty()) {
            throw new IllegalArgumentException("vocabulary entry must not be empty");
        }
        for (int i = 0; i < w.length(); i++) {
            if (!isAsciiLetter(w.charAt(i))) {
                throw new IllegalArgumentException("vocabulary entry must contain only ASCII letters: " + w);
            }
        }
        return lowerAscii(w);
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static String lowerAscii(String s) {
        char[] cs = new char[s.length()];
        for (int i = 0; i < cs.length; i++) {
            char c = s.charAt(i);
            cs[i] = (c >= 'A' && c <= 'Z') ? (char) (c + 32) : c;
        }
        return new String(cs);
    }
}

@LexicalGraphProvider.ThreadSafe
public final class LexicalGraphProvider {
    @interface ThreadSafe {}


    private final Object lock = new Object();

    // Guarded by lock; the referenced objects are immutable once published.
    private Vocab vocab = new Vocab(new String[0]);
    private Context context = buildContext(new String[0]);
    private long vocabRevision = 0L;
    private long contextGeneration = 0L;

    // ---------- immutable internal data ----------

    private static final class Vocab {
        final String[] words; // sorted, distinct, lowercase
        Vocab(String[] w) {
            this.words = w;
        }
    }

    private static final class Context {
        final String[] tokens;     // in order
        final String[] keys;       // sorted distinct tokens
        final int[][] positions;   // positions[i] = increasing indexes of keys[i]
        Context(String[] t, String[] k, int[][] p) {
            tokens = t;
            keys = k;
            positions = p;
        }
    }

    // ---------- snapshot ----------

    public static final class Snapshot {
        private final String[] vocabulary;
        private final String[] tokens;
        private final String[] occurrenceWords;
        private final int[][] occurrences;
        private final long vocabularyRevision;
        private final long contextGeneration;

        private Snapshot(Vocab v, Context c, long vr, long cg) {
            this.vocabulary = v.words.clone();
            this.tokens = c.tokens.clone();
            this.occurrenceWords = c.keys.clone();
            this.occurrences = deepClone(c.positions);
            this.vocabularyRevision = vr;
            this.contextGeneration = cg;
        }

        public String[] vocabulary() {
            return vocabulary.clone();
        }

        public String[] tokens() {
            return tokens.clone();
        }

        public String[] occurrenceWords() {
            return occurrenceWords.clone();
        }

        public int[][] occurrenceIndex() {
            return deepClone(occurrences);
        }

        public int[] occurrencesOf(String word) {
            if (word == null) {
                throw new IllegalArgumentException("null word");
            }
            int i = indexOf(occurrenceWords, word);
            return i < 0 ? new int[0] : occurrences[i].clone();
        }

        public long vocabularyRevision() {
            return vocabularyRevision;
        }

        public long contextGeneration() {
            return contextGeneration;
        }
    }

    // ---------- session ----------

    public static final class Session {
        private final Vocab vocab;
        private final Context context;
        private final long vocabRevision;
        private final long contextGeneration;

        private Session(Vocab v, Context c, long vr, long cg) {
            vocab = v;
            context = c;
            vocabRevision = vr;
            contextGeneration = cg;
        }

        public String[] findMatches(String prefix) {
            String p = normalizeOrNull(prefix, true);
            if (p == null) {
                throw new IllegalArgumentException("invalid prefix");
            }
            String[] keys = context.keys;
            String[] tmp = new String[keys.length];
            int n = 0;
            for (int i = 0; i < keys.length; i++) {
                String k = keys[i];
                if (k.startsWith(p) && indexOf(vocab.words, k) >= 0) {
                    tmp[n++] = k;
                }
            }
            String[] res = new String[n];
            System.arraycopy(tmp, 0, res, 0, n);
            mergeSort(res);
            return res;
        }

        public int[] dependencies(int tokenIndex) {
            String[] toks = context.tokens;
            if (tokenIndex < 0 || tokenIndex >= toks.length) {
                throw new IllegalArgumentException("invalid token index");
            }
            int[] tmp = new int[toks.length - tokenIndex - 1];
            int n = 0;
            for (int j = tokenIndex + 1; j < toks.length; j++) {
                if (indexOf(vocab.words, toks[j]) >= 0) {
                    tmp[n++] = j;
                }
            }
            int[] res = new int[n];
            System.arraycopy(tmp, 0, res, 0, n);
            return res;
        }

        public Snapshot snapshot() {
            return new Snapshot(vocab, context, vocabRevision, contextGeneration);
        }
    }

    // ---------- provider operations ----------

    public void replaceVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("null array");
        }
        String[] copy = words.clone(); // protect against concurrent caller mutation
        String[] norm = new String[copy.length];
        for (int i = 0; i < copy.length; i++) {
            String w = normalizeOrNull(copy[i], false);
            if (w == null) {
                throw new IllegalArgumentException("invalid word at " + i);
            }
            norm[i] = w;
        }
        Vocab prepared = new Vocab(sortDistinct(norm));
        synchronized (lock) {
            if (vocabRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("vocabulary revision overflow");
            }
            vocab = prepared;
            vocabRevision++;
        }
    }

    public void setContext(String sentence) {
        if (sentence == null) {
            throw new IllegalArgumentException("null sentence");
        }
        Context prepared = buildContext(tokenize(sentence));
        synchronized (lock) {
            if (contextGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("context generation overflow");
            }
            context = prepared;
            contextGeneration++;
        }
    }

    public Session openSession() {
        synchronized (lock) {
            return new Session(vocab, context, vocabRevision, contextGeneration);
        }
    }

    public Snapshot snapshot() {
        Vocab v;
        Context c;
        long vr, cg;
        synchronized (lock) {
            v = vocab;
            c = context;
            vr = vocabRevision;
            cg = contextGeneration;
        }
        return new Snapshot(v, c, vr, cg);
    }

    // ---------- helpers ----------

    private static boolean isLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static char lower(char c) {
        return (c >= 'A' && c <= 'Z') ? (char) (c + 32) : c;
    }

    // Returns lowercase string or null if invalid.
    private static String normalizeOrNull(String s, boolean allowEmpty) {
        if (s == null) {
            return null;
        }
        int n = s.length();
        if (n == 0) {
            return allowEmpty ? "" : null;
        }
        char[] cs = new char[n];
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (!isLetter(c)) {
                return null;
            }
            cs[i] = lower(c);
        }
        return new String(cs);
    }

    private static String[] tokenize(String s) {
        int n = s.length();
        String[] tmp = new String[n / 2 + 1];
        int count = 0;
        int i = 0;
        while (i < n) {
            if (!isLetter(s.charAt(i))) {
                i++;
                continue;
            }
            int j = i;
            char[] buf = new char[n - i];
            int len = 0;
            while (j < n && isLetter(s.charAt(j))) {
                buf[len++] = lower(s.charAt(j));
                j++;
            }
            tmp[count++] = new String(buf, 0, len);
            i = j;
        }
        String[] res = new String[count];
        System.arraycopy(tmp, 0, res, 0, count);
        return res;
    }

    private static Context buildContext(String[] tokens) {
        String[] keys = sortDistinct(tokens.clone());
        int[] counts = new int[keys.length];
        for (int i = 0; i < tokens.length; i++) {
            counts[indexOf(keys, tokens[i])]++;
        }
        int[][] pos = new int[keys.length][];
        for (int i = 0; i < keys.length; i++) {
            pos[i] = new int[counts[i]];
        }
        int[] fill = new int[keys.length];
        for (int i = 0; i < tokens.length; i++) {
            int k = indexOf(keys, tokens[i]);
            pos[k][fill[k]++] = i;
        }
        return new Context(tokens, keys, pos);
    }

    // Sorts lexically (modifies input) and removes duplicates.
    private static String[] sortDistinct(String[] a) {
        String[] src = a;
        String[] aux = new String[src.length];
        mergeSortRange(src, aux, 0, src.length, false);
        int n = 0;
        for (int i = 0; i < src.length; i++) {
            if (n == 0 || !src[i].equals(src[n - 1])) {
                src[n++] = src[i];
            }
        }
        String[] res = new String[n];
        System.arraycopy(src, 0, res, 0, n);
        return res;
    }

    // Sort by decreasing length, then ascending lexical.
    private static void mergeSort(String[] a) {
        mergeSortRange(a, new String[a.length], 0, a.length, true);
    }

    private static boolean lessOrEqual(String x, String y, boolean byLength) {
        if (byLength && x.length() != y.length()) {
            return x.length() > y.length();
        }
        return x.compareTo(y) <= 0;
    }

    private static void mergeSortRange(String[] a, String[] aux, int lo, int hi, boolean byLength) {
        if (hi - lo < 2) {
            return;
        }
        int mid = (lo + hi) >>> 1;
        mergeSortRange(a, aux, lo, mid, byLength);
        mergeSortRange(a, aux, mid, hi, byLength);
        int i = lo, j = mid, k = lo;
        while (i < mid && j < hi) {
            if (lessOrEqual(a[i], a[j], byLength)) {
                aux[k++] = a[i++];
            } else {
                aux[k++] = a[j++];
            }
        }
        while (i < mid) {
            aux[k++] = a[i++];
        }
        while (j < hi) {
            aux[k++] = a[j++];
        }
        System.arraycopy(aux, lo, a, lo, hi - lo);
    }

    private static int indexOf(String[] sorted, String w) {
        int lo = 0, hi = sorted.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int c = sorted[mid].compareTo(w);
            if (c == 0) {
                return mid;
            } else if (c < 0) {
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return -1;
    }

    private static int[][] deepClone(int[][] a) {
        int[][] r = new int[a.length][];
        for (int i = 0; i < a.length; i++) {
            r[i] = a[i].clone();
        }
        return r;
    }
}

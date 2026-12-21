import java.lang.*;

@LexicalGraphProvider.ThreadSafe
public class LexicalGraphProvider {
    @interface ThreadSafe {}


    private static final class Vocab {
        final String[] words; // sorted, distinct, lowercase
        Vocab(String[] w) { words = w; }
    }

    private static final class Context {
        final String[] tokens;
        final String[] keys;      // sorted distinct tokens
        final int[][] positions;  // positions[i] = increasing indexes of keys[i]
        Context(String[] t, String[] k, int[][] p) { tokens = t; keys = k; positions = p; }
    }

    private final Object lock = new Object();
    private Vocab vocab = new Vocab(new String[0]);
    private Context context = new Context(new String[0], new String[0], new int[0][]);
    private long vocabRevision = 0;
    private long contextGeneration = 0;

    public LexicalGraphProvider() {}

    // ---------- helpers ----------

    private static boolean isLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static String lower(String s) {
        char[] cs = new char[s.length()];
        for (int i = 0; i < cs.length; i++) {
            char c = s.charAt(i);
            if (c >= 'A' && c <= 'Z') c = (char) (c + 32);
            cs[i] = c;
        }
        return new String(cs);
    }

    private static int cmpLenThenLex(String a, String b) {
        if (a.length() != b.length()) return a.length() > b.length() ? -1 : 1;
        return a.compareTo(b);
    }

    private static void sortStrings(String[] a, boolean lengthFirst) {
        if (a.length < 2) return;
        String[] tmp = new String[a.length];
        msort(a, tmp, 0, a.length, lengthFirst);
    }

    private static void msort(String[] a, String[] tmp, int lo, int hi, boolean lf) {
        if (hi - lo < 2) return;
        int mid = (lo + hi) >>> 1;
        msort(a, tmp, lo, mid, lf);
        msort(a, tmp, mid, hi, lf);
        int i = lo, j = mid, k = lo;
        while (i < mid && j < hi) {
            int c = lf ? cmpLenThenLex(a[i], a[j]) : a[i].compareTo(a[j]);
            if (c <= 0) tmp[k++] = a[i++]; else tmp[k++] = a[j++];
        }
        while (i < mid) tmp[k++] = a[i++];
        while (j < hi) tmp[k++] = a[j++];
        System.arraycopy(tmp, lo, a, lo, hi - lo);
    }

    private static void sortIdx(int[] a, String[] toks) {
        if (a.length < 2) return;
        int[] tmp = new int[a.length];
        isort(a, tmp, 0, a.length, toks);
    }

    private static void isort(int[] a, int[] tmp, int lo, int hi, String[] toks) {
        if (hi - lo < 2) return;
        int mid = (lo + hi) >>> 1;
        isort(a, tmp, lo, mid, toks);
        isort(a, tmp, mid, hi, toks);
        int i = lo, j = mid, k = lo;
        while (i < mid && j < hi) {
            int c = toks[a[i]].compareTo(toks[a[j]]);
            if (c == 0) c = a[i] < a[j] ? -1 : 1;
            if (c <= 0) tmp[k++] = a[i++]; else tmp[k++] = a[j++];
        }
        while (i < mid) tmp[k++] = a[i++];
        while (j < hi) tmp[k++] = a[j++];
        System.arraycopy(tmp, lo, a, lo, hi - lo);
    }

    private static int search(String[] sorted, String key) {
        int lo = 0, hi = sorted.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int c = sorted[mid].compareTo(key);
            if (c == 0) return mid;
            if (c < 0) lo = mid + 1; else hi = mid - 1;
        }
        return -1;
    }

    private static int lowerBound(String[] sorted, String key) {
        int lo = 0, hi = sorted.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted[mid].compareTo(key) < 0) lo = mid + 1; else hi = mid;
        }
        return lo;
    }

    private static Vocab buildVocab(String[] words) {
        if (words == null) throw new IllegalArgumentException("null vocabulary");
        String[] copy = words.clone();
        String[] norm = new String[copy.length];
        for (int i = 0; i < copy.length; i++) {
            String w = copy[i];
            if (w == null) throw new IllegalArgumentException("null word");
            if (w.length() == 0) throw new IllegalArgumentException("empty word");
            for (int j = 0; j < w.length(); j++) {
                if (!isLetter(w.charAt(j))) throw new IllegalArgumentException("invalid word");
            }
            norm[i] = lower(w);
        }
        sortStrings(norm, false);
        int n = 0;
        String[] out = new String[norm.length];
        for (int i = 0; i < norm.length; i++) {
            if (n == 0 || !out[n - 1].equals(norm[i])) out[n++] = norm[i];
        }
        String[] res = new String[n];
        System.arraycopy(out, 0, res, 0, n);
        return new Vocab(res);
    }

    private static Context buildContext(String sentence) {
        if (sentence == null) throw new IllegalArgumentException("null sentence");
        String s = sentence;
        int len = s.length();
        int count = 0;
        int i = 0;
        while (i < len) {
            if (isLetter(s.charAt(i))) {
                count++;
                while (i < len && isLetter(s.charAt(i))) i++;
            } else i++;
        }
        String[] toks = new String[count];
        int t = 0;
        i = 0;
        while (i < len) {
            if (isLetter(s.charAt(i))) {
                int st = i;
                while (i < len && isLetter(s.charAt(i))) i++;
                toks[t++] = lower(s.substring(st, i));
            } else i++;
        }
        int[] idx = new int[count];
        for (int k = 0; k < count; k++) idx[k] = k;
        sortIdx(idx, toks);
        int distinct = 0;
        for (int k = 0; k < count; k++) {
            if (k == 0 || !toks[idx[k]].equals(toks[idx[k - 1]])) distinct++;
        }
        String[] keys = new String[distinct];
        int[][] pos = new int[distinct][];
        int g = -1;
        int k = 0;
        while (k < count) {
            int e = k;
            while (e < count && toks[idx[e]].equals(toks[idx[k]])) e++;
            g++;
            keys[g] = toks[idx[k]];
            int[] p = new int[e - k];
            for (int q = k; q < e; q++) p[q - k] = idx[q];
            pos[g] = p;
            k = e;
        }
        return new Context(toks, keys, pos);
    }

    // ---------- public API ----------

    public void replaceVocabulary(String[] words) {
        Vocab v = buildVocab(words);
        synchronized (lock) {
            if (vocabRevision == Long.MAX_VALUE) throw new IllegalStateException("vocabulary revision overflow");
            vocab = v;
            vocabRevision++;
        }
    }

    public void setContext(String sentence) {
        Context c = buildContext(sentence);
        synchronized (lock) {
            if (contextGeneration == Long.MAX_VALUE) throw new IllegalStateException("context generation overflow");
            context = c;
            contextGeneration++;
        }
    }

    public Session openSession() {
        Vocab v;
        Context c;
        long vr, cg;
        synchronized (lock) {
            v = vocab;
            c = context;
            vr = vocabRevision;
            cg = contextGeneration;
        }
        return new Session(v, c, vr, cg);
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

    // ---------- Snapshot ----------

    public static final class Snapshot {
        private final String[] vocabulary;
        private final String[] tokens;
        private final String[] occurrenceWords;
        private final int[][] occurrenceIndexes;
        private final long vocabularyRevision;
        private final long contextGeneration;

        private Snapshot(Vocab v, Context c, long vr, long cg) {
            vocabulary = v.words.clone();
            tokens = c.tokens.clone();
            occurrenceWords = c.keys.clone();
            occurrenceIndexes = new int[c.positions.length][];
            for (int i = 0; i < c.positions.length; i++) occurrenceIndexes[i] = c.positions[i].clone();
            vocabularyRevision = vr;
            contextGeneration = cg;
        }

        public String[] vocabulary() { return vocabulary.clone(); }
        public String[] tokens() { return tokens.clone(); }
        public String[] occurrenceWords() { return occurrenceWords.clone(); }

        public int[][] occurrenceIndexes() {
            int[][] r = new int[occurrenceIndexes.length][];
            for (int i = 0; i < r.length; i++) r[i] = occurrenceIndexes[i].clone();
            return r;
        }

        /** Returns the occurrence indexes of a word (case-insensitive), or empty array. */
        public int[] occurrences(String word) {
            if (word == null) return new int[0];
            int i = search(occurrenceWords, lower(word));
            return i < 0 ? new int[0] : occurrenceIndexes[i].clone();
        }

        public long vocabularyRevision() { return vocabularyRevision; }
        public long contextGeneration() { return contextGeneration; }
        public long vocabRevision() { return vocabularyRevision; }
    }

    // ---------- Session ----------

    public static final class Session {
        private final Vocab vocab;
        private final Context context;
        private final long vocabRevision;
        private final long contextGeneration;
        private volatile int[] members; // lazily computed increasing token indexes in vocab

        private Session(Vocab v, Context c, long vr, long cg) {
            vocab = v;
            context = c;
            vocabRevision = vr;
            contextGeneration = cg;
        }

        public String[] findMatches(String prefix) {
            if (prefix == null) throw new IllegalArgumentException("null prefix");
            for (int i = 0; i < prefix.length(); i++) {
                if (!isLetter(prefix.charAt(i))) throw new IllegalArgumentException("invalid prefix");
            }
            String p = lower(prefix);
            String[] words = vocab.words;
            int start = lowerBound(words, p);
            int end = start;
            while (end < words.length && words[end].startsWith(p)) end++;
            String[] tmp = new String[end - start];
            int n = 0;
            for (int i = start; i < end; i++) {
                if (search(context.keys, words[i]) >= 0) tmp[n++] = words[i];
            }
            String[] res = new String[n];
            System.arraycopy(tmp, 0, res, 0, n);
            sortStrings(res, true);
            return res;
        }

        private int[] members() {
            int[] m = members;
            if (m == null) {
                String[] toks = context.tokens;
                int[] buf = new int[toks.length];
                int n = 0;
                for (int i = 0; i < toks.length; i++) {
                    if (search(vocab.words, toks[i]) >= 0) buf[n++] = i;
                }
                m = new int[n];
                System.arraycopy(buf, 0, m, 0, n);
                members = m;
            }
            return m;
        }

        public int[] dependencies(int tokenIndex) {
            if (tokenIndex < 0 || tokenIndex >= context.tokens.length)
                throw new IllegalArgumentException("invalid token index");
            int[] m = members();
            int lo = 0, hi = m.length;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (m[mid] <= tokenIndex) lo = mid + 1; else hi = mid;
            }
            int[] res = new int[m.length - lo];
            System.arraycopy(m, lo, res, 0, res.length);
            return res;
        }

        public Snapshot snapshot() {
            return new Snapshot(vocab, context, vocabRevision, contextGeneration);
        }
    }
}

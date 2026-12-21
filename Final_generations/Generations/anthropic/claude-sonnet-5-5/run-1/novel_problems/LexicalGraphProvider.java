import java.lang.*;

@LexicalGraphProvider.ThreadSafe
public class LexicalGraphProvider {
    @interface ThreadSafe {}


    private final Object lock = new Object();

    // Guarded by lock. The referenced objects are immutable.
    private Vocab vocab = new Vocab(new String[0], 0L);
    private Ctx ctx = new Ctx(new String[0], new String[0], new int[0][], 0L);

    // ---------- immutable internal state ----------

    private static final class Vocab {
        final String[] words; // sorted, distinct, lowercase
        final long revision;

        Vocab(String[] words, long revision) {
            this.words = words;
            this.revision = revision;
        }
    }

    private static final class Ctx {
        final String[] tokens;   // in order
        final String[] keys;     // sorted distinct tokens
        final int[][] positions; // positions[i] = increasing indexes of keys[i]
        final long generation;

        Ctx(String[] tokens, String[] keys, int[][] positions, long generation) {
            this.tokens = tokens;
            this.keys = keys;
            this.positions = positions;
            this.generation = generation;
        }
    }

    // ---------- public snapshot type ----------

    public static final class Snapshot {
        private final String[] vocabulary;
        private final String[] tokens;
        private final String[] occurrenceWords;
        private final int[][] occurrenceIndexes;
        private final long vocabularyRevision;
        private final long contextGeneration;

        private Snapshot(Vocab v, Ctx c) {
            this.vocabulary = v.words.clone();
            this.tokens = c.tokens.clone();
            this.occurrenceWords = c.keys.clone();
            this.occurrenceIndexes = new int[c.positions.length][];
            for (int i = 0; i < c.positions.length; i++) {
                this.occurrenceIndexes[i] = c.positions[i].clone();
            }
            this.vocabularyRevision = v.revision;
            this.contextGeneration = c.generation;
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

        public int[][] occurrenceIndexes() {
            int[][] r = new int[occurrenceIndexes.length][];
            for (int i = 0; i < r.length; i++) {
                r[i] = occurrenceIndexes[i].clone();
            }
            return r;
        }

        /** Occurrence indexes of a word in the context; empty array if absent. */
        public int[] occurrences(String word) {
            if (word == null) {
                return new int[0];
            }
            String w = lower(word);
            int i = search(occurrenceWords, w);
            return i < 0 ? new int[0] : occurrenceIndexes[i].clone();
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
        private final Vocab v;
        private final Ctx c;

        private Session(Vocab v, Ctx c) {
            this.v = v;
            this.c = c;
        }

        public String[] findMatches(String prefix) {
            if (prefix == null || !allLetters(prefix)) {
                throw new IllegalArgumentException("invalid prefix");
            }
            String p = lower(prefix);
            String[] tmp = new String[v.words.length];
            int n = 0;
            for (int i = 0; i < v.words.length; i++) {
                String w = v.words[i];
                if (w.startsWith(p) && search(c.keys, w) >= 0) {
                    tmp[n++] = w;
                }
            }
            String[] res = new String[n];
            System.arraycopy(tmp, 0, res, 0, n);
            mergeSort(res, true);
            return res;
        }

        public int[] dependencies(int tokenIndex) {
            if (tokenIndex < 0 || tokenIndex >= c.tokens.length) {
                throw new IllegalArgumentException("invalid token index");
            }
            int[] tmp = new int[c.tokens.length - tokenIndex - 1];
            int n = 0;
            for (int j = tokenIndex + 1; j < c.tokens.length; j++) {
                if (search(v.words, c.tokens[j]) >= 0) {
                    tmp[n++] = j;
                }
            }
            int[] res = new int[n];
            System.arraycopy(tmp, 0, res, 0, n);
            return res;
        }

        public Snapshot snapshot() {
            return new Snapshot(v, c);
        }
    }

    // ---------- provider API ----------

    public LexicalGraphProvider() {
    }

    public void replaceVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("null words");
        }
        String[] copy = words.clone(); // copy input once, then validate the copy
        String[] norm = new String[copy.length];
        for (int i = 0; i < copy.length; i++) {
            String w = copy[i];
            if (w == null || w.length() == 0 || !allLetters(w)) {
                throw new IllegalArgumentException("invalid word");
            }
            norm[i] = lower(w);
        }
        mergeSort(norm, false);
        int n = 0;
        for (int i = 0; i < norm.length; i++) {
            if (n == 0 || !norm[n - 1].equals(norm[i])) {
                norm[n++] = norm[i];
            }
        }
        String[] finalWords = new String[n];
        System.arraycopy(norm, 0, finalWords, 0, n);

        synchronized (lock) {
            if (vocab.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("vocabulary revision overflow");
            }
            vocab = new Vocab(finalWords, vocab.revision + 1);
        }
    }

    public void setContext(String sentence) {
        if (sentence == null) {
            throw new IllegalArgumentException("null sentence");
        }
        int len = sentence.length();
        // count tokens
        int count = 0;
        boolean in = false;
        for (int i = 0; i < len; i++) {
            boolean l = isLetter(sentence.charAt(i));
            if (l && !in) {
                count++;
            }
            in = l;
        }
        String[] tokens = new String[count];
        int t = 0;
        int i = 0;
        while (i < len) {
            if (isLetter(sentence.charAt(i))) {
                int s = i;
                while (i < len && isLetter(sentence.charAt(i))) {
                    i++;
                }
                tokens[t++] = lower(sentence.substring(s, i));
            } else {
                i++;
            }
        }
        // index of occurrences
        int[] order = new int[count];
        for (int k = 0; k < count; k++) {
            order[k] = k;
        }
        sortOrder(order, tokens);
        int distinct = 0;
        for (int k = 0; k < count; k++) {
            if (k == 0 || !tokens[order[k]].equals(tokens[order[k - 1]])) {
                distinct++;
            }
        }
        String[] keys = new String[distinct];
        int[][] pos = new int[distinct][];
        int k = 0;
        int g = 0;
        while (k < count) {
            int e = k;
            while (e < count && tokens[order[e]].equals(tokens[order[k]])) {
                e++;
            }
            keys[g] = tokens[order[k]];
            int[] p = new int[e - k];
            for (int m = k; m < e; m++) {
                p[m - k] = order[m]; // increasing due to stable tie-break
            }
            pos[g] = p;
            g++;
            k = e;
        }

        synchronized (lock) {
            if (ctx.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("context generation overflow");
            }
            ctx = new Ctx(tokens, keys, pos, ctx.generation + 1);
        }
    }

    public Session openSession() {
        Vocab v;
        Ctx c;
        synchronized (lock) {
            v = vocab;
            c = ctx;
        }
        return new Session(v, c);
    }

    public Snapshot snapshot() {
        Vocab v;
        Ctx c;
        synchronized (lock) {
            v = vocab;
            c = ctx;
        }
        return new Snapshot(v, c);
    }

    // ---------- helpers ----------

    private static boolean isLetter(char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z');
    }

    private static boolean allLetters(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!isLetter(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static String lower(String s) {
        char[] cs = new char[s.length()];
        for (int i = 0; i < cs.length; i++) {
            char ch = s.charAt(i);
            if (ch >= 'A' && ch <= 'Z') {
                ch = (char) (ch + ('a' - 'A'));
            }
            cs[i] = ch;
        }
        return new String(cs);
    }

    private static int search(String[] sorted, String key) {
        int lo = 0;
        int hi = sorted.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int cmp = sorted[mid].compareTo(key);
            if (cmp == 0) {
                return mid;
            } else if (cmp < 0) {
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return -1;
    }

    private static int cmp(String a, String b, boolean lengthFirst) {
        if (lengthFirst && a.length() != b.length()) {
            return b.length() - a.length();
        }
        return a.compareTo(b);
    }

    private static void mergeSort(String[] a, boolean lengthFirst) {
        if (a.length < 2) {
            return;
        }
        String[] buf = new String[a.length];
        msort(a, buf, 0, a.length, lengthFirst);
    }

    private static void msort(String[] a, String[] buf, int lo, int hi, boolean lf) {
        if (hi - lo < 2) {
            return;
        }
        int mid = (lo + hi) >>> 1;
        msort(a, buf, lo, mid, lf);
        msort(a, buf, mid, hi, lf);
        int i = lo;
        int j = mid;
        int k = lo;
        while (i < mid && j < hi) {
            if (cmp(a[i], a[j], lf) <= 0) {
                buf[k++] = a[i++];
            } else {
                buf[k++] = a[j++];
            }
        }
        while (i < mid) {
            buf[k++] = a[i++];
        }
        while (j < hi) {
            buf[k++] = a[j++];
        }
        System.arraycopy(buf, lo, a, lo, hi - lo);
    }

    private static int cmpIdx(int x, int y, String[] tokens) {
        int c = tokens[x].compareTo(tokens[y]);
        if (c != 0) {
            return c;
        }
        return x < y ? -1 : (x > y ? 1 : 0);
    }

    private static void sortOrder(int[] order, String[] tokens) {
        if (order.length < 2) {
            return;
        }
        int[] buf = new int[order.length];
        osort(order, buf, 0, order.length, tokens);
    }

    private static void osort(int[] a, int[] buf, int lo, int hi, String[] tokens) {
        if (hi - lo < 2) {
            return;
        }
        int mid = (lo + hi) >>> 1;
        osort(a, buf, lo, mid, tokens);
        osort(a, buf, mid, hi, tokens);
        int i = lo;
        int j = mid;
        int k = lo;
        while (i < mid && j < hi) {
            if (cmpIdx(a[i], a[j], tokens) <= 0) {
                buf[k++] = a[i++];
            } else {
                buf[k++] = a[j++];
            }
        }
        while (i < mid) {
            buf[k++] = a[i++];
        }
        while (j < hi) {
            buf[k++] = a[j++];
        }
        System.arraycopy(buf, lo, a, lo, hi - lo);
    }
}

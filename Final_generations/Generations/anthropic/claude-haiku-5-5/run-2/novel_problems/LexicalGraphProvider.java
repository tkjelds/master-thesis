@LexicalGraphProvider.ThreadSafe
public final class LexicalGraphProvider {
    @interface ThreadSafe {}


    private final Object stateLock = new Object();
    private VocabularyState vocabularyState = VocabularyState.EMPTY;
    private ContextState contextState = ContextState.EMPTY;

    public LexicalGraphProvider() {
    }

    public void replaceVocabulary(String[] words) {
        String[] prepared = prepareVocabulary(words);
        VocabularyState next;
        synchronized (stateLock) {
            long current = vocabularyState.revision;
            if (current == Long.MAX_VALUE) {
                throw new IllegalStateException("vocabulary revision counter overflow");
            }
            next = new VocabularyState(prepared, current + 1L);
            vocabularyState = next;
        }
    }

    public void setContext(String sentence) {
        if (sentence == null) {
            throw new IllegalArgumentException("sentence must not be null");
        }
        ContextState prepared = ContextState.build(tokenize(sentence), 0L);
        synchronized (stateLock) {
            long current = contextState.generation;
            if (current == Long.MAX_VALUE) {
                throw new IllegalStateException("context generation counter overflow");
            }
            contextState = new ContextState(prepared.tokens, prepared.distinctWords,
                    prepared.positions, current + 1L);
        }
    }

    public Session openSession() {
        VocabularyState v;
        ContextState c;
        synchronized (stateLock) {
            v = vocabularyState;
            c = contextState;
        }
        return new Session(v, c);
    }

    public Snapshot snapshot() {
        VocabularyState v;
        ContextState c;
        synchronized (stateLock) {
            v = vocabularyState;
            c = contextState;
        }
        return buildSnapshot(v, c);
    }

    // ---------------------------------------------------------------------
    // Immutable internal states
    // ---------------------------------------------------------------------

    private static final class VocabularyState {
        static final VocabularyState EMPTY = new VocabularyState(new String[0], 0L);

        final String[] words; // sorted lexically, distinct, lowercase; never mutated after publication
        final long revision;

        VocabularyState(String[] words, long revision) {
            this.words = words;
            this.revision = revision;
        }
    }

    private static final class ContextState {
        static final ContextState EMPTY =
                new ContextState(new String[0], new String[0], new int[0][], 0L);

        final String[] tokens;        // ordered token sequence
        final String[] distinctWords; // sorted distinct tokens
        final int[][] positions;      // positions[k] = ascending occurrence indexes of distinctWords[k]
        final long generation;

        ContextState(String[] tokens, String[] distinctWords, int[][] positions, long generation) {
            this.tokens = tokens;
            this.distinctWords = distinctWords;
            this.positions = positions;
            this.generation = generation;
        }

        static ContextState build(String[] tokens, long generation) {
            int n = tokens.length;
            int[] order = new int[n];
            for (int i = 0; i < n; i++) {
                order[i] = i;
            }
            sortIndexesByToken(order, new int[n], 0, n, tokens);

            int distinct = 0;
            for (int i = 0; i < n; i++) {
                if (i == 0 || !tokens[order[i]].equals(tokens[order[i - 1]])) {
                    distinct++;
                }
            }
            String[] words = new String[distinct];
            int[][] pos = new int[distinct][];
            int k = 0;
            int i = 0;
            while (i < n) {
                int j = i;
                String w = tokens[order[i]];
                while (j < n && tokens[order[j]].equals(w)) {
                    j++;
                }
                int[] group = new int[j - i];
                for (int t = i; t < j; t++) {
                    group[t - i] = order[t]; // stable sort keeps ascending indexes
                }
                words[k] = w;
                pos[k] = group;
                k++;
                i = j;
            }
            return new ContextState(tokens, words, pos, generation);
        }
    }

    // ---------------------------------------------------------------------
    // Session
    // ---------------------------------------------------------------------

    public static final class Session {
        private final VocabularyState vocabulary;
        private final ContextState context;

        private Session(VocabularyState vocabulary, ContextState context) {
            this.vocabulary = vocabulary;
            this.context = context;
        }

        public long getVocabularyRevision() {
            return vocabulary.revision;
        }

        public long getContextGeneration() {
            return context.generation;
        }

        public String[] findMatches(String prefix) {
            String p = normalizeLettersOnly(prefix, "prefix");
            String[] words = vocabulary.words;
            int start = lowerBound(words, p);
            int count = 0;
            int end = start;
            while (end < words.length && words[end].startsWith(p)) {
                if (indexOf(context.distinctWords, words[end]) >= 0) {
                    count++;
                }
                end++;
            }
            String[] matches = new String[count];
            int m = 0;
            for (int i = start; i < end; i++) {
                if (indexOf(context.distinctWords, words[i]) >= 0) {
                    matches[m++] = words[i];
                }
            }
            sortWords(matches, new String[matches.length], 0, matches.length, true);
            return matches;
        }

        public int[] dependencies(int tokenIndex) {
            String[] tokens = context.tokens;
            if (tokenIndex < 0 || tokenIndex >= tokens.length) {
                throw new IllegalArgumentException("token index out of range: " + tokenIndex);
            }
            String[] vocab = vocabulary.words;
            int count = 0;
            for (int j = tokenIndex + 1; j < tokens.length; j++) {
                if (indexOf(vocab, tokens[j]) >= 0) {
                    count++;
                }
            }
            int[] result = new int[count];
            int r = 0;
            for (int j = tokenIndex + 1; j < tokens.length; j++) {
                if (indexOf(vocab, tokens[j]) >= 0) {
                    result[r++] = j;
                }
            }
            return result;
        }

        public Snapshot snapshot() {
            return buildSnapshot(vocabulary, context);
        }
    }

    // ---------------------------------------------------------------------
    // Snapshot (detached)
    // ---------------------------------------------------------------------

    public static final class Snapshot {
        private final long vocabularyRevision;
        private final long contextGeneration;
        private final String[] vocabulary;
        private final String[] tokens;
        private final String[] indexedWords;
        private final int[][] occurrences;

        private Snapshot(long vocabularyRevision, long contextGeneration, String[] vocabulary,
                         String[] tokens, String[] indexedWords, int[][] occurrences) {
            this.vocabularyRevision = vocabularyRevision;
            this.contextGeneration = contextGeneration;
            this.vocabulary = vocabulary;
            this.tokens = tokens;
            this.indexedWords = indexedWords;
            this.occurrences = occurrences;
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

        public String[] getIndexedWords() {
            return indexedWords.clone();
        }

        public int[][] getOccurrences() {
            return copyPositions(occurrences);
        }
    }

    private static Snapshot buildSnapshot(VocabularyState v, ContextState c) {
        return new Snapshot(v.revision, c.generation,
                v.words.clone(),
                c.tokens.clone(),
                c.distinctWords.clone(),
                copyPositions(c.positions));
    }

    private static int[][] copyPositions(int[][] src) {
        int[][] out = new int[src.length][];
        for (int i = 0; i < src.length; i++) {
            out[i] = src[i].clone();
        }
        return out;
    }

    // ---------------------------------------------------------------------
    // Preparation helpers (run outside the state monitor)
    // ---------------------------------------------------------------------

    private static String[] prepareVocabulary(String[] words) {
        if (words == null) {
            throw new IllegalArgumentException("words must not be null");
        }
        String[] copy = new String[words.length];
        for (int i = 0; i < words.length; i++) {
            String w = words[i];
            if (w == null) {
                throw new IllegalArgumentException("vocabulary entry must not be null");
            }
            if (w.isEmpty() || !allLetters(w)) {
                throw new IllegalArgumentException("invalid vocabulary word: " + w);
            }
            copy[i] = lower(w);
        }
        sortWords(copy, new String[copy.length], 0, copy.length, false);
        int distinct = 0;
        for (int i = 0; i < copy.length; i++) {
            if (i == 0 || !copy[i].equals(copy[i - 1])) {
                copy[distinct++] = copy[i];
            }
        }
        String[] result = new String[distinct];
        System.arraycopy(copy, 0, result, 0, distinct);
        return result;
    }

    private static String[] tokenize(String sentence) {
        int count = 0;
        boolean inRun = false;
        for (int i = 0; i < sentence.length(); i++) {
            boolean letter = isAsciiLetter(sentence.charAt(i));
            if (letter && !inRun) {
                count++;
            }
            inRun = letter;
        }
        String[] tokens = new String[count];
        int t = 0;
        int start = -1;
        for (int i = 0; i <= sentence.length(); i++) {
            boolean letter = i < sentence.length() && isAsciiLetter(sentence.charAt(i));
            if (letter) {
                if (start < 0) {
                    start = i;
                }
            } else if (start >= 0) {
                tokens[t++] = lower(sentence.substring(start, i));
                start = -1;
            }
        }
        return tokens;
    }

    private static String normalizeLettersOnly(String s, String what) {
        if (s == null) {
            throw new IllegalArgumentException(what + " must not be null");
        }
        if (!allLetters(s)) {
            throw new IllegalArgumentException("invalid " + what + ": " + s);
        }
        return lower(s);
    }

    // ---------------------------------------------------------------------
    // Character, string and search utilities
    // ---------------------------------------------------------------------

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean allLetters(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!isAsciiLetter(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static String lower(String s) {
        char[] c = s.toCharArray();
        for (int i = 0; i < c.length; i++) {
            if (c[i] >= 'A' && c[i] <= 'Z') {
                c[i] = (char) (c[i] + 32);
            }
        }
        return new String(c);
    }

    private static int indexOf(String[] sorted, String key) {
        int lo = 0;
        int hi = sorted.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int cmp = sorted[mid].compareTo(key);
            if (cmp < 0) {
                lo = mid + 1;
            } else if (cmp > 0) {
                hi = mid - 1;
            } else {
                return mid;
            }
        }
        return -1;
    }

    private static int lowerBound(String[] sorted, String key) {
        int lo = 0;
        int hi = sorted.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted[mid].compareTo(key) < 0) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    // Stable merge sort. If lengthFirst, orders by decreasing length then ascending lexical order;
    // otherwise by ascending lexical order.
    private static void sortWords(String[] a, String[] tmp, int lo, int hi, boolean lengthFirst) {
        if (hi - lo < 2) {
            return;
        }
        int mid = (lo + hi) >>> 1;
        sortWords(a, tmp, lo, mid, lengthFirst);
        sortWords(a, tmp, mid, hi, lengthFirst);
        int i = lo;
        int j = mid;
        int k = lo;
        while (i < mid && j < hi) {
            if (wordCompare(a[j], a[i], lengthFirst) < 0) {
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

    private static int wordCompare(String a, String b, boolean lengthFirst) {
        if (lengthFirst && a.length() != b.length()) {
            return b.length() - a.length();
        }
        return a.compareTo(b);
    }

    // Stable merge sort of token indexes by token text (ties keep ascending index order).
    private static void sortIndexesByToken(int[] a, int[] tmp, int lo, int hi, String[] tokens) {
        if (hi - lo < 2) {
            return;
        }
        int mid = (lo + hi) >>> 1;
        sortIndexesByToken(a, tmp, lo, mid, tokens);
        sortIndexesByToken(a, tmp, mid, hi, tokens);
        int i = lo;
        int j = mid;
        int k = lo;
        while (i < mid && j < hi) {
            if (tokens[a[j]].compareTo(tokens[a[i]]) < 0) {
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
}

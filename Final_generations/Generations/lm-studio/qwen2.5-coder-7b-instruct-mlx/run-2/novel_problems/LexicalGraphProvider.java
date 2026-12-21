@LexicalGraphProvider.ThreadSafe
public class LexicalGraphProvider {
    @interface ThreadSafe {}

    private static final String SEPARATOR = "[^a-zA-Z]+";
    private char[] vocabulary;
    private int vocabularyRevision;
    private char[] context;
    private int contextGeneration;
    private TokenIndex index;

    public LexicalGraphProvider() {
        this.vocabulary = new char[0];
        this.vocabularyRevision = 0;
        this.context = new char[0];
        this.contextGeneration = 0;
    }

    public synchronized void replaceVocabulary(String[] words) {
        if (words == null || words.length == 0) {
            throw new IllegalArgumentException("Invalid word array");
        }

        char[] newVocabulary = normalizeAndDeduplicate(words);
        int revision = vocabularyRevision + 1;

        this.vocabulary = newVocabulary;
        this.vocabularyRevision = revision;
    }

    public synchronized void setContext(String sentence) {
        if (sentence == null || sentence.isEmpty()) {
            throw new IllegalArgumentException("Invalid context");
        }

        char[] newContext = tokenize(sentence);
        int generation = contextGeneration + 1;

        this.context = newContext;
        this.index = new TokenIndex(context, vocabulary);
        this.contextGeneration = generation;
    }

    public synchronized Session openSession() {
        return new Session(vocabulary, context, index, vocabularyRevision, contextGeneration);
    }

    public synchronized Snapshot snapshot() {
        return new Snapshot(vocabulary, context, index);
    }

    private char[] normalizeAndDeduplicate(String[] words) {
        StringBuilder sb = new StringBuilder();
        boolean firstWord = true;

        for (String word : words) {
            if (!firstWord) {
                sb.append(" ");
            } else {
                firstWord = false;
            }

            char[] lowercased = word.toLowerCase().toCharArray();
            sb.append(lowercased);
        }

        String normalized = sb.toString();
        return normalized.toCharArray();
    }

    private char[] tokenize(String sentence) {
        String cleaned = sentence.replaceAll(SEPARATOR, " ");
        return cleaned.trim().toLowerCase().toCharArray();
    }

    public static class Session {
        private char[] vocabulary;
        private int vocabularyRevision;
        private TokenIndex index;
        private int contextGeneration;

        public Session(char[] vocabulary, char[] context, TokenIndex index, int vocabularyRevision, int contextGeneration) {
            this.vocabulary = vocabulary;
            this.vocabularyRevision = vocabularyRevision;
            this.index = index;
            this.contextGeneration = contextGeneration;
        }

        public String[] findMatches(String prefix) {
            if (prefix == null || prefix.isEmpty()) {
                throw new IllegalArgumentException("Invalid prefix");
            }

            String lowercasedPrefix = prefix.toLowerCase();
            List<String> matches = new ArrayList<>();

            for (int i = 0; i < index.tokens.length; i++) {
                String token = new String(index.tokens[i]);
                if (token.startsWith(lowercasedPrefix)) {
                    matches.add(token);
                }
            }

            Collections.sort(matches, new Comparator<String>() {
                @Override
                public int compare(String s1, String s2) {
                    if (s1.length() != s2.length()) {
                        return s2.length() - s1.length();
                    }
                    return s1.compareTo(s2);
                }
            });

            return matches.toArray(new String[0]);
        }

        public int[] dependencies(int tokenIndex) {
            if (tokenIndex < 0 || tokenIndex >= index.tokens.length) {
                throw new IllegalArgumentException("Invalid token index");
            }

            List<Integer> dependencies = new ArrayList<>();
            for (int i = tokenIndex; i < index.tokens.length; i++) {
                dependencies.add(i);
            }

            return dependencies.stream().mapToInt(Integer::intValue).toArray();
        }
    }

    public static class TokenIndex {
        char[][] tokens;
        int[] tokenIndices;

        public TokenIndex(char[] context, char[] vocabulary) {
            String cleaned = new String(context).replaceAll(SEPARATOR, " ");
            List<String> tokenList = Arrays.asList(cleaned.split("(?!^)"));
            List<Integer> indexList = new ArrayList<>();

            for (String token : tokenList) {
                if (!token.isEmpty()) {
                    indexList.add(tokenIndices.length);
                    tokens = Arrays.copyOf(tokens, tokens.length + 1);
                    tokens[tokens.length - 1] = token.toCharArray();
                }
            }

            this.tokenIndices = indexList.stream().mapToInt(Integer::intValue).toArray();
        }
    }

    public static class Snapshot {
        char[] vocabulary;
        char[] context;

        public Snapshot(char[] vocabulary, char[] context, TokenIndex index) {
            this.vocabulary = Arrays.copyOf(vocabulary, vocabulary.length);
            this.context = Arrays.copyOf(context, context.length);
        }
    }
}

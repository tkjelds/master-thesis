import java.util.*;

@LexicalGraphProvider.ThreadSafe
public class LexicalGraphProvider {
    @interface ThreadSafe {}

    private final List<String> vocabulary;
    private final List<List<Integer>> contextIndex;
    private long vocabularyRevision;
    private long contextGeneration;

    public LexicalGraphProvider() {
        this.vocabulary = new ArrayList<>();
        this.contextIndex = new ArrayList<>();
        this.vocabularyRevision = 0;
        this.contextGeneration = 0;
    }

    public synchronized void replaceVocabulary(String[] words) {
        if (words == null || Arrays.stream(words).anyMatch(w -> w == null)) {
            throw new IllegalArgumentException("Invalid words array");
        }

        List<String> newVocabulary = Arrays.stream(words)
                .filter(Objects::nonNull)
                .map(String::toLowerCase)
                .distinct()
                .collect(Collectors.toList());

        vocabulary.clear();
        vocabulary.addAll(newVocabulary);
        ++vocabularyRevision;
    }

    public synchronized void setContext(String sentence) {
        if (sentence == null || sentence.isEmpty()) {
            throw new IllegalArgumentException("Invalid context");
        }

        List<String> tokens = Arrays.asList(sentence.split("[^a-zA-Z]+"));
        Map<String, Set<Integer>> tokenMap = new HashMap<>();

        for (int i = 0; i < tokens.size(); ++i) {
            String token = tokens.get(i);
            tokenMap.computeIfAbsent(token, k -> new HashSet<>()).add(i);
        }

        contextIndex.clear();
        for (String token : tokens) {
            if (!tokenMap.containsKey(token)) {
                continue;
            }
            List<Integer> indices = new ArrayList<>(tokenMap.get(token));
            Collections.sort(indices);
            contextIndex.add(indices);
        }
        ++contextGeneration;
    }

    public Session openSession() {
        synchronized (this) {
            return new Session(vocabulary, contextIndex, vocabularyRevision, contextGeneration);
        }
    }

    public synchronized void snapshot() {
        // No-op as the state is already captured by Session
    }

    public static class Session {
        private final List<String> vocabulary;
        private final List<List<Integer>> contextIndex;
        private final long vocabularyRevision;
        private final long contextGeneration;

        public Session(List<String> vocabulary, List<List<Integer>> contextIndex, long vocabularyRevision, long contextGeneration) {
            this.vocabulary = Collections.unmodifiableList(new ArrayList<>(vocabulary));
            this.contextIndex = Collections.unmodifiableList(new ArrayList<>(contextIndex));
            this.vocabularyRevision = vocabularyRevision;
            this.contextGeneration = contextGeneration;
        }

        public List<String> findMatches(String prefix) {
            if (prefix == null) {
                throw new IllegalArgumentException("Invalid prefix");
            }

            List<String> matches = vocabulary.stream()
                    .filter(word -> word.toLowerCase().startsWith(prefix))
                    .collect(Collectors.toList());

            matches.sort((w1, w2) -> {
                int lenDiff = w2.length() - w1.length();
                return (lenDiff != 0) ? lenDiff : w1.compareTo(w2);
            });

            return Collections.unmodifiableList(matches);
        }

        public List<Integer> dependencies(int tokenIndex) {
            if (tokenIndex < 0 || tokenIndex >= contextIndex.size()) {
                throw new IllegalArgumentException("Invalid token index");
            }

            return Collections.unmodifiableList(contextIndex.get(tokenIndex).stream()
                    .filter(i -> i > tokenIndex)
                    .collect(Collectors.toList()));
        }

        public void snapshot() {
            // No-op as the state is already captured by Session
        }
    }

    public static void main(String[] args) {
        LexicalGraphProvider provider = new LexicalGraphProvider();
        provider.replaceVocabulary(new String[]{"apple", "banana", "cherry"});
        provider.setContext("Apple banana apple Cherry");

        Session session = provider.openSession();
        System.out.println(session.findMatches("a")); // ["apple"]
        System.out.println(session.dependencies(1));  // [2]
    }
}

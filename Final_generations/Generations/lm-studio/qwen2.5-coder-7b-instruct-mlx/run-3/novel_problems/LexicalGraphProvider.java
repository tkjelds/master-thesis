@LexicalGraphProvider.ThreadSafe
class LexicalGraphProvider {
    @interface ThreadSafe {}

    private String[] vocabulary = new String[0];
    private int[] context = new int[0];
    private int vocabularyRevision = 0;
    private int contextGeneration = 0;

    public synchronized void replaceVocabulary(String[] words) {
        if (words == null || anyInvalidWord(words)) return;
        String[] newVocabulary = deduplicate(normalize(words));
        vocabularyRevision++;
        this.vocabulary = newVocabulary;
    }

    public synchronized void setContext(String sentence) {
        if (sentence == null || allNonLetter(sentence)) return;
        int[] newContext = tokenize(sentence);
        contextGeneration++;
        this.context = newContext;
    }

    public Session openSession() {
        return new Session();
    }

    private boolean anyInvalidWord(String[] words) {
        for (String word : words) if (!isValidWord(word)) return true;
        return false;
    }

    private boolean isValidWord(String word) {
        return word != null && !word.isEmpty() && allASCII(word);
    }

    private boolean allASCII(String word) {
        for (int i = 0; i < word.length(); i++) if (!Character.isLetter(word.charAt(i))) return false;
        return true;
    }

    private String[] normalize(String[] words) {
        for (int i = 0; i < words.length; i++) words[i] = words[i].toLowerCase();
        return words;
    }

    private String[] deduplicate(String[] words) {
        boolean[] seen = new boolean[26];
        for (String word : words) {
            int idx = word.charAt(0) - 'a';
            if (!seen[idx]) seen[idx] = true;
        }
        int j = 0;
        String[] result = new String[seen.length];
        for (int i = 0; i < seen.length; i++) if (seen[i]) result[j++] = String.valueOf((char) ('a' + i));
        return Arrays.copyOf(result, j);
    }

    private int[] tokenize(String sentence) {
        ArrayList<Integer> result = new ArrayList<>();
        for (int i = 0; i < sentence.length(); ) {
            int j = i;
            while (j < sentence.length() && Character.isLetter(sentence.charAt(j))) j++;
            if (j > i) result.add(j - i);
            i = j + 1;
        }
        return result.stream().mapToInt(i -> i).toArray();
    }

    class Session {
        private int vocabularyRevisionAtOpen;
        private int contextGenerationAtOpen;

        public Session() {
            synchronized (LexicalGraphProvider.this) {
                vocabularyRevisionAtOpen = vocabularyRevision;
                contextGenerationAtOpen = contextGeneration;
            }
        }

        public List<String> findMatches(String prefix) {
            if (prefix == null || !allASCII(prefix)) throw new IllegalArgumentException("Invalid prefix");
            String[] matches = Arrays.stream(vocabulary)
                                        .filter(word -> word.toLowerCase().startsWith(prefix))
                                        .toArray(String[]::new);
            return Arrays.stream(matches)
                           .distinct()
                           .sorted(Comparator.comparingInt((String w) -> -w.length())
                                            .thenComparing(Comparator.naturalOrder()))
                           .collect(Collectors.toList());
        }

        public List<Integer> dependencies(int tokenIndex) {
            if (tokenIndex < 0 || tokenIndex >= context.length) throw new IllegalArgumentException("Invalid token index");
            return Arrays.stream(context)
                           .skip(tokenIndex + 1)
                           .filter(i -> i > tokenIndex)
                           .distinct()
                           .sorted()
                           .boxed()
                           .collect(Collectors.toList());
        }

        public String[] snapshotVocabulary() {
            return Arrays.copyOf(vocabulary, vocabulary.length);
        }

        public int[] snapshotContext() {
            return Arrays.copyOf(context, context.length);
        }
    }
}

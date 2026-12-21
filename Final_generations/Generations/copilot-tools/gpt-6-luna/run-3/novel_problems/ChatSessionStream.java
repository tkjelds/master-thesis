@ChatSessionStream.ThreadSafe
public final class ChatSessionStream {
    @interface ThreadSafe {}

    private final Object membershipLock = new Object();
    private final Object historyLock = new Object();
    private final Object cursorLock = new Object();

    private String[] users = new String[0];
    private int userCount;

    private char[] history = new char[0];
    private int historyLength;
    private Message[] messages = new Message[0];
    private int messageCount;
    private long sequence;

    private int cursor;
    private boolean closed;

    public boolean addUser(String user) {
        validateUser(user);

        synchronized (membershipLock) {
            ensureOpen();
            if (containsUser(user)) {
                return false;
            }
            if (userCount == Integer.MAX_VALUE) {
                throw new IllegalStateException("User capacity exhausted");
            }
            ensureUserCapacity(userCount + 1);
            users[userCount++] = user;
            return true;
        }
    }

    public boolean removeUser(String user) {
        validateUser(user);

        synchronized (membershipLock) {
            ensureOpen();
            for (int i = 0; i < userCount; i++) {
                if (users[i].equals(user)) {
                    int moved = userCount - i - 1;
                    if (moved > 0) {
                        System.arraycopy(users, i + 1, users, i, moved);
                    }
                    users[--userCount] = null;
                    return true;
                }
            }
            return false;
        }
    }

    public long send(String user, String text) {
        validateUser(user);
        validateText(text);

        synchronized (membershipLock) {
            ensureOpen();
            if (!containsUser(user)) {
                throw new IllegalArgumentException("User is not registered");
            }
            synchronized (historyLock) {
                return appendMessage(user, text);
            }
        }
    }

    public long write(String command) {
        if (command == null) {
            throw new NullPointerException("command");
        }

        synchronized (membershipLock) {
            ensureOpen();
        }

        int delimiter = command.indexOf(": ");
        if (delimiter < 0) {
            throw new IllegalArgumentException("Malformed command");
        }

        String user = command.substring(0, delimiter);
        String text = command.substring(delimiter + 2);
        validateUser(user);
        validateText(text);
        return send(user, text);
    }

    public String read(int maxChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }

        synchronized (historyLock) {
            synchronized (cursorLock) {
                int count = Math.min(maxChars, historyLength - cursor);
                String result = new String(history, cursor, count);
                cursor += count;
                return result;
            }
        }
    }

    public void seek(int position) {
        synchronized (historyLock) {
            if (position < 0 || position > historyLength) {
                throw new IllegalArgumentException("Position is outside the history");
            }
            synchronized (cursorLock) {
                cursor = position;
            }
        }
    }

    public void close() {
        synchronized (membershipLock) {
            closed = true;
        }
    }

    public Snapshot snapshot() {
        synchronized (membershipLock) {
            synchronized (historyLock) {
                synchronized (cursorLock) {
                    String[] userCopy = new String[userCount];
                    for (int i = 0; i < userCount; i++) {
                        userCopy[i] = users[i];
                    }

                    Message[] messageCopy = new Message[messageCount];
                    for (int i = 0; i < messageCount; i++) {
                        messageCopy[i] = messages[i];
                    }

                    return new Snapshot(
                            userCopy,
                            messageCopy,
                            new String(history, 0, historyLength),
                            cursor,
                            sequence,
                            closed
                    );
                }
            }
        }
    }

    private long appendMessage(String user, String text) {
        if (sequence == Long.MAX_VALUE) {
            throw new IllegalStateException("Sequence numbers exhausted");
        }
        if (messageCount == Integer.MAX_VALUE) {
            throw new IllegalStateException("Message capacity exhausted");
        }

        String line = user + ": " + text + "\n";
        if (line.length() > Integer.MAX_VALUE - historyLength) {
            throw new IllegalStateException("History capacity exhausted");
        }

        int newHistoryLength = historyLength + line.length();
        ensureHistoryCapacity(newHistoryLength);
        ensureMessageCapacity(messageCount + 1);

        long nextSequence = sequence + 1;
        Message message = new Message(nextSequence, user, text);

        for (int i = 0; i < line.length(); i++) {
            history[historyLength + i] = line.charAt(i);
        }
        messages[messageCount] = message;
        messageCount++;
        historyLength = newHistoryLength;
        sequence = nextSequence;
        return nextSequence;
    }

    private boolean containsUser(String user) {
        for (int i = 0; i < userCount; i++) {
            if (users[i].equals(user)) {
                return true;
            }
        }
        return false;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Session is closed");
        }
    }

    private void ensureUserCapacity(int needed) {
        if (needed <= users.length) {
            return;
        }
        String[] expanded = new String[grownCapacity(users.length, needed)];
        for (int i = 0; i < userCount; i++) {
            expanded[i] = users[i];
        }
        users = expanded;
    }

    private void ensureHistoryCapacity(int needed) {
        if (needed <= history.length) {
            return;
        }
        char[] expanded = new char[grownCapacity(history.length, needed)];
        for (int i = 0; i < historyLength; i++) {
            expanded[i] = history[i];
        }
        history = expanded;
    }

    private void ensureMessageCapacity(int needed) {
        if (needed <= messages.length) {
            return;
        }
        Message[] expanded = new Message[grownCapacity(messages.length, needed)];
        for (int i = 0; i < messageCount; i++) {
            expanded[i] = messages[i];
        }
        messages = expanded;
    }

    private static int grownCapacity(int current, int needed) {
        int capacity = current == 0 ? 8 : current;
        while (capacity < needed) {
            if (capacity > Integer.MAX_VALUE / 2) {
                capacity = Integer.MAX_VALUE;
            } else {
                capacity *= 2;
            }
            if (capacity < needed && capacity == Integer.MAX_VALUE) {
                throw new IllegalStateException("Capacity exhausted");
            }
        }
        return capacity;
    }

    private static void validateUser(String user) {
        if (user == null) {
            throw new NullPointerException("user");
        }
        if (user.length() == 0) {
            throw new IllegalArgumentException("User must not be empty");
        }
        for (int i = 0; i < user.length(); i++) {
            char c = user.charAt(i);
            if (c == ':' || c == '\r' || c == '\n') {
                throw new IllegalArgumentException("Invalid username");
            }
        }
    }

    private static void validateText(String text) {
        if (text == null) {
            throw new NullPointerException("text");
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r' || c == '\n') {
                throw new IllegalArgumentException("Invalid message text");
            }
        }
    }

    public static final class Message {
        public final long sequence;
        public final String user;
        public final String text;

        private Message(long sequence, String user, String text) {
            this.sequence = sequence;
            this.user = user;
            this.text = text;
        }

        public long sequence() {
            return sequence;
        }

        public String user() {
            return user;
        }

        public String text() {
            return text;
        }
    }

    public static final class Snapshot {
        public final String[] users;
        public final Message[] messages;
        public final String text;
        public final int cursor;
        public final long sequence;
        public final boolean closed;

        private Snapshot(
                String[] users,
                Message[] messages,
                String text,
                int cursor,
                long sequence,
                boolean closed
        ) {
            this.users = users;
            this.messages = messages;
            this.text = text;
            this.cursor = cursor;
            this.sequence = sequence;
            this.closed = closed;
        }

        public String[] users() {
            String[] copy = new String[users.length];
            for (int i = 0; i < users.length; i++) {
                copy[i] = users[i];
            }
            return copy;
        }

        public Message[] messages() {
            Message[] copy = new Message[messages.length];
            for (int i = 0; i < messages.length; i++) {
                copy[i] = messages[i];
            }
            return copy;
        }

        public String text() {
            return text;
        }

        public int cursor() {
            return cursor;
        }

        public long sequence() {
            return sequence;
        }

        public boolean closed() {
            return closed;
        }
    }
}

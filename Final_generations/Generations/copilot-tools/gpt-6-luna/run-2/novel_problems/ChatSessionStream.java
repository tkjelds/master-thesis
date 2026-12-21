@ChatSessionStream.ThreadSafe
public class ChatSessionStream {
    @interface ThreadSafe {}

    private final Object usersLock = new Object();
    private final Object historyLock = new Object();

    private String[] users = new String[0];
    private int userCount;

    private final StringBuilder history = new StringBuilder();
    private MessageRecord[] messages = new MessageRecord[0];
    private int messageCount;
    private int cursor;
    private long currentSequence;
    private boolean closed;

    public boolean addUser(String user) {
        requireNonNull(user, "user");
        validateUser(user);

        synchronized (usersLock) {
            ensureOpen();
            if (findUser(user) >= 0) {
                return false;
            }

            if (userCount == users.length) {
                users = grow(users, userCount + 1);
            }
            users[userCount++] = user;
            return true;
        }
    }

    public boolean removeUser(String user) {
        requireNonNull(user, "user");
        validateUser(user);

        synchronized (usersLock) {
            ensureOpen();
            int index = findUser(user);
            if (index < 0) {
                return false;
            }

            for (int i = index; i < userCount - 1; i++) {
                users[i] = users[i + 1];
            }
            users[--userCount] = null;
            return true;
        }
    }

    public long send(String user, String text) {
        requireNonNull(user, "user");
        requireNonNull(text, "text");

        synchronized (usersLock) {
            ensureOpen();
            validateUser(user);
            validateText(text);
            if (findUser(user) < 0) {
                throw new IllegalArgumentException("User is not registered");
            }

            synchronized (historyLock) {
                return appendMessage(user, text);
            }
        }
    }

    public long write(String command) {
        requireNonNull(command, "command");

        synchronized (usersLock) {
            ensureOpen();
            int delimiter = command.indexOf(": ");
            if (delimiter < 0) {
                throw new IllegalArgumentException("Malformed command");
            }

            String user = command.substring(0, delimiter);
            String text = command.substring(delimiter + 2);
            validateUser(user);
            validateText(text);
            if (findUser(user) < 0) {
                throw new IllegalArgumentException("User is not registered");
            }

            synchronized (historyLock) {
                return appendMessage(user, text);
            }
        }
    }

    public String read(int maxChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }

        synchronized (historyLock) {
            int end = cursor + Math.min(maxChars, history.length() - cursor);
            String result = history.substring(cursor, end);
            cursor = end;
            return result;
        }
    }

    public void seek(int position) {
        synchronized (historyLock) {
            if (position < 0 || position > history.length()) {
                throw new IllegalArgumentException("Position is outside the history");
            }
            cursor = position;
        }
    }

    public void close() {
        synchronized (usersLock) {
            closed = true;
        }
    }

    public Snapshot snapshot() {
        synchronized (usersLock) {
            synchronized (historyLock) {
                String[] userCopy = new String[userCount];
                for (int i = 0; i < userCount; i++) {
                    userCopy[i] = users[i];
                }

                MessageRecord[] messageCopy = new MessageRecord[messageCount];
                for (int i = 0; i < messageCount; i++) {
                    messageCopy[i] = messages[i];
                }

                return new Snapshot(
                    userCopy,
                    messageCopy,
                    history.toString(),
                    cursor,
                    currentSequence,
                    closed
                );
            }
        }
    }

    private long appendMessage(String user, String text) {
        if (currentSequence == Long.MAX_VALUE) {
            throw new IllegalStateException("Sequence numbers are exhausted");
        }

        long nextSequence = currentSequence + 1;
        String line = user + ": " + text + "\n";
        if (line.length() > Integer.MAX_VALUE - history.length()) {
            throw new IllegalStateException("History is too large");
        }

        history.ensureCapacity(history.length() + line.length());
        if (messageCount == messages.length) {
            messages = grow(messages, messageCount + 1);
        }

        MessageRecord record = new MessageRecord(nextSequence, user, text);
        history.append(line);
        messages[messageCount++] = record;
        currentSequence = nextSequence;
        return nextSequence;
    }

    private int findUser(String user) {
        for (int i = 0; i < userCount; i++) {
            if (users[i].equals(user)) {
                return i;
            }
        }
        return -1;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Session is closed");
        }
    }

    private static void validateUser(String user) {
        if (user.length() == 0) {
            throw new IllegalArgumentException("User must not be empty");
        }
        for (int i = 0; i < user.length(); i++) {
            char c = user.charAt(i);
            if (c == ':' || c == '\r' || c == '\n') {
                throw new IllegalArgumentException("Invalid user");
            }
        }
    }

    private static void validateText(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r' || c == '\n') {
                throw new IllegalArgumentException("Invalid message text");
            }
        }
    }

    private static void requireNonNull(Object value, String name) {
        if (value == null) {
            throw new NullPointerException(name);
        }
    }

    private static String[] grow(String[] source, int minimumCapacity) {
        int capacity = source.length == 0 ? 4 : source.length * 2;
        if (capacity < minimumCapacity || capacity < 0) {
            capacity = minimumCapacity;
        }
        String[] result = new String[capacity];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static MessageRecord[] grow(MessageRecord[] source, int minimumCapacity) {
        int capacity = source.length == 0 ? 4 : source.length * 2;
        if (capacity < minimumCapacity || capacity < 0) {
            capacity = minimumCapacity;
        }
        MessageRecord[] result = new MessageRecord[capacity];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    public static final class MessageRecord {
        public final long sequence;
        public final String user;
        public final String text;

        private MessageRecord(long sequence, String user, String text) {
            this.sequence = sequence;
            this.user = user;
            this.text = text;
        }
    }

    public static final class Snapshot {
        public final String[] users;
        public final MessageRecord[] messages;
        public final String text;
        public final int cursor;
        public final long currentSequence;
        public final boolean closed;

        private Snapshot(
            String[] users,
            MessageRecord[] messages,
            String text,
            int cursor,
            long currentSequence,
            boolean closed
        ) {
            this.users = users;
            this.messages = messages;
            this.text = text;
            this.cursor = cursor;
            this.currentSequence = currentSequence;
            this.closed = closed;
        }
    }
}

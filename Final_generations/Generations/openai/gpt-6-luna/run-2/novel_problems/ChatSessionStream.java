@ChatSessionStream.ThreadSafe
public final class ChatSessionStream {
    @interface ThreadSafe {}

    private final Object lifecycleLock = new Object();
    private final Object cursorLock = new Object();

    private String[] users = new String[4];
    private int userCount;
    private volatile HistoryState history = new HistoryState("", new MessageRecord[0], 0L);
    private int cursor;
    private boolean closed;

    public ChatSessionStream() {
    }

    public boolean addUser(String user) {
        validateUser(user);

        synchronized (lifecycleLock) {
            ensureOpen();

            if (findUser(user) >= 0) {
                return false;
            }

            if (userCount == users.length) {
                String[] expanded = new String[users.length * 2];
                for (int i = 0; i < userCount; i++) {
                    expanded[i] = users[i];
                }
                users = expanded;
            }

            users[userCount++] = user;
            return true;
        }
    }

    public boolean removeUser(String user) {
        validateUser(user);

        synchronized (lifecycleLock) {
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
        validateUser(user);
        validateText(text);

        synchronized (lifecycleLock) {
            ensureOpen();
            return sendLocked(user, text);
        }
    }

    public long write(String command) {
        if (command == null) {
            throw new IllegalArgumentException("command must not be null");
        }

        synchronized (lifecycleLock) {
            ensureOpen();

            int delimiter = command.indexOf(": ");
            if (delimiter <= 0) {
                throw new IllegalArgumentException("malformed command");
            }

            String user = command.substring(0, delimiter);
            String text = command.substring(delimiter + 2);
            validateUser(user);
            validateText(text);

            return sendLocked(user, text);
        }
    }

    public String read(int maxChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }

        synchronized (cursorLock) {
            HistoryState current = history;
            int available = current.text.length() - cursor;
            int count = Math.min(maxChars, available);
            if (count == 0) {
                return "";
            }

            String result = current.text.substring(cursor, cursor + count);
            cursor += count;
            return result;
        }
    }

    public void seek(int position) {
        synchronized (cursorLock) {
            int length = history.text.length();
            if (position < 0 || position > length) {
                throw new IllegalArgumentException("position is outside the history");
            }
            cursor = position;
        }
    }

    public void close() {
        synchronized (lifecycleLock) {
            closed = true;
        }
    }

    public Snapshot snapshot() {
        synchronized (lifecycleLock) {
            synchronized (cursorLock) {
                String[] userCopy = new String[userCount];
                for (int i = 0; i < userCount; i++) {
                    userCopy[i] = users[i];
                }

                HistoryState current = history;
                return new Snapshot(
                        userCopy,
                        current.messages,
                        current.text,
                        cursor,
                        current.sequence,
                        closed);
            }
        }
    }

    private long sendLocked(String user, String text) {
        if (findUser(user) < 0) {
            throw new IllegalArgumentException("user is not registered");
        }

        HistoryState current = history;
        if (current.sequence == Long.MAX_VALUE) {
            throw new IllegalStateException("sequence numbers are exhausted");
        }

        long nextSequence = current.sequence + 1;
        MessageRecord record = new MessageRecord(nextSequence, user, text);
        MessageRecord[] expanded = new MessageRecord[current.messages.length + 1];
        for (int i = 0; i < current.messages.length; i++) {
            expanded[i] = current.messages[i];
        }
        expanded[expanded.length - 1] = record;

        String line = user + ": " + text + "\n";
        HistoryState next = new HistoryState(current.text + line, expanded, nextSequence);
        history = next;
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
            throw new IllegalStateException("session is closed");
        }
    }

    private static void validateUser(String user) {
        if (user == null || user.length() == 0) {
            throw new IllegalArgumentException("user must be nonempty");
        }
        for (int i = 0; i < user.length(); i++) {
            char c = user.charAt(i);
            if (c == ':' || c == '\r' || c == '\n') {
                throw new IllegalArgumentException("invalid user");
            }
        }
    }

    private static void validateText(String text) {
        if (text == null) {
            throw new IllegalArgumentException("text must not be null");
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r' || c == '\n') {
                throw new IllegalArgumentException("text must not contain CR or LF");
            }
        }
    }

    private static final class HistoryState {
        final String text;
        final MessageRecord[] messages;
        final long sequence;

        HistoryState(String text, MessageRecord[] messages, long sequence) {
            this.text = text;
            this.messages = messages;
            this.sequence = sequence;
        }
    }

    public static final class MessageRecord {
        public final long sequence;
        public final String user;
        public final String text;

        public MessageRecord(long sequence, String user, String text) {
            this.sequence = sequence;
            this.user = user;
            this.text = text;
        }

        public long getSequence() {
            return sequence;
        }

        public String getUser() {
            return user;
        }

        public String getText() {
            return text;
        }
    }

    public static final class Snapshot {
        public final String[] users;
        public final MessageRecord[] messages;
        public final String text;
        public final int cursor;
        public final long sequence;
        public final boolean closed;

        private Snapshot(
                String[] users,
                MessageRecord[] messages,
                String text,
                int cursor,
                long sequence,
                boolean closed) {
            this.users = copyUsers(users);
            this.messages = copyMessages(messages);
            this.text = text;
            this.cursor = cursor;
            this.sequence = sequence;
            this.closed = closed;
        }

        public String[] getUsers() {
            return copyUsers(users);
        }

        public MessageRecord[] getMessages() {
            return copyMessages(messages);
        }

        public String getText() {
            return text;
        }

        public int getCursor() {
            return cursor;
        }

        public long getSequence() {
            return sequence;
        }

        public long getCurrentSequence() {
            return sequence;
        }

        public boolean isClosed() {
            return closed;
        }

        private static String[] copyUsers(String[] source) {
            String[] copy = new String[source.length];
            for (int i = 0; i < source.length; i++) {
                copy[i] = source[i];
            }
            return copy;
        }

        private static MessageRecord[] copyMessages(MessageRecord[] source) {
            MessageRecord[] copy = new MessageRecord[source.length];
            for (int i = 0; i < source.length; i++) {
                MessageRecord record = source[i];
                copy[i] = new MessageRecord(record.sequence, record.user, record.text);
            }
            return copy;
        }
    }
}

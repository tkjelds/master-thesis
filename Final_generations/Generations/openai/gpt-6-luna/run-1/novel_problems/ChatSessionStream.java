@ChatSessionStream.ThreadSafe
public final class ChatSessionStream {
    @interface ThreadSafe {}

    private final Object usersLock = new Object();
    private final Object historyLock = new Object();

    private String[] users = new String[4];
    private int userCount;

    private MessageRecord[] records = new MessageRecord[4];
    private int recordCount;

    private char[] history = new char[16];
    private int historyLength;
    private int cursor;

    private long currentSequence;
    private boolean closed;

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
        public final long sequence;
        public final long currentSequence;
        public final boolean closed;

        private Snapshot(String[] users, MessageRecord[] messages, String text,
                         int cursor, long sequence, boolean closed) {
            this.users = users;
            this.messages = messages;
            this.text = text;
            this.cursor = cursor;
            this.sequence = sequence;
            this.currentSequence = sequence;
            this.closed = closed;
        }

        public String[] getUsers() {
            String[] copy = new String[users.length];
            for (int i = 0; i < users.length; i++) {
                copy[i] = users[i];
            }
            return copy;
        }

        public MessageRecord[] getMessages() {
            MessageRecord[] copy = new MessageRecord[messages.length];
            for (int i = 0; i < messages.length; i++) {
                MessageRecord message = messages[i];
                copy[i] = new MessageRecord(message.sequence, message.user, message.text);
            }
            return copy;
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

        public boolean isClosed() {
            return closed;
        }
    }

    public boolean addUser(String user) {
        rejectNull(user, "user");
        synchronized (usersLock) {
            ensureOpen();
            validateUser(user);

            if (findUser(user) >= 0) {
                return false;
            }

            ensureUserCapacity(userCount + 1);
            users[userCount++] = user;
            return true;
        }
    }

    public boolean removeUser(String user) {
        rejectNull(user, "user");
        synchronized (usersLock) {
            ensureOpen();
            validateUser(user);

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
        rejectNull(user, "user");
        rejectNull(text, "text");

        synchronized (usersLock) {
            ensureOpen();
            validateUser(user);
            validateText(text);
            return sendLocked(user, text);
        }
    }

    public long write(String command) {
        rejectNull(command, "command");

        synchronized (usersLock) {
            ensureOpen();

            int delimiter = -1;
            for (int i = 0; i + 1 < command.length(); i++) {
                if (command.charAt(i) == ':' && command.charAt(i + 1) == ' ') {
                    delimiter = i;
                    break;
                }
            }
            if (delimiter < 0) {
                throw new IllegalArgumentException("Malformed command");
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

        synchronized (historyLock) {
            int available = historyLength - cursor;
            int count = available < maxChars ? available : maxChars;
            String result = new String(history, cursor, count);
            cursor += count;
            return result;
        }
    }

    public void seek(int position) {
        synchronized (historyLock) {
            if (position < 0 || position > historyLength) {
                throw new IllegalArgumentException("position is outside the history");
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

                MessageRecord[] recordCopy = new MessageRecord[recordCount];
                for (int i = 0; i < recordCount; i++) {
                    MessageRecord record = records[i];
                    recordCopy[i] = new MessageRecord(
                            record.sequence, record.user, record.text);
                }

                String textCopy = new String(history, 0, historyLength);
                return new Snapshot(userCopy, recordCopy, textCopy, cursor,
                        currentSequence, closed);
            }
        }
    }

    private long sendLocked(String user, String text) {
        if (findUser(user) < 0) {
            throw new IllegalArgumentException("User is not registered");
        }
        if (currentSequence == Long.MAX_VALUE) {
            throw new IllegalStateException("Sequence numbers are exhausted");
        }

        long nextSequence = currentSequence + 1;
        MessageRecord record = new MessageRecord(nextSequence, user, text);
        String formatted = user + ": " + text + "\n";
        long requiredHistoryLength = (long) historyLength + formatted.length();

        if (requiredHistoryLength > Integer.MAX_VALUE) {
            throw new IllegalStateException("History is too large");
        }
        if (recordCount == Integer.MAX_VALUE) {
            throw new IllegalStateException("Message history is too large");
        }

        synchronized (historyLock) {
            ensureRecordCapacity(recordCount + 1);
            ensureHistoryCapacity((int) requiredHistoryLength);

            for (int i = 0; i < formatted.length(); i++) {
                history[historyLength + i] = formatted.charAt(i);
            }
            records[recordCount] = record;

            historyLength = (int) requiredHistoryLength;
            recordCount++;
            currentSequence = nextSequence;
        }
        return nextSequence;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Session is closed");
        }
    }

    private int findUser(String user) {
        for (int i = 0; i < userCount; i++) {
            if (users[i].equals(user)) {
                return i;
            }
        }
        return -1;
    }

    private void ensureUserCapacity(int needed) {
        if (needed <= users.length) {
            return;
        }
        int capacity = grownCapacity(users.length, needed);
        String[] replacement = new String[capacity];
        for (int i = 0; i < userCount; i++) {
            replacement[i] = users[i];
        }
        users = replacement;
    }

    private void ensureRecordCapacity(int needed) {
        if (needed <= records.length) {
            return;
        }
        int capacity = grownCapacity(records.length, needed);
        MessageRecord[] replacement = new MessageRecord[capacity];
        for (int i = 0; i < recordCount; i++) {
            replacement[i] = records[i];
        }
        records = replacement;
    }

    private void ensureHistoryCapacity(int needed) {
        if (needed <= history.length) {
            return;
        }
        int capacity = grownCapacity(history.length, needed);
        char[] replacement = new char[capacity];
        for (int i = 0; i < historyLength; i++) {
            replacement[i] = history[i];
        }
        history = replacement;
    }

    private static int grownCapacity(int current, int needed) {
        long capacity = current == 0 ? 4L : (long) current * 2L;
        if (capacity < needed) {
            capacity = needed;
        }
        if (capacity > Integer.MAX_VALUE) {
            capacity = Integer.MAX_VALUE;
        }
        if (capacity < needed) {
            throw new IllegalStateException("Capacity exhausted");
        }
        return (int) capacity;
    }

    private static void validateUser(String user) {
        if (user.length() == 0) {
            throw new IllegalArgumentException("Username must not be empty");
        }
        for (int i = 0; i < user.length(); i++) {
            char ch = user.charAt(i);
            if (ch == ':' || ch == '\r' || ch == '\n') {
                throw new IllegalArgumentException("Invalid username");
            }
        }
    }

    private static void validateText(String text) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\r' || ch == '\n') {
                throw new IllegalArgumentException("Invalid message text");
            }
        }
    }

    private static void rejectNull(Object value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
    }
}

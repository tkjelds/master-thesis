@ChatSessionStream.ThreadSafe
public final class ChatSessionStream {
    @interface ThreadSafe {}

    private final Object appendLock = new Object();
    private final Object membershipLock = new Object();
    private final Object historyLock = new Object();

    private String[] users = new String[8];
    private int userCount;

    private MessageRecord[] records = new MessageRecord[8];
    private int recordCount;
    private final StringBuilder history = new StringBuilder();
    private int cursor;
    private long sequence;
    private boolean closed;

    public boolean addUser(String user) {
        validateUser(user);
        synchronized (membershipLock) {
            ensureOpen();
            if (findUser(user) >= 0) {
                return false;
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

        synchronized (appendLock) {
            synchronized (membershipLock) {
                ensureOpen();
                if (findUser(user) < 0) {
                    throw new IllegalArgumentException("User is not registered");
                }
                if (sequence == Long.MAX_VALUE) {
                    throw new IllegalStateException("Sequence numbers exhausted");
                }

                long assignedSequence = sequence + 1;
                MessageRecord record = new MessageRecord(assignedSequence, user, text);
                synchronized (historyLock) {
                    ensureRecordCapacity(recordCount + 1);
                    history.append(user).append(": ").append(text).append('\n');
                    records[recordCount++] = record;
                    sequence = assignedSequence;
                }
                return assignedSequence;
            }
        }
    }

    public long write(String command) {
        if (command == null) {
            throw new IllegalArgumentException("Command must not be null");
        }
        int delimiter = command.indexOf(": ");
        if (delimiter <= 0) {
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
            int available = history.length() - cursor;
            int count = Math.min(maxChars, available);
            String result = history.substring(cursor, cursor + count);
            cursor += count;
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
        synchronized (appendLock) {
            synchronized (membershipLock) {
                closed = true;
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (appendLock) {
            synchronized (membershipLock) {
                synchronized (historyLock) {
                    String[] copiedUsers = new String[userCount];
                    for (int i = 0; i < userCount; i++) {
                        copiedUsers[i] = users[i];
                    }

                    MessageRecord[] copiedRecords = new MessageRecord[recordCount];
                    for (int i = 0; i < recordCount; i++) {
                        copiedRecords[i] = records[i];
                    }

                    return new Snapshot(
                            copiedUsers,
                            copiedRecords,
                            history.toString(),
                            cursor,
                            sequence,
                            closed);
                }
            }
        }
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
        int newCapacity = users.length * 2;
        if (newCapacity < needed) {
            newCapacity = needed;
        }
        String[] expanded = new String[newCapacity];
        for (int i = 0; i < userCount; i++) {
            expanded[i] = users[i];
        }
        users = expanded;
    }

    private void ensureRecordCapacity(int needed) {
        if (needed <= records.length) {
            return;
        }
        int newCapacity = records.length * 2;
        if (newCapacity < needed) {
            newCapacity = needed;
        }
        MessageRecord[] expanded = new MessageRecord[newCapacity];
        for (int i = 0; i < recordCount; i++) {
            expanded[i] = records[i];
        }
        records = expanded;
    }

    private static void validateUser(String user) {
        if (user == null || user.length() == 0) {
            throw new IllegalArgumentException("User must be nonempty and non-null");
        }
        for (int i = 0; i < user.length(); i++) {
            char c = user.charAt(i);
            if (c == ':' || c == '\r' || c == '\n') {
                throw new IllegalArgumentException("Invalid character in user");
            }
        }
    }

    private static void validateText(String text) {
        if (text == null) {
            throw new IllegalArgumentException("Text must not be null");
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r' || c == '\n') {
                throw new IllegalArgumentException("Text must not contain CR or LF");
            }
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
        public final MessageRecord[] messages;
        public final String text;
        public final int cursor;
        public final long sequence;
        public final long currentSequence;
        public final boolean closed;

        private Snapshot(
                String[] users,
                MessageRecord[] messages,
                String text,
                int cursor,
                long sequence,
                boolean closed) {
            this.users = users;
            this.messages = messages;
            this.text = text;
            this.cursor = cursor;
            this.sequence = sequence;
            this.currentSequence = sequence;
            this.closed = closed;
        }

        public String[] users() {
            return copyUsers(users);
        }

        public MessageRecord[] messages() {
            return copyMessages(messages);
        }

        public MessageRecord[] records() {
            return copyMessages(messages);
        }

        public String text() {
            return text;
        }

        public String history() {
            return text;
        }

        public int cursor() {
            return cursor;
        }

        public long sequence() {
            return sequence;
        }

        public long currentSequence() {
            return currentSequence;
        }

        public boolean closed() {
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
                copy[i] = source[i];
            }
            return copy;
        }
    }
}

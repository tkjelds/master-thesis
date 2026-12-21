@ChatSessionStream.ThreadSafe
public class ChatSessionStream {
    @interface ThreadSafe {}

    public static final class MessageRecord {
        public final long sequence;
        public final String user;
        public final String text;

        private MessageRecord(long sequence, String user, String text) {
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

        private Snapshot(String[] users, MessageRecord[] messages, String text,
                         int cursor, long sequence, boolean closed) {
            this.users = users;
            this.messages = messages;
            this.text = text;
            this.cursor = cursor;
            this.sequence = sequence;
            this.closed = closed;
        }

        public String[] getUsers() {
            return users.clone();
        }

        public MessageRecord[] getMessages() {
            return messages.clone();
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

    /*
     * History nodes are immutable. Publishing the tail publishes both the
     * structured record and its text together.
     */
    private static final class History {
        final History previous;
        final MessageRecord record;
        final String line;
        final int length;
        final int count;
        final long sequence;

        History(History previous, MessageRecord record, String line,
                int length, int count, long sequence) {
            this.previous = previous;
            this.record = record;
            this.line = line;
            this.length = length;
            this.count = count;
            this.sequence = sequence;
        }
    }

    private final Object stateLock = new Object();
    private final Object cursorLock = new Object();

    // Protected by stateLock.
    private String[] users = new String[4];
    private int userCount;
    private boolean closed;

    // Immutable histories may be read without stateLock.
    private volatile History history = new History(null, null, null, 0, 0, 0);

    // Protected by cursorLock.
    private int cursor;

    public boolean addUser(String user) {
        synchronized (stateLock) {
            requireOpen();
            validateUser(user);
            if (findUser(user) >= 0) {
                return false;
            }

            if (userCount == users.length) {
                if (users.length == Integer.MAX_VALUE) {
                    throw new IllegalStateException("User capacity exhausted");
                }
                long doubled = (long) users.length * 2;
                int newCapacity = doubled > Integer.MAX_VALUE
                        ? Integer.MAX_VALUE : (int) doubled;
                String[] expanded = new String[newCapacity];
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
        synchronized (stateLock) {
            requireOpen();
            validateUser(user);
            int index = findUser(user);
            if (index < 0) {
                return false;
            }

            for (int i = index + 1; i < userCount; i++) {
                users[i - 1] = users[i];
            }
            users[--userCount] = null;
            return true;
        }
    }

    public long send(String user, String text) {
        synchronized (stateLock) {
            requireOpen();
            return sendLocked(user, text);
        }
    }

    public long write(String command) {
        synchronized (stateLock) {
            requireOpen();
            if (command == null) {
                throw new IllegalArgumentException("Command must not be null");
            }
            int delimiter = command.indexOf(": ");
            if (delimiter < 0) {
                throw new IllegalArgumentException("Malformed command");
            }
            String user = command.substring(0, delimiter);
            String text = command.substring(delimiter + 2);
            return sendLocked(user, text);
        }
    }

    public String read(int maxChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }

        synchronized (cursorLock) {
            History tail = history;
            int available = tail.length - cursor;
            int count = available < maxChars ? available : maxChars;
            if (count == 0) {
                return "";
            }

            int start = cursor;
            int end = start + count;
            char[] result = new char[count];
            History node = tail;

            while (node.record != null && end > start) {
                int nodeStart = node.length - node.line.length();
                if (nodeStart < end && node.length > start) {
                    int from = start > nodeStart ? start : nodeStart;
                    int to = end < node.length ? end : node.length;
                    node.line.getChars(from - nodeStart, to - nodeStart,
                                       result, from - start);
                    end = from;
                }
                node = node.previous;
            }

            String value = new String(result);
            cursor = start + count;
            return value;
        }
    }

    public void seek(int position) {
        synchronized (cursorLock) {
            int length = history.length;
            if (position < 0 || position > length) {
                throw new IllegalArgumentException("Position outside history");
            }
            cursor = position;
        }
    }

    public void close() {
        synchronized (stateLock) {
            closed = true;
        }
    }

    public Snapshot snapshot() {
        String[] copiedUsers;
        History tail;
        int copiedCursor;
        boolean copiedClosed;

        // Lock order is always stateLock followed by cursorLock.
        synchronized (stateLock) {
            synchronized (cursorLock) {
                copiedUsers = new String[userCount];
                for (int i = 0; i < userCount; i++) {
                    copiedUsers[i] = users[i];
                }
                tail = history;
                copiedCursor = cursor;
                copiedClosed = closed;
            }
        }

        // The captured history is immutable, so copying it needs no lock.
        MessageRecord[] records = new MessageRecord[tail.count];
        char[] characters = new char[tail.length];
        History node = tail;
        int index = tail.count;
        while (node.record != null) {
            records[--index] = node.record;
            int start = node.length - node.line.length();
            node.line.getChars(0, node.line.length(), characters, start);
            node = node.previous;
        }

        return new Snapshot(copiedUsers, records, new String(characters),
                            copiedCursor, tail.sequence, copiedClosed);
    }

    private long sendLocked(String user, String text) {
        validateUser(user);
        validateText(text);
        if (findUser(user) < 0) {
            throw new IllegalArgumentException("User is not registered");
        }

        History old = history;
        if (old.sequence == Long.MAX_VALUE) {
            throw new IllegalStateException("Sequence numbers exhausted");
        }

        long lineLength = (long) user.length() + text.length() + 3;
        long newLength = (long) old.length + lineLength;
        if (newLength > Integer.MAX_VALUE || old.count == Integer.MAX_VALUE) {
            throw new IllegalStateException("History capacity exhausted");
        }

        long sequence = old.sequence + 1;
        String line = user + ": " + text + "\n";
        MessageRecord record = new MessageRecord(sequence, user, text);
        History updated = new History(old, record, line, (int) newLength,
                                      old.count + 1, sequence);
        history = updated;
        return sequence;
    }

    private void requireOpen() {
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

    private static void validateUser(String user) {
        if (user == null || user.length() == 0) {
            throw new IllegalArgumentException("Invalid user");
        }
        for (int i = 0; i < user.length(); i++) {
            char c = user.charAt(i);
            if (c == ':' || c == '\r' || c == '\n') {
                throw new IllegalArgumentException("Invalid user");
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
                throw new IllegalArgumentException("Invalid text");
            }
        }
    }
}

@ChatSessionStream.ThreadSafe
public final class ChatSessionStream {
    @interface ThreadSafe {}


    public static final class MessageRecord {
        private final long sequence;
        private final String user;
        private final String text;
        private final int startOffset;

        MessageRecord(long sequence, String user, String text, int startOffset) {
            this.sequence = sequence;
            this.user = user;
            this.text = text;
            this.startOffset = startOffset;
        }

        public long getSequence() { return sequence; }
        public String getUser() { return user; }
        public String getText() { return text; }
        public int getStartOffset() { return startOffset; }
    }

    public static final class Snapshot {
        private final String[] users;
        private final MessageRecord[] messages;
        private final String text;
        private final int cursor;
        private final long lastSequence;
        private final boolean closed;

        Snapshot(String[] users, MessageRecord[] messages, String text,
                 int cursor, long lastSequence, boolean closed) {
            this.users = users;
            this.messages = messages;
            this.text = text;
            this.cursor = cursor;
            this.lastSequence = lastSequence;
            this.closed = closed;
        }

        public String[] getUsers() {
            String[] copy = new String[users.length];
            System.arraycopy(users, 0, copy, 0, users.length);
            return copy;
        }

        public MessageRecord[] getMessages() {
            MessageRecord[] copy = new MessageRecord[messages.length];
            System.arraycopy(messages, 0, copy, 0, messages.length);
            return copy;
        }

        public String getText() { return text; }
        public int getCursor() { return cursor; }
        public long getLastSequence() { return lastSequence; }
        public boolean isClosed() { return closed; }
    }

    // Lock order: userLock before histLock, always.
    private final Object userLock = new Object();
    private final Object histLock = new Object();

    // Guarded by userLock (membership and closed flag, closed also written under histLock).
    private String[] users = new String[8];
    private int userCount = 0;
    private boolean closed = false;

    // Guarded by histLock.
    private char[] text = new char[64];
    private int textLen = 0;
    private MessageRecord[] records = new MessageRecord[8];
    private int recordCount = 0;
    private long lastSequence = 0L;
    private boolean sequenceExhausted = false;
    private int cursor = 0;

    public ChatSessionStream() {
    }

    public boolean addUser(String user) {
        validateName(user);
        synchronized (userLock) {
            if (closed) {
                throw new IllegalStateException("session is closed");
            }
            if (indexOfUser(user) >= 0) {
                return false;
            }
            if (userCount == users.length) {
                String[] grown = new String[users.length * 2];
                System.arraycopy(users, 0, grown, 0, userCount);
                users = grown;
            }
            users[userCount++] = user;
            return true;
        }
    }

    public boolean removeUser(String user) {
        validateName(user);
        synchronized (userLock) {
            if (closed) {
                throw new IllegalStateException("session is closed");
            }
            int idx = indexOfUser(user);
            if (idx < 0) {
                return false;
            }
            userCount--;
            users[idx] = users[userCount];
            users[userCount] = null;
            return true;
        }
    }

    public long send(String user, String message) {
        if (user == null || message == null) {
            throw new NullPointerException();
        }
        validateText(message);
        synchronized (userLock) {
            if (closed) {
                throw new IllegalStateException("session is closed");
            }
            if (indexOfUser(user) < 0) {
                throw new IllegalArgumentException("user not registered: " + user);
            }
            synchronized (histLock) {
                return appendLocked(user, message);
            }
        }
    }

    public long write(String command) {
        if (command == null) {
            throw new NullPointerException();
        }
        int idx = -1;
        for (int i = 0; i + 1 < command.length(); i++) {
            if (command.charAt(i) == ':' && command.charAt(i + 1) == ' ') {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            throw new IllegalArgumentException("malformed command");
        }
        String user = command.substring(0, idx);
        String message = command.substring(idx + 2);
        validateName(user);
        validateText(message);
        return send(user, message);
    }

    public String read(int maxChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }
        synchronized (histLock) {
            int available = textLen - cursor;
            int n = Math.min(maxChars, available);
            if (n <= 0) {
                return "";
            }
            String result = new String(text, cursor, n);
            cursor += n;
            return result;
        }
    }

    public void seek(int position) {
        synchronized (histLock) {
            if (position < 0 || position > textLen) {
                throw new IllegalArgumentException("position out of range: " + position);
            }
            cursor = position;
        }
    }

    public void close() {
        synchronized (userLock) {
            synchronized (histLock) {
                closed = true;
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (userLock) {
            synchronized (histLock) {
                String[] userCopy = new String[userCount];
                System.arraycopy(users, 0, userCopy, 0, userCount);
                MessageRecord[] recCopy = new MessageRecord[recordCount];
                System.arraycopy(records, 0, recCopy, 0, recordCount);
                String textCopy = new String(text, 0, textLen);
                return new Snapshot(userCopy, recCopy, textCopy, cursor, lastSequence, closed);
            }
        }
    }

    // Caller must hold userLock.
    private int indexOfUser(String user) {
        for (int i = 0; i < userCount; i++) {
            if (users[i].equals(user)) {
                return i;
            }
        }
        return -1;
    }

    // Caller must hold histLock.
    private long appendLocked(String user, String message) {
        if (sequenceExhausted) {
            throw new IllegalStateException("sequence numbers exhausted");
        }
        int lineLen = user.length() + 2 + message.length() + 1;
        ensureTextCapacity(textLen + lineLen);
        int start = textLen;

        user.getChars(0, user.length(), text, textLen);
        textLen += user.length();
        text[textLen++] = ':';
        text[textLen++] = ' ';
        message.getChars(0, message.length(), text, textLen);
        textLen += message.length();
        text[textLen++] = '\n';

        long seq = lastSequence + 1;
        if (recordCount == records.length) {
            MessageRecord[] grown = new MessageRecord[records.length * 2];
            System.arraycopy(records, 0, grown, 0, recordCount);
            records = grown;
        }
        records[recordCount++] = new MessageRecord(seq, user, message, start);
        lastSequence = seq;
        if (seq == Long.MAX_VALUE) {
            sequenceExhausted = true;
        }
        return seq;
    }

    // Caller must hold histLock.
    private void ensureTextCapacity(int needed) {
        if (needed > text.length) {
            int newCap = Math.max(needed, text.length * 2);
            char[] grown = new char[newCap];
            System.arraycopy(text, 0, grown, 0, textLen);
            text = grown;
        }
    }

    private static void validateName(String user) {
        if (user == null) {
            throw new NullPointerException();
        }
        if (user.length() == 0) {
            throw new IllegalArgumentException("empty username");
        }
        for (int i = 0; i < user.length(); i++) {
            char c = user.charAt(i);
            if (c == ':' || c == '\r' || c == '\n') {
                throw new IllegalArgumentException("invalid character in username");
            }
        }
    }

    private static void validateText(String message) {
        if (message == null) {
            throw new NullPointerException();
        }
        for (int i = 0; i < message.length(); i++) {
            char c = message.charAt(i);
            if (c == '\r' || c == '\n') {
                throw new IllegalArgumentException("message contains CR or LF");
            }
        }
    }
}

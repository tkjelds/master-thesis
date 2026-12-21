@ChatSessionStream.ThreadSafe
public class ChatSessionStream {
    @interface ThreadSafe {}


    /** Immutable structured record for one accepted message. */
    public static final class MessageRecord {
        private final long sequence;
        private final String user;
        private final String text;
        private final int startOffset;
        private final int endOffset;

        MessageRecord(long sequence, String user, String text, int startOffset, int endOffset) {
            this.sequence = sequence;
            this.user = user;
            this.text = text;
            this.startOffset = startOffset;
            this.endOffset = endOffset;
        }

        public long getSequence() { return sequence; }
        public String getUser() { return user; }
        public String getText() { return text; }
        public int getStartOffset() { return startOffset; }
        public int getEndOffset() { return endOffset; }
    }

    /** Coherent, copied view of the session state. */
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

        /** Returns a copy of the user names. */
        public String[] getUsers() { return users.clone(); }
        /** Returns a copy of the ordered message records. */
        public MessageRecord[] getMessages() { return messages.clone(); }
        public String getText() { return text; }
        public int getCursor() { return cursor; }
        /** Final assigned sequence; 0 if no message has been accepted. */
        public long getLastSequence() { return lastSequence; }
        public boolean isClosed() { return closed; }
    }

    // Lock order: membershipLock before historyLock (never the reverse).
    // membershipLock guards: users, userCount, closed, lastSequence, messages, messageCount.
    // historyLock guards: history, cursor (and history reads/appends).
    private final Object membershipLock = new Object();
    private final Object historyLock = new Object();

    private String[] users = new String[8];
    private int userCount = 0;

    private MessageRecord[] messages = new MessageRecord[8];
    private int messageCount = 0;

    private long lastSequence = 0L;
    private boolean closed = false;

    private final StringBuilder history = new StringBuilder();
    private int cursor = 0;

    public ChatSessionStream() {
    }

    private static boolean validUserName(String user) {
        if (user.length() == 0) {
            return false;
        }
        for (int i = 0; i < user.length(); i++) {
            char c = user.charAt(i);
            if (c == ':' || c == '\r' || c == '\n') {
                return false;
            }
        }
        return true;
    }

    private static boolean validText(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r' || c == '\n') {
                return false;
            }
        }
        return true;
    }

    // Must be called while holding membershipLock.
    private int indexOfUser(String user) {
        for (int i = 0; i < userCount; i++) {
            if (users[i].equals(user)) {
                return i;
            }
        }
        return -1;
    }

    public boolean addUser(String user) {
        if (user == null) {
            throw new NullPointerException("user");
        }
        if (!validUserName(user)) {
            throw new IllegalArgumentException("invalid user name");
        }
        synchronized (membershipLock) {
            if (closed) {
                throw new IllegalStateException("session closed");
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
        if (user == null) {
            throw new NullPointerException("user");
        }
        if (!validUserName(user)) {
            throw new IllegalArgumentException("invalid user name");
        }
        synchronized (membershipLock) {
            if (closed) {
                throw new IllegalStateException("session closed");
            }
            int idx = indexOfUser(user);
            if (idx < 0) {
                return false;
            }
            // Shift remaining users left; history is untouched.
            for (int i = idx; i < userCount - 1; i++) {
                users[i] = users[i + 1];
            }
            users[--userCount] = null;
            return true;
        }
    }

    public long send(String user, String text) {
        if (user == null) {
            throw new NullPointerException("user");
        }
        if (text == null) {
            throw new NullPointerException("text");
        }
        if (!validText(text)) {
            throw new IllegalArgumentException("text contains CR or LF");
        }
        synchronized (membershipLock) {
            if (closed) {
                throw new IllegalStateException("session closed");
            }
            if (!validUserName(user) || indexOfUser(user) < 0) {
                throw new IllegalArgumentException("user not registered");
            }
            if (lastSequence == Long.MAX_VALUE) {
                throw new IllegalStateException("sequence numbers exhausted");
            }
            long seq = lastSequence + 1;
            synchronized (historyLock) {
                int start = history.length();
                history.append(user).append(": ").append(text).append('\n');
                int end = history.length();
                lastSequence = seq;
                if (messageCount == messages.length) {
                    MessageRecord[] grown = new MessageRecord[messages.length * 2];
                    System.arraycopy(messages, 0, grown, 0, messageCount);
                    messages = grown;
                }
                messages[messageCount++] = new MessageRecord(seq, user, text, start, end);
            }
            return seq;
        }
    }

    public long write(String command) {
        if (command == null) {
            throw new NullPointerException("command");
        }
        int idx = command.indexOf(": ");
        if (idx < 0) {
            throw new IllegalArgumentException("malformed command");
        }
        String user = command.substring(0, idx);
        String text = command.substring(idx + 2);
        if (!validUserName(user)) {
            throw new IllegalArgumentException("malformed command");
        }
        if (!validText(text)) {
            throw new IllegalArgumentException("malformed command");
        }
        return send(user, text);
    }

    public String read(int maxChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }
        synchronized (historyLock) {
            int available = history.length() - cursor;
            int n = Math.min(maxChars, available);
            if (n <= 0) {
                return "";
            }
            String out = history.substring(cursor, cursor + n);
            cursor += n;
            return out;
        }
    }

    public void seek(int position) {
        synchronized (historyLock) {
            if (position < 0 || position > history.length()) {
                throw new IllegalArgumentException("position out of range");
            }
            cursor = position;
        }
    }

    public void close() {
        synchronized (membershipLock) {
            closed = true;
        }
    }

    public Snapshot snapshot() {
        synchronized (membershipLock) {
            String[] userCopy = new String[userCount];
            System.arraycopy(users, 0, userCopy, 0, userCount);
            MessageRecord[] msgCopy = new MessageRecord[messageCount];
            System.arraycopy(messages, 0, msgCopy, 0, messageCount);
            synchronized (historyLock) {
                return new Snapshot(userCopy, msgCopy, history.toString(),
                        cursor, lastSequence, closed);
            }
        }
    }
}

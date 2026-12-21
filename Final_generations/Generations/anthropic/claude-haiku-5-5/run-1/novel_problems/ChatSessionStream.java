@ChatSessionStream.ThreadSafe
public class ChatSessionStream {
    @interface ThreadSafe {}


    public static final class Message {
        private final long sequence;
        private final String user;
        private final String text;

        private Message(long sequence, String user, String text) {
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
        private final String[] users;
        private final Message[] messages;
        private final String text;
        private final int cursor;
        private final long lastSequence;
        private final boolean closed;

        private Snapshot(String[] users, Message[] messages, String text,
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

        public Message[] getMessages() {
            Message[] copy = new Message[messages.length];
            System.arraycopy(messages, 0, copy, 0, messages.length);
            return copy;
        }

        public String getText() {
            return text;
        }

        public int getCursor() {
            return cursor;
        }

        public long getLastSequence() {
            return lastSequence;
        }

        public boolean isClosed() {
            return closed;
        }
    }

    // Lock ordering: membershipLock is always acquired before historyLock.
    // Operations that cannot complete immediately do not block: read returns
    // an empty string at the end of history, and invalid or inapplicable
    // operations throw IllegalArgumentException / IllegalStateException.
    private final Object membershipLock = new Object();
    private final Object historyLock = new Object();

    // Guarded by membershipLock.
    private String[] users = new String[4];
    private int userCount;
    private boolean closed;
    private long lastSequence;

    // Guarded by historyLock.
    private final StringBuilder text = new StringBuilder();
    private int cursor;
    private Message[] messages = new Message[16];
    private int messageCount;

    public ChatSessionStream() {
    }

    private static void checkUserName(String user) {
        if (user == null) {
            throw new NullPointerException("user");
        }
        if (user.isEmpty()) {
            throw new IllegalArgumentException("user name must be nonempty");
        }
        for (int i = 0; i < user.length(); i++) {
            char c = user.charAt(i);
            if (c == ':' || c == '\r' || c == '\n') {
                throw new IllegalArgumentException("illegal character in user name");
            }
        }
    }

    private static void checkText(String t) {
        if (t == null) {
            throw new NullPointerException("text");
        }
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '\r' || c == '\n') {
                throw new IllegalArgumentException("message text must not contain CR or LF");
            }
        }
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
        checkUserName(user);
        synchronized (membershipLock) {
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
        checkUserName(user);
        synchronized (membershipLock) {
            if (closed) {
                throw new IllegalStateException("session is closed");
            }
            int idx = indexOfUser(user);
            if (idx < 0) {
                return false;
            }
            System.arraycopy(users, idx + 1, users, idx, userCount - idx - 1);
            userCount--;
            users[userCount] = null;
            return true;
        }
    }

    public long send(String user, String message) {
        checkUserName(user);
        checkText(message);
        synchronized (membershipLock) {
            if (closed) {
                throw new IllegalStateException("session is closed");
            }
            if (indexOfUser(user) < 0) {
                throw new IllegalArgumentException("user is not registered: " + user);
            }
            if (lastSequence == Long.MAX_VALUE) {
                throw new IllegalStateException("sequence numbers exhausted");
            }
            long seq = lastSequence + 1;
            String line = user + ": " + message + "\n";
            synchronized (historyLock) {
                if (messageCount == messages.length) {
                    Message[] grown = new Message[messages.length * 2];
                    System.arraycopy(messages, 0, grown, 0, messageCount);
                    messages = grown;
                }
                messages[messageCount++] = new Message(seq, user, message);
                text.append(line);
            }
            lastSequence = seq;
            return seq;
        }
    }

    public long write(String command) {
        if (command == null) {
            throw new NullPointerException("command");
        }
        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);
            if (c == '\r' || c == '\n') {
                throw new IllegalArgumentException("malformed command");
            }
        }
        int idx = command.indexOf(": ");
        if (idx < 0) {
            throw new IllegalArgumentException("malformed command");
        }
        String user = command.substring(0, idx);
        String body = command.substring(idx + 2);
        checkUserName(user);
        return send(user, body);
    }

    public String read(int maxChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }
        synchronized (historyLock) {
            int available = text.length() - cursor;
            int n = Math.min(maxChars, available);
            if (n <= 0) {
                return "";
            }
            String out = text.substring(cursor, cursor + n);
            cursor += n;
            return out;
        }
    }

    public void seek(int position) {
        synchronized (historyLock) {
            if (position < 0 || position > text.length()) {
                throw new IllegalArgumentException("position out of range: " + position);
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
            synchronized (historyLock) {
                String[] userCopy = new String[userCount];
                System.arraycopy(users, 0, userCopy, 0, userCount);
                Message[] msgCopy = new Message[messageCount];
                System.arraycopy(messages, 0, msgCopy, 0, messageCount);
                return new Snapshot(userCopy, msgCopy, text.toString(),
                        cursor, lastSequence, closed);
            }
        }
    }
}

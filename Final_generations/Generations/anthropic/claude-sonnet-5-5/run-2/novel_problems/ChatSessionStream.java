@ChatSessionStream.ThreadSafe
public class ChatSessionStream {
    @interface ThreadSafe {}


    public static final class Message {
        private final long sequence;
        private final String user;
        private final String text;

        Message(long sequence, String user, String text) {
            this.sequence = sequence;
            this.user = user;
            this.text = text;
        }

        public long sequence() { return sequence; }
        public String user() { return user; }
        public String text() { return text; }

        @Override
        public String toString() {
            return sequence + ":" + user + ": " + text;
        }
    }

    public static final class Snapshot {
        private final String[] users;
        private final Message[] messages;
        private final String text;
        private final int cursor;
        private final long lastSequence;
        private final boolean closed;

        Snapshot(String[] users, Message[] messages, String text, int cursor,
                 long lastSequence, boolean closed) {
            this.users = users;
            this.messages = messages;
            this.text = text;
            this.cursor = cursor;
            this.lastSequence = lastSequence;
            this.closed = closed;
        }

        public String[] users() { return users.clone(); }
        public Message[] messages() { return messages.clone(); }
        public String text() { return text; }
        public int cursor() { return cursor; }
        public long lastSequence() { return lastSequence; }
        public long currentSequence() { return lastSequence; }
        public boolean isClosed() { return closed; }
    }

    // Lock order: membershipLock -> historyLock.
    private final Object membershipLock = new Object();
    private final Object historyLock = new Object();

    // Guarded by membershipLock
    private String[] users = new String[8];
    private int userCount = 0;
    private boolean closed = false;

    // Guarded by historyLock
    private Message[] records = new Message[16];
    private int recordCount = 0;
    private char[] chars = new char[256];
    private int length = 0;
    private int cursor = 0;
    private long lastSeq = 0;

    public ChatSessionStream() {
    }

    private static void validateUser(String user) {
        if (user == null) {
            throw new NullPointerException("user");
        }
        if (user.length() == 0) {
            throw new IllegalArgumentException("empty user");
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
            throw new NullPointerException("text");
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r' || c == '\n') {
                throw new IllegalArgumentException("invalid text");
            }
        }
    }

    private int indexOfUser(String user) {
        for (int i = 0; i < userCount; i++) {
            if (users[i].equals(user)) {
                return i;
            }
        }
        return -1;
    }

    public boolean addUser(String user) {
        validateUser(user);
        synchronized (membershipLock) {
            if (closed) {
                throw new IllegalStateException("closed");
            }
            if (indexOfUser(user) >= 0) {
                return false;
            }
            if (userCount == users.length) {
                String[] n = new String[users.length * 2];
                for (int i = 0; i < userCount; i++) {
                    n[i] = users[i];
                }
                users = n;
            }
            users[userCount++] = user;
            return true;
        }
    }

    public boolean removeUser(String user) {
        validateUser(user);
        synchronized (membershipLock) {
            if (closed) {
                throw new IllegalStateException("closed");
            }
            int idx = indexOfUser(user);
            if (idx < 0) {
                return false;
            }
            for (int i = idx; i < userCount - 1; i++) {
                users[i] = users[i + 1];
            }
            users[--userCount] = null;
            return true;
        }
    }

    public long send(String user, String text) {
        validateUser(user);
        validateText(text);
        synchronized (membershipLock) {
            if (closed) {
                throw new IllegalStateException("closed");
            }
            if (indexOfUser(user) < 0) {
                throw new IllegalArgumentException("unknown user");
            }
            synchronized (historyLock) {
                if (lastSeq == Long.MAX_VALUE) {
                    throw new IllegalStateException("sequence exhausted");
                }
                long add = (long) user.length() + 2L + text.length() + 1L;
                if ((long) length + add > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("history full");
                }
                int need = length + (int) add;
                if (need > chars.length) {
                    long cap = chars.length;
                    while (cap < need) {
                        cap *= 2;
                    }
                    if (cap > Integer.MAX_VALUE - 8) {
                        cap = Integer.MAX_VALUE - 8;
                    }
                    char[] nc = new char[(int) cap];
                    System.arraycopy(chars, 0, nc, 0, length);
                    chars = nc;
                }
                if (recordCount == records.length) {
                    Message[] nr = new Message[records.length * 2];
                    System.arraycopy(records, 0, nr, 0, recordCount);
                    records = nr;
                }
                long seq = ++lastSeq;
                records[recordCount++] = new Message(seq, user, text);
                int p = length;
                for (int i = 0; i < user.length(); i++) {
                    chars[p++] = user.charAt(i);
                }
                chars[p++] = ':';
                chars[p++] = ' ';
                for (int i = 0; i < text.length(); i++) {
                    chars[p++] = text.charAt(i);
                }
                chars[p++] = '\n';
                length = p;
                return seq;
            }
        }
    }

    public long write(String command) {
        if (command == null) {
            throw new NullPointerException("command");
        }
        int idx = command.indexOf(": ");
        if (idx <= 0) {
            throw new IllegalArgumentException("malformed command");
        }
        String user = command.substring(0, idx);
        String text = command.substring(idx + 2);
        return send(user, text);
    }

    public String read(int maxChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }
        synchronized (historyLock) {
            int avail = length - cursor;
            int n = avail < maxChars ? avail : maxChars;
            if (n <= 0) {
                return "";
            }
            String s = new String(chars, cursor, n);
            cursor += n;
            return s;
        }
    }

    public void seek(int position) {
        synchronized (historyLock) {
            if (position < 0 || position > length) {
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
            synchronized (historyLock) {
                String[] u = new String[userCount];
                System.arraycopy(users, 0, u, 0, userCount);
                Message[] m = new Message[recordCount];
                System.arraycopy(records, 0, m, 0, recordCount);
                return new Snapshot(u, m, new String(chars, 0, length),
                        cursor, lastSeq, closed);
            }
        }
    }
}

import java.io.*;

@ChatSessionStream.ThreadSafe
public class ChatSessionStream {
    @interface ThreadSafe {}

    private final String[] users;
    private final StringBuilder history;
    private int cursor;
    private long sequence;
    private boolean closed;

    public ChatSessionStream() {
        users = new String[100];
        history = new StringBuilder();
        cursor = 0;
        sequence = 0;
        closed = false;
    }

    public synchronized boolean addUser(String user) {
        if (closed) throw new IllegalStateException();
        for (String u : users) {
            if (u != null && u.equals(user)) return false;
        }
        for (int i = 0; i < users.length; i++) {
            if (users[i] == null) {
                users[i] = user;
                return true;
            }
        }
        throw new IllegalStateException("User list is full");
    }

    public synchronized boolean removeUser(String user) {
        if (closed) throw new IllegalStateException();
        for (int i = 0; i < users.length; i++) {
            if (users[i] != null && users[i].equals(user)) {
                users[i] = null;
                return true;
            }
        }
        return false;
    }

    public synchronized long send(String user, String text) {
        if (closed) throw new IllegalStateException();
        for (String u : users) {
            if (u != null && u.equals(user)) {
                String record = sequence + ": " + user + ": " + text + "\n";
                history.append(record);
                return sequence++;
            }
        }
        throw new IllegalArgumentException("User is not registered");
    }

    public synchronized long write(String command) {
        if (closed) throw new IllegalStateException();
        int colonIndex = command.indexOf(": ");
        if (colonIndex == -1) throw new IllegalArgumentException("Malformed command");
        String user = command.substring(0, colonIndex);
        String text = command.substring(colonIndex + 2);
        return send(user, text);
    }

    public synchronized String read(int maxChars) {
        if (maxChars <= 0) throw new IllegalArgumentException("maxChars must be greater than 0");
        if (closed) return "";
        int start = cursor;
        int end = Math.min(start + maxChars, history.length());
        String result = history.substring(start, end);
        cursor += result.length();
        return result;
    }

    public synchronized void seek(int position) {
        if (position < 0 || position > history.length()) throw new IllegalArgumentException("Invalid position");
        cursor = position;
    }

    public synchronized void close() {
        closed = true;
    }

    public synchronized Snapshot snapshot() {
        if (closed) return new Snapshot(users, history.toString(), cursor, sequence);
        return null;
    }

    public static class Snapshot {
        private final String[] users;
        private final String history;
        private final int cursor;
        private final long sequence;

        public Snapshot(String[] users, String history, int cursor, long sequence) {
            this.users = users.clone();
            this.history = history;
            this.cursor = cursor;
            this.sequence = sequence;
        }

        public String[] getUsers() {
            return users.clone();
        }

        public String getHistory() {
            return history;
        }

        public int getCursor() {
            return cursor;
        }

        public long getSequence() {
            return sequence;
        }
    }
}

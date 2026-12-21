@ChatSessionStream.ThreadSafe
public class ChatSessionStream {
    @interface ThreadSafe {}

    private final String[] users;
    private final String[][] history;
    private int cursor;
    private int sequence;
    private boolean closed;

    public ChatSessionStream() {
        this.users = new String[1024];
        this.history = new String[1024][];
        this.cursor = 0;
        this.sequence = 1;
        this.closed = false;
    }

    public synchronized boolean addUser(String user) {
        if (closed || user == null || user.isEmpty()) return false;
        for (String u : users) {
            if (u == null) break;
            if (u.equals(user)) return false;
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
        if (closed || user == null || user.isEmpty()) return false;
        for (int i = 0; i < users.length; i++) {
            if (users[i] != null && users[i].equals(user)) {
                users[i] = null;
                return true;
            }
        }
        return false;
    }

    public synchronized int send(String user, String text) {
        if (closed || user == null || user.isEmpty() || text == null) throw new IllegalArgumentException("Invalid input");
        int seq = sequence++;
        for (int i = 0; i < users.length; i++) {
            if (users[i] != null && users[i].equals(user)) {
                history[seq - 1] = new String[] {user, text};
                return seq;
            }
        }
        throw new IllegalStateException("User not found");
    }

    public synchronized int write(String command) {
        if (closed || command == null) throw new IllegalArgumentException("Invalid input");
        int colonIndex = command.indexOf(": ");
        if (colonIndex == -1) return 0;
        String user = command.substring(0, colonIndex);
        String text = command.substring(colonIndex + 2);
        return send(user, text);
    }

    public synchronized String read(int maxChars) {
        if (closed || maxChars <= 0) return "";
        StringBuilder sb = new StringBuilder();
        for (; cursor < history.length; cursor++) {
            if (history[cursor] != null) {
                String record = history[cursor][0] + ": " + history[cursor][1] + "\n";
                if (record.length() > maxChars) {
                    sb.append(record.substring(0, maxChars));
                    cursor++;
                    break;
                } else {
                    sb.append(record);
                    maxChars -= record.length();
                }
            } else break;
        }
        return sb.toString();
    }

    public synchronized void seek(int position) {
        if (position < 0 || position > history.length) throw new IndexOutOfBoundsException("Invalid seek position");
        cursor = position;
    }

    public synchronized void close() {
        closed = true;
    }

    public synchronized Object[] snapshot() {
        if (closed) return new Object[]{false};
        String[] usersSnapshot = new String[users.length];
        System.arraycopy(users, 0, usersSnapshot, 0, users.length);
        String[][] historySnapshot = new String[history.length][];
        for (int i = 0; i < history.length; i++) {
            if (history[i] != null) {
                historySnapshot[i] = new String[]{history[i][0], history[i][1]};
            }
        }
        return new Object[] {true, usersSnapshot, historySnapshot, cursor, sequence - 1};
    }
}

import java.io.BufferedReader;
import java.io.InputStreamReader;

@ChatSessionStream.ThreadSafe
public class ChatSessionStream {
    @interface ThreadSafe {}

    private String[] users;
    private String[] history;
    private int cursor;
    private int sequence = 0;
    private boolean closed;

    public ChatSessionStream() {
        users = new String[10];
        history = new String[100];
        cursor = 0;
        closed = false;
    }

    public synchronized boolean addUser(String user) {
        if (user == null || closed) return false;
        for (String u : users) {
            if (u != null && u.equals(user)) return false;
        }
        for (int i = 0; i < users.length; i++) {
            if (users[i] == null) {
                users[i] = user;
                return true;
            }
        }
        return false;
    }

    public synchronized boolean removeUser(String user) {
        if (user == null || closed) return false;
        for (int i = 0; i < users.length; i++) {
            if (users[i] != null && users[i].equals(user)) {
                users[i] = null;
                return true;
            }
        }
        return false;
    }

    public synchronized int send(String user, String text) {
        if (user == null || text == null || closed) throw new IllegalStateException();
        for (String u : users) {
            if (u != null && u.equals(user)) {
                String entry = sequence + ": " + user + ": " + text + "\n";
                history[sequence % history.length] = entry;
                sequence++;
                return sequence - 1;
            }
        }
        throw new IllegalArgumentException();
    }

    public synchronized int write(String command) {
        if (command == null || closed) return -1;
        String[] parts = command.split(": ", 2);
        if (parts.length != 2) return -1;
        String user = parts[0];
        String text = parts[1];
        return send(user, text);
    }

    public synchronized String read(int maxChars) {
        if (maxChars <= 0 || closed) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = cursor; i < history.length && sb.length() < maxChars; i++) {
            if (history[i % history.length] != null) {
                sb.append(history[i % history.length]);
            }
        }
        cursor += sb.length();
        return sb.toString();
    }

    public synchronized void seek(int position) {
        if (position < 0 || position > history.length || closed) return;
        cursor = position;
    }

    public synchronized void close() {
        closed = true;
    }

    public synchronized Object[] snapshot() {
        String[] usersCopy = new String[users.length];
        for (int i = 0; i < users.length; i++) {
            usersCopy[i] = users[i];
        }
        String[] historyCopy = new String[history.length];
        for (int i = 0; i < history.length; i++) {
            historyCopy[i] = history[i];
        }
        return new Object[]{usersCopy, historyCopy, cursor, sequence, closed};
    }

    public static void main(String[] args) {
        ChatSessionStream chat = new ChatSessionStream();
        chat.addUser("user1");
        System.out.println(chat.send("user1", "Hello"));
        chat.write("user2: World");
        System.out.println(chat.read(100));
    }
}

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
    }

    public static final class Snapshot {
        public final String[] users;
        public final MessageRecord[] records;
        public final String text;
        public final int cursor;
        public final long sequence;
        public final boolean closed;

        private Snapshot(String[] users, MessageRecord[] records, String text,
                         int cursor, long sequence, boolean closed) {
            this.users = users;
            this.records = records;
            this.text = text;
            this.cursor = cursor;
            this.sequence = sequence;
            this.closed = closed;
        }
    }

    /*
     * Immutable AVL rope. Leaves contain complete message lines and records;
     * internal nodes contain aggregate character lengths.
     */
    private static final class Node {
        final Node left;
        final Node right;
        final String line;
        final MessageRecord record;
        final int length;
        final int height;

        Node(String line, MessageRecord record) {
            this.left = null;
            this.right = null;
            this.line = line;
            this.record = record;
            this.length = line.length();
            this.height = 1;
        }

        Node(Node left, Node right) {
            this.left = left;
            this.right = right;
            this.line = null;
            this.record = null;
            this.length = left.length + right.length;
            this.height = 1 + (left.height > right.height
                    ? left.height : right.height);
        }

        boolean isLeaf() {
            return line != null;
        }
    }

    private static final class History {
        final Node root;
        final int length;
        final long sequence;

        History(Node root, int length, long sequence) {
            this.root = root;
            this.length = length;
            this.sequence = sequence;
        }
    }

    private final Object membershipLock = new Object();
    private final Object cursorLock = new Object();

    // Protected by membershipLock.
    private String[] users = new String[0];
    private int userCount;
    private boolean closed;

    // Published atomically; all reachable history objects are immutable.
    private volatile History history = new History(null, 0, 0);

    // Protected by cursorLock.
    private int cursor;

    public boolean addUser(String user) {
        synchronized (membershipLock) {
            requireOpen();
            validateUser(user);

            if (findUser(user) >= 0) {
                return false;
            }

            if (userCount == users.length) {
                int capacity;
                if (users.length == 0) {
                    capacity = 4;
                } else if (users.length <= 1073741823) {
                    capacity = users.length * 2;
                } else {
                    if (users.length == 2147483647) {
                        throw new IllegalStateException("Too many users");
                    }
                    capacity = 2147483647;
                }

                String[] expanded = new String[capacity];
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
        synchronized (membershipLock) {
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
        synchronized (membershipLock) {
            requireOpen();
            validateUser(user);
            validateText(text);
            return sendLocked(user, text);
        }
    }

    public long write(String command) {
        synchronized (membershipLock) {
            requireOpen();
            if (command == null) {
                throw new NullPointerException("command");
            }

            int delimiter = command.indexOf(": ");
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

        synchronized (cursorLock) {
            History current = history;
            int available = current.length - cursor;
            int count = maxChars < available ? maxChars : available;
            if (count == 0) {
                return "";
            }

            char[] result = new char[count];
            copyRange(current.root, cursor, cursor + count, result, 0);
            String text = new String(result);
            cursor += count;
            return text;
        }
    }

    public void seek(int position) {
        synchronized (cursorLock) {
            History current = history;
            if (position < 0 || position > current.length) {
                throw new IllegalArgumentException("Invalid position");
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
            synchronized (cursorLock) {
                History current = history;

                String[] userCopy = new String[userCount];
                for (int i = 0; i < userCount; i++) {
                    userCopy[i] = users[i];
                }

                // Each record contributes at least four characters, so its
                // count fits in an int whenever the text length does.
                MessageRecord[] records = new MessageRecord[(int) current.sequence];
                if (current.root != null) {
                    copyRecords(current.root, records, 0);
                }

                char[] characters = new char[current.length];
                if (current.root != null) {
                    copyRange(current.root, 0, current.length, characters, 0);
                }

                return new Snapshot(userCopy, records, new String(characters),
                        cursor, current.sequence, closed);
            }
        }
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
        if (user == null) {
            throw new NullPointerException("user");
        }
        if (user.length() == 0) {
            throw new IllegalArgumentException("Empty username");
        }
        for (int i = 0; i < user.length(); i++) {
            char c = user.charAt(i);
            if (c == ':' || c == '\r' || c == '\n') {
                throw new IllegalArgumentException("Invalid username");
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
                throw new IllegalArgumentException("Invalid message text");
            }
        }
    }

    // Called with membershipLock held.
    private long sendLocked(String user, String text) {
        if (findUser(user) < 0) {
            throw new IllegalArgumentException("User is not registered");
        }

        History current = history;
        if (current.sequence == 9223372036854775807L) {
            throw new IllegalStateException("Sequence numbers exhausted");
        }

        long lineLength = (long) user.length() + 2L + text.length() + 1L;
        long totalLength = (long) current.length + lineLength;
        if (totalLength > 2147483647L) {
            throw new IllegalStateException("Text history is too long");
        }

        long sequence = current.sequence + 1;
        String line = user + ": " + text + "\n";
        MessageRecord record = new MessageRecord(sequence, user, text);
        Node leaf = new Node(line, record);
        Node root = current.root == null ? leaf : append(current.root, leaf);

        // Publishing this one immutable state commits both histories together.
        history = new History(root, (int) totalLength, sequence);
        return sequence;
    }

    private static Node append(Node root, Node leaf) {
        if (root.isLeaf()) {
            return new Node(root, leaf);
        }
        return balance(new Node(root.left, append(root.right, leaf)));
    }

    private static Node balance(Node node) {
        int difference = node.right.height - node.left.height;
        if (difference > 1) {
            Node right = node.right;
            if (right.left.height > right.right.height) {
                right = rotateRight(right);
                node = new Node(node.left, right);
            }
            return rotateLeft(node);
        }
        if (difference < -1) {
            Node left = node.left;
            if (left.right.height > left.left.height) {
                left = rotateLeft(left);
                node = new Node(left, node.right);
            }
            return rotateRight(node);
        }
        return node;
    }

    private static Node rotateLeft(Node node) {
        Node pivot = node.right;
        Node newLeft = new Node(node.left, pivot.left);
        return new Node(newLeft, pivot.right);
    }

    private static Node rotateRight(Node node) {
        Node pivot = node.left;
        Node newRight = new Node(pivot.right, node.right);
        return new Node(pivot.left, newRight);
    }

    private static int copyRange(Node node, int from, int to,
                                 char[] destination, int offset) {
        if (from == to) {
            return offset;
        }
        if (node.isLeaf()) {
            node.line.getChars(from, to, destination, offset);
            return offset + (to - from);
        }

        int leftLength = node.left.length;
        if (from < leftLength) {
            int leftEnd = to < leftLength ? to : leftLength;
            offset = copyRange(node.left, from, leftEnd, destination, offset);
        }
        if (to > leftLength) {
            int rightStart = from > leftLength ? from - leftLength : 0;
            offset = copyRange(node.right, rightStart, to - leftLength,
                    destination, offset);
        }
        return offset;
    }

    private static int copyRecords(Node node, MessageRecord[] destination,
                                   int offset) {
        if (node.isLeaf()) {
            destination[offset] = node.record;
            return offset + 1;
        }
        offset = copyRecords(node.left, destination, offset);
        return copyRecords(node.right, destination, offset);
    }
}

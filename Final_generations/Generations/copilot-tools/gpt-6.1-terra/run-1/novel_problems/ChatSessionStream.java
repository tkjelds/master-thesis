@ChatSessionStream.ThreadSafe
public final class ChatSessionStream {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;

    public static final class Message {
        public final long sequence;
        public final String user;
        public final String text;

        private Message(long sequence, String user, String text) {
            this.sequence = sequence;
            this.user = user;
            this.text = text;
        }
    }

    public static final class Snapshot {
        public final String[] users;
        public final Message[] messages;
        public final String text;
        public final int cursor;
        public final long sequence;
        public final boolean closed;

        private Snapshot(String[] users, Message[] messages, String text,
                         int cursor, long sequence, boolean closed) {
            this.users = users;
            this.messages = messages;
            this.text = text;
            this.cursor = cursor;
            this.sequence = sequence;
            this.closed = closed;
        }
    }

    private static final class UserStripe {
        private String[] users = new String[4];
        private int size;

        private int indexOf(String user) {
            for (int i = 0; i < size; i++) {
                if (users[i].equals(user)) {
                    return i;
                }
            }
            return -1;
        }

        private void add(String user) {
            if (size == users.length) {
                int capacity = expandedCapacity(users.length);
                String[] replacement = new String[capacity];
                System.arraycopy(users, 0, replacement, 0, size);
                users = replacement;
            }
            users[size++] = user;
        }

        private void removeAt(int index) {
            int remaining = size - index - 1;
            if (remaining > 0) {
                System.arraycopy(users, index + 1, users, index, remaining);
            }
            users[--size] = null;
        }
    }

    private final UserStripe[] stripes = new UserStripe[STRIPE_COUNT];
    private final Object historyLock = new Object();
    private final Object cursorLock = new Object();

    private Message[] messages = new Message[4];
    private int messageCount;
    private final StringBuilder history = new StringBuilder();
    private long sequence;
    private int cursor;
    private volatile boolean closed;

    public ChatSessionStream() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new UserStripe();
        }
    }

    public boolean addUser(String user) {
        checkOpen();
        validateUser(user);
        UserStripe stripe = stripeFor(user);
        synchronized (stripe) {
            checkOpen();
            if (stripe.indexOf(user) >= 0) {
                return false;
            }
            stripe.add(user);
            return true;
        }
    }

    public boolean removeUser(String user) {
        checkOpen();
        validateUser(user);
        UserStripe stripe = stripeFor(user);
        synchronized (stripe) {
            checkOpen();
            int index = stripe.indexOf(user);
            if (index < 0) {
                return false;
            }
            stripe.removeAt(index);
            return true;
        }
    }

    public long send(String user, String text) {
        checkOpen();
        validateUser(user);
        validateText(text);

        UserStripe stripe = stripeFor(user);
        synchronized (stripe) {
            checkOpen();
            if (stripe.indexOf(user) < 0) {
                throw new IllegalArgumentException("User is not registered");
            }

            synchronized (historyLock) {
                if (sequence == Long.MAX_VALUE) {
                    throw new IllegalStateException("Sequence numbers exhausted");
                }

                long lineLength = (long) user.length() + text.length() + 3;
                long newLength = (long) history.length() + lineLength;
                if (newLength > Integer.MAX_VALUE) {
                    throw new IllegalStateException("Text history is too large");
                }

                String line = new StringBuilder((int) lineLength)
                        .append(user).append(": ").append(text).append('\n')
                        .toString();
                long nextSequence = sequence + 1;
                Message message = new Message(nextSequence, user, text);

                if (messageCount == messages.length) {
                    Message[] replacement = new Message[expandedCapacity(messages.length)];
                    System.arraycopy(messages, 0, replacement, 0, messageCount);
                    messages = replacement;
                }
                history.ensureCapacity((int) newLength);

                history.append(line);
                messages[messageCount++] = message;
                sequence = nextSequence;
                return nextSequence;
            }
        }
    }

    public long write(String command) {
        checkOpen();
        if (command == null) {
            throw new IllegalArgumentException("Command must not be null");
        }
        int delimiter = command.indexOf(": ");
        if (delimiter <= 0) {
            throw new IllegalArgumentException("Malformed command");
        }
        return send(command.substring(0, delimiter), command.substring(delimiter + 2));
    }

    public String read(int maxChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }
        synchronized (cursorLock) {
            synchronized (historyLock) {
                int count = Math.min(maxChars, history.length() - cursor);
                String result = history.substring(cursor, cursor + count);
                cursor += count;
                return result;
            }
        }
    }

    public void seek(int position) {
        synchronized (cursorLock) {
            synchronized (historyLock) {
                if (position < 0 || position > history.length()) {
                    throw new IllegalArgumentException("Position is outside the history");
                }
                cursor = position;
            }
        }
    }

    public void close() {
        if (!closed) {
            closeWithStripes(0);
        }
    }

    public Snapshot snapshot() {
        return snapshotWithStripes(0);
    }

    private void closeWithStripes(int index) {
        if (index == stripes.length) {
            closed = true;
            return;
        }
        synchronized (stripes[index]) {
            closeWithStripes(index + 1);
        }
    }

    private Snapshot snapshotWithStripes(int index) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return snapshotWithStripes(index + 1);
            }
        }

        synchronized (cursorLock) {
            synchronized (historyLock) {
                long userCount = 0;
                for (int i = 0; i < stripes.length; i++) {
                    userCount += stripes[i].size;
                }
                if (userCount > Integer.MAX_VALUE) {
                    throw new IllegalStateException("Too many users to snapshot");
                }
                String[] userCopy = new String[(int) userCount];
                int offset = 0;
                for (int i = 0; i < stripes.length; i++) {
                    UserStripe stripe = stripes[i];
                    System.arraycopy(stripe.users, 0, userCopy, offset, stripe.size);
                    offset += stripe.size;
                }

                Message[] messageCopy = new Message[messageCount];
                System.arraycopy(messages, 0, messageCopy, 0, messageCount);
                return new Snapshot(userCopy, messageCopy, history.toString(),
                        cursor, sequence, closed);
            }
        }
    }

    private UserStripe stripeFor(String user) {
        return stripes[(user.hashCode() & Integer.MAX_VALUE) % stripes.length];
    }

    private void checkOpen() {
        if (closed) {
            throw new IllegalStateException("Session is closed");
        }
    }

    private static void validateUser(String user) {
        if (user == null || user.length() == 0
                || user.indexOf(':') >= 0
                || user.indexOf('\r') >= 0
                || user.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("Invalid user");
        }
    }

    private static void validateText(String text) {
        if (text == null || text.indexOf('\r') >= 0 || text.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("Invalid message text");
        }
    }

    private static int expandedCapacity(int current) {
        if (current == Integer.MAX_VALUE) {
            throw new IllegalStateException("Capacity exhausted");
        }
        return current <= Integer.MAX_VALUE / 2 ? current * 2 : Integer.MAX_VALUE;
    }
}

@ChatSessionStream.ThreadSafe
public final class ChatSessionStream {
    @interface ThreadSafe {}

    private final Object gate = new Object();
    private int activeOperations;
    private int waitingExclusiveOperations;
    private boolean exclusiveOperation;

    private final Object usersLock = new Object();
    private String[] users = new String[4];
    private int userCount;

    private final Object historyLock = new Object();
    private final Object cursorLock = new Object();
    private Message[] messages = new Message[4];
    private int messageCount;
    private char[] history = new char[64];
    private int historyLength;
    private int cursor;
    private long sequence;
    private boolean closed;

    public boolean addUser(String user) {
        enterOperation();
        try {
            ensureOpen();
            validateUser(user);

            synchronized (usersLock) {
                if (findUser(user) >= 0) {
                    return false;
                }
                ensureUserCapacity(userCount + 1);
                users[userCount++] = user;
                return true;
            }
        } finally {
            leaveOperation();
        }
    }

    public boolean removeUser(String user) {
        enterOperation();
        try {
            ensureOpen();
            validateUser(user);

            synchronized (usersLock) {
                int index = findUser(user);
                if (index < 0) {
                    return false;
                }
                for (int i = index; i < userCount - 1; i++) {
                    users[i] = users[i + 1];
                }
                users[--userCount] = null;
                return true;
            }
        } finally {
            leaveOperation();
        }
    }

    public long send(String user, String text) {
        enterOperation();
        try {
            ensureOpen();
            validateUser(user);
            validateText(text);
            return sendWhileActive(user, text);
        } finally {
            leaveOperation();
        }
    }

    public long write(String command) {
        enterOperation();
        try {
            ensureOpen();
            if (command == null) {
                throw new IllegalArgumentException("command must not be null");
            }

            int delimiter = command.indexOf(": ");
            if (delimiter <= 0) {
                throw new IllegalArgumentException("malformed command");
            }

            String user = command.substring(0, delimiter);
            String text = command.substring(delimiter + 2);
            validateUser(user);
            validateText(text);
            return sendWhileActive(user, text);
        } finally {
            leaveOperation();
        }
    }

    public String read(int maxChars) {
        enterOperation();
        try {
            if (maxChars <= 0) {
                throw new IllegalArgumentException("maxChars must be positive");
            }

            synchronized (historyLock) {
                synchronized (cursorLock) {
                    int count = Math.min(maxChars, historyLength - cursor);
                    String result = new String(history, cursor, count);
                    cursor += count;
                    return result;
                }
            }
        } finally {
            leaveOperation();
        }
    }

    public void seek(int position) {
        enterOperation();
        try {
            synchronized (historyLock) {
                synchronized (cursorLock) {
                    if (position < 0 || position > historyLength) {
                        throw new IllegalArgumentException("position outside history");
                    }
                    cursor = position;
                }
            }
        } finally {
            leaveOperation();
        }
    }

    public void close() {
        enterExclusiveOperation();
        try {
            closed = true;
        } finally {
            leaveExclusiveOperation();
        }
    }

    public Snapshot snapshot() {
        enterExclusiveOperation();
        try {
            String[] userCopy = new String[userCount];
            for (int i = 0; i < userCount; i++) {
                userCopy[i] = users[i];
            }

            Message[] messageCopy = new Message[messageCount];
            for (int i = 0; i < messageCount; i++) {
                messageCopy[i] = messages[i];
            }

            return new Snapshot(
                userCopy,
                messageCopy,
                new String(history, 0, historyLength),
                cursor,
                sequence,
                closed
            );
        } finally {
            leaveExclusiveOperation();
        }
    }

    private long sendWhileActive(String user, String text) {
        synchronized (usersLock) {
            if (findUser(user) < 0) {
                throw new IllegalArgumentException("user is not registered");
            }

            synchronized (historyLock) {
                if (sequence == Long.MAX_VALUE) {
                    throw new IllegalStateException("sequence numbers exhausted");
                }

                long requiredLength = (long) user.length() + 2L + text.length() + 1L;
                if (requiredLength > Integer.MAX_VALUE - (long) historyLength) {
                    throw new IllegalStateException("history is too large");
                }

                String line = user + ": " + text + "\n";
                ensureMessageCapacity(messageCount + 1);
                ensureHistoryCapacity(historyLength + line.length());

                long nextSequence = sequence + 1;
                Message message = new Message(nextSequence, user, text);
                messages[messageCount++] = message;
                for (int i = 0; i < line.length(); i++) {
                    history[historyLength + i] = line.charAt(i);
                }
                historyLength += line.length();
                sequence = nextSequence;
                return nextSequence;
            }
        }
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("session is closed");
        }
    }

    private static void validateUser(String user) {
        if (user == null || user.length() == 0) {
            throw new IllegalArgumentException("user must be nonempty");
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
            throw new IllegalArgumentException("text must not be null");
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r' || c == '\n') {
                throw new IllegalArgumentException("invalid text");
            }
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

    private void ensureUserCapacity(int required) {
        if (required <= users.length) {
            return;
        }
        int capacity = grownCapacity(users.length, required);
        String[] expanded = new String[capacity];
        for (int i = 0; i < userCount; i++) {
            expanded[i] = users[i];
        }
        users = expanded;
    }

    private void ensureMessageCapacity(int required) {
        if (required <= messages.length) {
            return;
        }
        int capacity = grownCapacity(messages.length, required);
        Message[] expanded = new Message[capacity];
        for (int i = 0; i < messageCount; i++) {
            expanded[i] = messages[i];
        }
        messages = expanded;
    }

    private void ensureHistoryCapacity(int required) {
        if (required <= history.length) {
            return;
        }
        int capacity = grownCapacity(history.length, required);
        char[] expanded = new char[capacity];
        for (int i = 0; i < historyLength; i++) {
            expanded[i] = history[i];
        }
        history = expanded;
    }

    private static int grownCapacity(int current, int required) {
        int capacity = current == 0 ? 4 : current;
        while (capacity < required) {
            if (capacity > Integer.MAX_VALUE / 2) {
                capacity = Integer.MAX_VALUE;
            } else {
                capacity *= 2;
            }
            if (capacity < required && capacity == Integer.MAX_VALUE) {
                throw new IllegalStateException("capacity exhausted");
            }
        }
        return capacity;
    }

    private void enterOperation() {
        boolean interrupted = false;
        synchronized (gate) {
            while (exclusiveOperation || waitingExclusiveOperations > 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            activeOperations++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveOperation() {
        synchronized (gate) {
            activeOperations--;
            if (activeOperations == 0) {
                gate.notifyAll();
            }
        }
    }

    private void enterExclusiveOperation() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingExclusiveOperations++;
            try {
                while (exclusiveOperation || activeOperations > 0) {
                    try {
                        gate.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                exclusiveOperation = true;
            } finally {
                waitingExclusiveOperations--;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveExclusiveOperation() {
        synchronized (gate) {
            exclusiveOperation = false;
            gate.notifyAll();
        }
    }

    public static final class Message {
        public final long sequence;
        public final String user;
        public final String text;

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
        public final String[] users;
        public final Message[] messages;
        public final String text;
        public final int cursor;
        public final long sequence;
        public final boolean closed;

        private Snapshot(
            String[] users,
            Message[] messages,
            String text,
            int cursor,
            long sequence,
            boolean closed
        ) {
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

        public Message[] getMessages() {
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
}

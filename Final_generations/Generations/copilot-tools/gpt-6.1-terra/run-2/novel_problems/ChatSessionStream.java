@ChatSessionStream.ThreadSafe
public final class ChatSessionStream {
    @interface ThreadSafe {}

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

    private static final class UserNode {
        final String user;
        UserNode next;

        UserNode(String user, UserNode next) {
            this.user = user;
            this.next = next;
        }
    }

    private static final class UserStripe {
        UserNode head;
    }

    private final Object gate = new Object();
    private long activeOperations;
    private int waitingExclusive;
    private boolean exclusive;

    private final UserStripe[] stripes = new UserStripe[32];
    private final Object historyLock = new Object();
    private final Object cursorLock = new Object();

    private Message[] messages = new Message[16];
    private int messageCount;
    private char[] history = new char[64];
    private int historyLength;
    private int cursor;
    private long sequence;
    private boolean closed;

    public ChatSessionStream() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new UserStripe();
        }
    }

    public boolean addUser(String user) {
        enterOperation();
        try {
            requireOpen();
            validateUser(user);
            UserStripe stripe = stripeFor(user);
            synchronized (stripe) {
                for (UserNode node = stripe.head; node != null; node = node.next) {
                    if (node.user.equals(user)) {
                        return false;
                    }
                }
                stripe.head = new UserNode(user, stripe.head);
                return true;
            }
        } finally {
            leaveOperation();
        }
    }

    public boolean removeUser(String user) {
        enterOperation();
        try {
            requireOpen();
            validateUser(user);
            UserStripe stripe = stripeFor(user);
            synchronized (stripe) {
                UserNode previous = null;
                UserNode node = stripe.head;
                while (node != null) {
                    if (node.user.equals(user)) {
                        if (previous == null) {
                            stripe.head = node.next;
                        } else {
                            previous.next = node.next;
                        }
                        return true;
                    }
                    previous = node;
                    node = node.next;
                }
                return false;
            }
        } finally {
            leaveOperation();
        }
    }

    public long send(String user, String text) {
        enterOperation();
        try {
            requireOpen();
            validateUser(user);
            validateText(text);
            return sendValidated(user, text);
        } finally {
            leaveOperation();
        }
    }

    public long write(String command) {
        enterOperation();
        try {
            requireOpen();
            if (command == null) {
                throw new IllegalArgumentException("Command must not be null");
            }
            int delimiter = command.indexOf(": ");
            if (delimiter < 0) {
                throw new IllegalArgumentException("Malformed command");
            }
            String user = command.substring(0, delimiter);
            String text = command.substring(delimiter + 2);
            validateUser(user);
            validateText(text);
            return sendValidated(user, text);
        } finally {
            leaveOperation();
        }
    }

    public String read(int maxChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }
        enterOperation();
        try {
            synchronized (cursorLock) {
                synchronized (historyLock) {
                    int count = historyLength - cursor;
                    if (count > maxChars) {
                        count = maxChars;
                    }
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
            synchronized (cursorLock) {
                synchronized (historyLock) {
                    if (position < 0 || position > historyLength) {
                        throw new IllegalArgumentException("Invalid position");
                    }
                    cursor = position;
                }
            }
        } finally {
            leaveOperation();
        }
    }

    public void close() {
        enterExclusive();
        try {
            closed = true;
        } finally {
            leaveExclusive();
        }
    }

    public Snapshot snapshot() {
        enterExclusive();
        try {
            long userCount = 0;
            for (int i = 0; i < stripes.length; i++) {
                for (UserNode node = stripes[i].head; node != null; node = node.next) {
                    userCount++;
                }
            }
            if (userCount > 2147483647L) {
                throw new IllegalStateException("Too many users to snapshot");
            }
            String[] usersCopy = new String[(int) userCount];
            int userIndex = 0;
            for (int i = 0; i < stripes.length; i++) {
                for (UserNode node = stripes[i].head; node != null; node = node.next) {
                    usersCopy[userIndex++] = node.user;
                }
            }
            Message[] messagesCopy = new Message[messageCount];
            for (int i = 0; i < messageCount; i++) {
                messagesCopy[i] = messages[i];
            }
            return new Snapshot(usersCopy, messagesCopy,
                    new String(history, 0, historyLength), cursor, sequence, closed);
        } finally {
            leaveExclusive();
        }
    }

    private long sendValidated(String user, String text) {
        UserStripe stripe = stripeFor(user);
        synchronized (stripe) {
            boolean found = false;
            for (UserNode node = stripe.head; node != null; node = node.next) {
                if (node.user.equals(user)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                throw new IllegalArgumentException("User is not registered");
            }

            synchronized (historyLock) {
                if (sequence == 9223372036854775807L) {
                    throw new IllegalStateException("Sequence numbers exhausted");
                }
                long newLength = (long) historyLength + user.length() + 2L
                        + text.length() + 1L;
                if (newLength > 2147483647L || messageCount == 2147483647) {
                    throw new IllegalStateException("History capacity exhausted");
                }

                Message[] newMessages = messages;
                if (messageCount == messages.length) {
                    newMessages = new Message[grownCapacity(messages.length, messageCount + 1)];
                    for (int i = 0; i < messageCount; i++) {
                        newMessages[i] = messages[i];
                    }
                }
                char[] newHistory = history;
                if (newLength > history.length) {
                    newHistory = new char[grownCapacity(history.length, (int) newLength)];
                    for (int i = 0; i < historyLength; i++) {
                        newHistory[i] = history[i];
                    }
                }
                long nextSequence = sequence + 1;
                Message message = new Message(nextSequence, user, text);

                int position = historyLength;
                for (int i = 0; i < user.length(); i++) {
                    newHistory[position++] = user.charAt(i);
                }
                newHistory[position++] = ':';
                newHistory[position++] = ' ';
                for (int i = 0; i < text.length(); i++) {
                    newHistory[position++] = text.charAt(i);
                }
                newHistory[position++] = '\n';
                newMessages[messageCount] = message;

                history = newHistory;
                messages = newMessages;
                historyLength = position;
                messageCount++;
                sequence = nextSequence;
                return nextSequence;
            }
        }
    }

    private static int grownCapacity(int current, int required) {
        long capacity = (long) current * 2;
        if (capacity < required) {
            capacity = required;
        }
        if (capacity > 2147483647L) {
            capacity = 2147483647L;
        }
        return (int) capacity;
    }

    private UserStripe stripeFor(String user) {
        return stripes[(user.hashCode() & 2147483647) % stripes.length];
    }

    private static void validateUser(String user) {
        if (user == null || user.length() == 0) {
            throw new IllegalArgumentException("Invalid user");
        }
        for (int i = 0; i < user.length(); i++) {
            char c = user.charAt(i);
            if (c == ':' || c == '\r' || c == '\n') {
                throw new IllegalArgumentException("Invalid user");
            }
        }
    }

    private static void validateText(String text) {
        if (text == null) {
            throw new IllegalArgumentException("Text must not be null");
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r' || c == '\n') {
                throw new IllegalArgumentException("Invalid text");
            }
        }
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException("Session is closed");
        }
    }

    private void enterOperation() {
        boolean interrupted = false;
        synchronized (gate) {
            while (exclusive || waitingExclusive > 0) {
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

    private void enterExclusive() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingExclusive++;
            try {
                while (exclusive || activeOperations != 0) {
                    try {
                        gate.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                exclusive = true;
            } finally {
                waitingExclusive--;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveExclusive() {
        synchronized (gate) {
            exclusive = false;
            gate.notifyAll();
        }
    }
}

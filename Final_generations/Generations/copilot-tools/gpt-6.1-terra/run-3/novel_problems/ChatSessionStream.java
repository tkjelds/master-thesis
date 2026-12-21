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

    private static final class UserNode {
        final String name;
        UserNode next;

        UserNode(String name, UserNode next) {
            this.name = name;
            this.next = next;
        }
    }

    private static final class Stripe {
        UserNode users;
    }

    /*
     * Shared access permits ordinary operations to overlap. Exclusive access
     * gives close and snapshot a coherent view across all stripes and history.
     */
    private static final class Gate {
        private int readers;
        private int waitingWriters;
        private boolean writer;

        void enterShared() {
            boolean interrupted = false;
            synchronized (this) {
                while (writer || waitingWriters != 0) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                readers++;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void leaveShared() {
            synchronized (this) {
                readers--;
                if (readers == 0) {
                    notifyAll();
                }
            }
        }

        void enterExclusive() {
            boolean interrupted = false;
            synchronized (this) {
                waitingWriters++;
                try {
                    while (writer || readers != 0) {
                        try {
                            wait();
                        } catch (InterruptedException e) {
                            interrupted = true;
                        }
                    }
                    writer = true;
                } finally {
                    waitingWriters--;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void leaveExclusive() {
            synchronized (this) {
                writer = false;
                notifyAll();
            }
        }
    }

    private final Gate gate = new Gate();
    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];
    private final Object historyLock = new Object();
    private final Object cursorLock = new Object();

    private Message[] messages = new Message[0];
    private int messageCount;
    private char[] history = new char[0];
    private int historyLength;
    private int cursor;
    private long sequence;
    private boolean closed;

    public ChatSessionStream() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    public boolean addUser(String user) {
        gate.enterShared();
        try {
            requireOpen();
            validateUser(user);
            Stripe stripe = stripeFor(user);
            synchronized (stripe) {
                if (contains(stripe, user)) {
                    return false;
                }
                stripe.users = new UserNode(user, stripe.users);
                return true;
            }
        } finally {
            gate.leaveShared();
        }
    }

    public boolean removeUser(String user) {
        gate.enterShared();
        try {
            requireOpen();
            validateUser(user);
            Stripe stripe = stripeFor(user);
            synchronized (stripe) {
                UserNode previous = null;
                UserNode current = stripe.users;
                while (current != null) {
                    if (current.name.equals(user)) {
                        if (previous == null) {
                            stripe.users = current.next;
                        } else {
                            previous.next = current.next;
                        }
                        return true;
                    }
                    previous = current;
                    current = current.next;
                }
                return false;
            }
        } finally {
            gate.leaveShared();
        }
    }

    public long send(String user, String text) {
        gate.enterShared();
        try {
            requireOpen();
            validateUser(user);
            validateText(text);
            return sendValidated(user, text);
        } finally {
            gate.leaveShared();
        }
    }

    public long write(String command) {
        gate.enterShared();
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
            gate.leaveShared();
        }
    }

    public String read(int maxChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }
        gate.enterShared();
        try {
            synchronized (cursorLock) {
                char[] data;
                int available;
                synchronized (historyLock) {
                    data = history;
                    available = historyLength - cursor;
                }
                int count = maxChars < available ? maxChars : available;
                String result = new String(data, cursor, count);
                cursor += count;
                return result;
            }
        } finally {
            gate.leaveShared();
        }
    }

    public void seek(int position) {
        gate.enterShared();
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
            gate.leaveShared();
        }
    }

    public void close() {
        gate.enterExclusive();
        try {
            closed = true;
        } finally {
            gate.leaveExclusive();
        }
    }

    public Snapshot snapshot() {
        gate.enterExclusive();
        try {
            long userCount = 0;
            for (int i = 0; i < stripes.length; i++) {
                for (UserNode node = stripes[i].users; node != null; node = node.next) {
                    userCount++;
                }
            }
            if (userCount > Integer.MAX_VALUE) {
                throw new IllegalStateException("Too many users for a snapshot");
            }

            String[] userCopy = new String[(int) userCount];
            int userIndex = 0;
            for (int i = 0; i < stripes.length; i++) {
                for (UserNode node = stripes[i].users; node != null; node = node.next) {
                    userCopy[userIndex++] = node.name;
                }
            }

            Message[] messageCopy = new Message[messageCount];
            for (int i = 0; i < messageCount; i++) {
                messageCopy[i] = messages[i];
            }

            return new Snapshot(userCopy, messageCopy,
                    new String(history, 0, historyLength),
                    cursor, sequence, closed);
        } finally {
            gate.leaveExclusive();
        }
    }

    private long sendValidated(String user, String text) {
        Stripe stripe = stripeFor(user);
        synchronized (stripe) {
            if (!contains(stripe, user)) {
                throw new IllegalArgumentException("User is not registered");
            }
            synchronized (historyLock) {
                if (sequence == Long.MAX_VALUE) {
                    throw new IllegalStateException("Sequence numbers exhausted");
                }
                long requiredLength = (long) historyLength + user.length()
                        + text.length() + 3;
                if (requiredLength > Integer.MAX_VALUE || messageCount == Integer.MAX_VALUE) {
                    throw new IllegalStateException("History capacity exhausted");
                }

                int newLength = (int) requiredLength;
                char[] newHistory = history;
                if (newLength > history.length) {
                    newHistory = new char[grownCapacity(history.length, newLength)];
                    for (int i = 0; i < historyLength; i++) {
                        newHistory[i] = history[i];
                    }
                }

                Message[] newMessages = messages;
                if (messageCount == messages.length) {
                    newMessages = new Message[grownCapacity(messages.length, messageCount + 1)];
                    for (int i = 0; i < messageCount; i++) {
                        newMessages[i] = messages[i];
                    }
                }

                long nextSequence = sequence + 1;
                Message message = new Message(nextSequence, user, text);
                int offset = historyLength;
                user.getChars(0, user.length(), newHistory, offset);
                offset += user.length();
                newHistory[offset++] = ':';
                newHistory[offset++] = ' ';
                text.getChars(0, text.length(), newHistory, offset);
                offset += text.length();
                newHistory[offset] = '\n';
                newMessages[messageCount] = message;

                history = newHistory;
                messages = newMessages;
                historyLength = newLength;
                messageCount++;
                sequence = nextSequence;
                return nextSequence;
            }
        }
    }

    private static int grownCapacity(int current, int required) {
        long grown = (long) current + (current >> 1) + 1;
        if (grown < required) {
            grown = required;
        }
        if (grown > Integer.MAX_VALUE) {
            grown = Integer.MAX_VALUE;
        }
        return (int) grown;
    }

    private Stripe stripeFor(String user) {
        return stripes[(user.hashCode() & Integer.MAX_VALUE) % stripes.length];
    }

    private static boolean contains(Stripe stripe, String user) {
        for (UserNode node = stripe.users; node != null; node = node.next) {
            if (node.name.equals(user)) {
                return true;
            }
        }
        return false;
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException("Session is closed");
        }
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
}

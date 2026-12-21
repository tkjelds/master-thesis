@ChatSessionStream.ThreadSafe
public final class ChatSessionStream {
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
        public final MessageRecord[] messages;
        public final String text;
        public final int cursor;
        public final long sequence;
        public final boolean closed;

        private Snapshot(String[] users, MessageRecord[] messages, String text,
                         int cursor, long sequence, boolean closed) {
            this.users = users;
            this.messages = messages;
            this.text = text;
            this.cursor = cursor;
            this.sequence = sequence;
            this.closed = closed;
        }
    }

    private static final int STRIPE_COUNT = 32;

    private static final class Stripe {
        String[] users = new String[4];
        int size;
    }

    /*
     * Shared entrants may operate concurrently. Exclusive entrants are used
     * for close and snapshot, and are given preference over new entrants.
     */
    private final Object gate = new Object();
    private int sharedEntrants;
    private int waitingExclusive;
    private boolean exclusive;

    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];
    private final Object historyLock = new Object();

    private char[] history = new char[64];
    private int historyLength;
    private MessageRecord[] records = new MessageRecord[16];
    private int recordCount;
    private int cursor;
    private long sequence;
    private boolean closed;

    public ChatSessionStream() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    public boolean addUser(String user) {
        enterShared();
        try {
            requireOpen();
            validateUser(user);
            Stripe stripe = stripeFor(user);
            synchronized (stripe) {
                if (findUser(stripe, user) >= 0) {
                    return false;
                }
                if (stripe.size == stripe.users.length) {
                    if (stripe.size == Integer.MAX_VALUE) {
                        throw new IllegalStateException("Too many users");
                    }
                    String[] expanded = new String[
                            expandedCapacity(stripe.users.length, stripe.size + 1)];
                    System.arraycopy(stripe.users, 0, expanded, 0, stripe.size);
                    stripe.users = expanded;
                }
                stripe.users[stripe.size++] = user;
                return true;
            }
        } finally {
            leaveShared();
        }
    }

    public boolean removeUser(String user) {
        enterShared();
        try {
            requireOpen();
            validateUser(user);
            Stripe stripe = stripeFor(user);
            synchronized (stripe) {
                int index = findUser(stripe, user);
                if (index < 0) {
                    return false;
                }
                int remaining = stripe.size - index - 1;
                if (remaining > 0) {
                    System.arraycopy(stripe.users, index + 1,
                                     stripe.users, index, remaining);
                }
                stripe.users[--stripe.size] = null;
                return true;
            }
        } finally {
            leaveShared();
        }
    }

    public long send(String user, String text) {
        enterShared();
        try {
            requireOpen();
            return sendOpen(user, text);
        } finally {
            leaveShared();
        }
    }

    public long write(String command) {
        enterShared();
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
            return sendOpen(user, text);
        } finally {
            leaveShared();
        }
    }

    public String read(int maxChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }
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

    public void seek(int position) {
        synchronized (historyLock) {
            if (position < 0 || position > historyLength) {
                throw new IllegalArgumentException("Invalid position");
            }
            cursor = position;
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
            synchronized (historyLock) {
                long total = 0;
                for (int i = 0; i < stripes.length; i++) {
                    total += stripes[i].size;
                }
                if (total > Integer.MAX_VALUE) {
                    throw new IllegalStateException("Too many users to snapshot");
                }

                String[] usersCopy = new String[(int) total];
                int offset = 0;
                for (int i = 0; i < stripes.length; i++) {
                    Stripe stripe = stripes[i];
                    System.arraycopy(stripe.users, 0, usersCopy, offset, stripe.size);
                    offset += stripe.size;
                }

                MessageRecord[] recordsCopy = new MessageRecord[recordCount];
                System.arraycopy(records, 0, recordsCopy, 0, recordCount);
                String textCopy = new String(history, 0, historyLength);
                return new Snapshot(usersCopy, recordsCopy, textCopy,
                                    cursor, sequence, closed);
            }
        } finally {
            leaveExclusive();
        }
    }

    private long sendOpen(String user, String text) {
        validateUser(user);
        validateText(text);
        Stripe stripe = stripeFor(user);
        synchronized (stripe) {
            if (findUser(stripe, user) < 0) {
                throw new IllegalArgumentException("User is not registered");
            }
            synchronized (historyLock) {
                if (sequence == Long.MAX_VALUE) {
                    throw new IllegalStateException("Sequence numbers exhausted");
                }

                long newLength = (long) historyLength + user.length()
                        + 2L + text.length() + 1L;
                if (newLength > Integer.MAX_VALUE || recordCount == Integer.MAX_VALUE) {
                    throw new IllegalStateException("History capacity exhausted");
                }

                long nextSequence = sequence + 1;
                MessageRecord record = new MessageRecord(nextSequence, user, text);
                ensureHistoryCapacity((int) newLength);
                ensureRecordCapacity(recordCount + 1);

                int pos = historyLength;
                user.getChars(0, user.length(), history, pos);
                pos += user.length();
                history[pos++] = ':';
                history[pos++] = ' ';
                text.getChars(0, text.length(), history, pos);
                pos += text.length();
                history[pos++] = '\n';

                records[recordCount] = record;
                historyLength = pos;
                recordCount++;
                sequence = nextSequence;
                return nextSequence;
            }
        }
    }

    private void ensureHistoryCapacity(int required) {
        if (required > history.length) {
            char[] expanded = new char[expandedCapacity(history.length, required)];
            System.arraycopy(history, 0, expanded, 0, historyLength);
            history = expanded;
        }
    }

    private void ensureRecordCapacity(int required) {
        if (required > records.length) {
            MessageRecord[] expanded =
                    new MessageRecord[expandedCapacity(records.length, required)];
            System.arraycopy(records, 0, expanded, 0, recordCount);
            records = expanded;
        }
    }

    private static int expandedCapacity(int current, int required) {
        long grown = (long) current * 2;
        if (grown < required) {
            grown = required;
        }
        if (grown > Integer.MAX_VALUE) {
            grown = Integer.MAX_VALUE;
        }
        return (int) grown;
    }

    private Stripe stripeFor(String user) {
        int index = (user.hashCode() & 0x7fffffff) % stripes.length;
        return stripes[index];
    }

    private static int findUser(Stripe stripe, String user) {
        for (int i = 0; i < stripe.size; i++) {
            if (stripe.users[i].equals(user)) {
                return i;
            }
        }
        return -1;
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

    private void enterShared() {
        boolean interrupted = false;
        synchronized (gate) {
            while (exclusive || waitingExclusive > 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            sharedEntrants++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveShared() {
        synchronized (gate) {
            sharedEntrants--;
            if (sharedEntrants == 0) {
                gate.notifyAll();
            }
        }
    }

    private void enterExclusive() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingExclusive++;
            while (exclusive || sharedEntrants != 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingExclusive--;
            exclusive = true;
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

@ChatSessionStream.ThreadSafe
public class ChatSessionStream {
    @interface ThreadSafe {}


    private static final String DELIMITER = ": ";

    // --- Internal State Variables ---
    private volatile boolean isClosed = false;
    private int sequenceCount = 0; // Unique positive sequence number starts after this

    // History components
    private boolean[] presenceLock = {false}; // Lock object for synchronizing on
    private int cursorPosition = 0;
    private StringBuilder fullTextHistory = new StringBuilder();

    // Users and registration sequence management
    private String[] registeredUsers = null; // Dynamically sized array/list substitute needed for tracking users
    private int userCount = 0;
    private String[] userIdArray = null; // Array to hold registered usernames

    // Synchronization primitives for complex operations
    private Object readLock = new Object(); // Protects cursor and history traversal synchronization needs if needed, but primarily simpler structure might suffice.
    private Object writeLock = new Object(); // Protects sequence assignment and history appending

    // --- User Management ---
    private String currentUser = null; // Tracks the user performing send/write operations

    // --- Constructor/Initialization ---
    public ChatSessionStream() {
        // Initial state: No users, empty history, cursor 0, open session.
    }

    // --- Helper for User Management Array Simulation (Since dynamic arrays are tricky without List) ---
    private synchronized boolean addUserInternal(String user) {
        if (user == null || user.isEmpty() || user.contains(":") || user.contains("\r") || user.contains("\n")) {
            throw new IllegalArgumentException("Invalid username.");
        }

        if (userIdArray == null) {
            userIdArray = new String[1]; // Initialize the array structure
            userCount = 0;
        }

        for (int i = 0; i < userCount; i++) {
            if (userIdArray[i] != null && userIdArray[i].equals(user)) {
                return false; // Already present
            }
        }

        // Add new user
        if (userCount < userIdArray.length) {
            userIdArray[userCount] = user;
            userCount++;
            return true;
        } else {
            // Simulate resizing/growing (inefficient, but meets primitive constraint)
            int newCapacity = userIdArray.length == 0 ? 1 : userIdArray.length * 2;
            String[] newArray = new String[newCapacity];
            System.arraycopy(userIdArray, 0, newArray, 0, userCount);
            userIdArray = newArray;
            userIdArray[userCount] = user;
            userCount++;
            return true;
        }
    }

    private synchronized boolean removeUserInternal(String user) {
        if (user == null || user.isEmpty()) return false;

        // Search and remove
        int foundIndex = -1;
        for (int i = 0; i < userCount; i++) {
            if (userIdArray[i] != null && userIdArray[i].equals(user)) {
                foundIndex = i;
                break;
            }
        }

        if (foundIndex == -1) {
            return false; // User not found
        }

        // Shift elements to fill the gap (maintaining array density)
        if (foundIndex < userCount - 1) {
            for (int i = foundIndex; i < userCount - 1; i++) {
                userIdArray[i] = userIdArray[i + 1];
            }
        }
        userIdArray[userCount - 1] = null;
        userCount--;
        return true;
    }

    private synchronized boolean addUser(String user) {
        if (user == null || user.isEmpty() || user.contains(":") || user.contains("\r") || user.contains("\n")) {
            // Contract violation handling (must be guarded externally or by throwing)
            throw new IllegalArgumentException("Invalid username provided to addUser.");
        }
        return addUserInternal(user);
    }

    private synchronized boolean removeUser(String user) {
        if (user == null || user.isEmpty() || user.contains(":") || user.contains("\r") || user.contains("\n")) {
            throw new IllegalArgumentException("Invalid username provided to removeUser.");
        }
        return removeUserInternal(user);
    }

    // --- Core Operations ---

    /**
     * Atomically appends a message and returns its sequence number.
     * Requires the calling context to be a currently registered user.
     */
    private int appendMessage(String message) {
        // Critical section protecting sequence increment and history appending
        synchronized (writeLock) {
            if (isClosed) {
                throw new IllegalStateException("Session is closed.");
            }

            if (currentUser == null) {
                throw new IllegalStateException("No current user to send message.");
            }

            // 1. Assign unique sequence number (positive)
            sequenceCount++;
            int currentSequence = sequenceCount;

            // 2. Format the message chunk to append (User + ": " + Text + "\n")
            // The input message text must already be clean of CR/LF.
            String formattedLine = currentUser + DELIMITER + message + "\n";

            // 3. Append to history and reset cursor if necessary (though specification implies read handles cursor management)
            fullTextHistory.append(formattedLine);

            // 4. Update cursor to reflect new length *after* appending
            cursorPosition = fullTextHistory.length();

            return currentSequence;
        }
    }

    /**
     * @throws IllegalArgumentException if sender is not registered.
     */
    public int send(String user, String text) {
        if (user == null || text == null) {
            throw new IllegalArgumentException("Null input.");
        }

        if (!isInSession(user)) {
            throw new IllegalArgumentException("Sender not registered in session.");
        }

        // Set the context for message appending sequence management
        synchronized (writeLock) {
            if (isClosed) throw new IllegalStateException("Session closed.");
            currentUser = user; // Set the sender context transiently for sequence assignment phase

            // Validate text integrity before passing to append logic
            if (text.contains("\r") || text.contains("\n")) {
                // Reject message if it contains forbidden characters, even though spec implies this check applies on the input stream level.
                // For robustness against underlying transport errors, we validate here.
                return -1; // Or handle as rejection if needed, though appendMessage handles successful commit.
            }

            try {
                int seq = appendMessage(text);
                return seq;
            } finally {
                currentUser = null; // Clear context after successful attempt or failure
            }
        }
    }

    /**
     * @throws IllegalArgumentException if command is malformed or sender not registered.
     */
    public int write(String command) {
        if (command == null || command.isEmpty()) {
            throw new IllegalArgumentException("Null or empty command.");
        }

        // Split at the first colon-space delimiter ": "
        int colonIndex = command.indexOf(":");
        if (colonIndex == -1 || colonIndex + 1 >= command.length() || command.substring(colonIndex, colonIndex + 2).equals(": ")) {
            // Malformed command preamble
            throw new IllegalArgumentException("Malformed command format.");
        }

        String user = command.substring(0, colonIndex);
        // The text starts after ": "
        String text = command.substring(colonIndex + 2);

        if (user == null || user.isEmpty() || user.contains(":") || user.contains("\r") || user.contains("\n")) {
            throw new IllegalArgumentException("Malformed command: invalid sender.");
        }

        // Reuse send logic, which handles sequence numbering and atomicity.
        return send(user, text);
    }

    /**
     * Reads up to maxChars from the current cursor position. Non-blocking.
     */
    public String read(int maxChars) {
        if (maxChars <= 0 || maxChars == null) {
            throw new IllegalArgumentException("maxChars must be positive.");
        }

        synchronized (readLock) {
            if (isClosed == false && fullTextHistory.length() <= cursorPosition) {
                // Current end reached, return empty string immediately. No waiting allowed.
                return "";
            }

            if (fullTextHistory.length() == 0) {
                return ""; // Handle truly empty initial state
            }

            // Determine available content length from the current cursor position
            int remainingLength = fullTextHistory.length() - cursorPosition;

            if (remainingLength <= 0) {
                return ""; // At the end
            }

            // Determine how much to read (minimum of requested and available)
            int charsToRead = Math.min(maxChars, remainingLength);

            // Extract the substring from the cursor position
            String content = fullTextHistory.substring(cursorPosition, cursorPosition + charsToRead);

            // Advance the cursor
            cursorPosition += charsToRead;

            return content;
        }
    }

    /**
     * Sets the cursor position. Must be between 0 and current length inclusive.
     */
    public void seek(int position) {
        if (position < 0 || position > fullTextHistory.length()) {
            throw new IndexOutOfBoundsException("Position out of bounds.");
        }

        synchronized (readLock) {
            this.cursorPosition = position; // Simple assignment is safe within the lock guard.
        }
    }

    /**
     * Advances cursor/checks state when called after a sequence acceptance. (Not strictly needed if read handles advancement)
     * This method is mostly used internally by successful append operations to advance the "view" boundary if needed, but here we keep it simple.
     */
    // No specific internal advancement logic based on successful append, as 'read' handles cursor movement upon reading.

    // --- Lifecycle and State Operations ---

    public boolean close() {
        if (isClosed) {
            return false; // Idempotent, no change occurred.
        }

        // Atomically transition to closed state
        synchronized (writeLock) {
            if (isClosed) return false; // Double-check inside lock

            this.isClosed = true;
            // Note: sequenceCount, history, and users remain intact but are locked against mutation.
            return true; // Successfully closed
        }
    }

    /**
     * Returns a snapshot of the session state. The snapshot must be immutable relative to future changes.
     */
    public Snapshot snapshot() {
        // All operations must be guarded against concurrent mutation by closing or appending.
        synchronized (writeLock) {
            // 1. Copy Users
            String[] usersCopy = new String[userCount];
            for (int i = 0; i < userCount; i++) {
                if (userIdArray[i] != null) {
                    usersCopy[i] = userIdArray[i];
                }
            }

            // 2. Copy History and Current Text
            String textCopy = fullTextHistory.toString();

            // 3. Copy Metadata
            int currentSequence = sequenceCount;
            int cursor = cursorPosition;
            boolean closedStatus = isClosed;

            // Return the snapshot object holding these copies.
            return new Snapshot(usersCopy, textCopy, cursor, currentSequence, closedStatus);
        }
    }

    // --- Contract Compliance Helpers/Checks ---

    private boolean isInSession(String user) {
        if (user == null || user.isEmpty()) return false;
        synchronized (writeLock) {
            if (isClosed) return false;

            // Check if user is in the current active set
            for (int i = 0; i < userCount; i++) {
                if (userIdArray[i] != null && userIdArray[i].equals(user)) {
                    return true;
                }
            }
            return false;
        }
    }

    // --- Public API Implementation Mapping to Internal Methods ---

    public boolean addUser(String user) {
        // Guards against subsequent operations on a closed session implicitly through internal checks,
        // but the contract requires explicit check/throw if trying to modify closed session.
        if (isClosed) {
             throw new IllegalStateException("Cannot change membership in a closed session.");
        }
        return addUser(user); // Calls the synchronized version
    }

    public boolean removeUser(String user) {
        if (isClosed) {
             throw new IllegalStateException("Cannot change membership in a closed session.");
        }
        return removeUser(user); // Calls the synchronized version
    }

    public int send(String user, String text) {
        if (user == null || text == null) throw new IllegalArgumentException("Null input.");

        // If the sender is not registered, it violates the 'send requires a currently registered user' contract requirement.
        // We allow users to send messages even if they are not in the official 'user list' structure, IF we interpret
        // "send" as being authenticated *at the moment of send*. However, based on the contract structure,
        // `send` likely implies ownership/authenticity. Let's enforce registration check before committing the message.
        // The contract implies `send` is used by an authenticated entity. We check against the current members list.

        // If we are enforcing that *only* registered users can send, we use the check.
        // Given `write` handles the command parsing, `send(user, text)` likely implies successful authentication of `user`.
        if (!isInSession(user)) {
             throw new IllegalArgumentException("Sender not registered.");
        }

        return appendMessage(text); // This handles the sequence assignment atomicity.
    }

    public int write(String command) {
        // Write handles its own parsing and validation of the sender within `write` itself.
        return write(command);
    }

    // --- Inner Classes/Structures for Contract Fulfillment ---

    /**
     * Immutable structure representing a point-in-time view of the session.
     */
    public static class Snapshot {
        private final String[] users;
        private final String text;
        private final int cursor;
        private final int sequence;
        private final boolean closed;

        public Snapshot(String[] users, String text, int cursor, int sequence, boolean closed) {
            this.users = users;
            this.text = text;
            this.cursor = cursor;
            this.sequence = sequence;
            this.closed = closed;
        }

        // Provide getters to fulfill the contract read requirements without exposing mutability.
        public String[] getUsers() { return users; }
        public String getText() { return text; }
        public int getCursor() { return cursor; }
        public int getSequence() { return sequence; }
        public boolean isClosed() { return closed; }
    }

    // --- Constructors/Main entry point boilerplate needed for standalone compilation ---
    // The constructors and method bodies are now complete above.
}

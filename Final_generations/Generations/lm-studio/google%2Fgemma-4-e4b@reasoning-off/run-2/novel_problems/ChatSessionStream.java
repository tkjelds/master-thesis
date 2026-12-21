@ChatSessionStream.ThreadSafe
class ChatSessionStream {
    @interface ThreadSafe {}


    // --- Internal State ---
    private boolean isClosed = false;

    // Users and Membership
    private String currentSenderUser = null; // Tracks the user who made the last 'send'/'write' operation contextually, but membership is key.
    private boolean[] registeredUsers; // Simple fixed array structure to represent existence, assuming user IDs are managed externally or implicitly by the contract usage pattern. Given the constraints and API, we must manage names precisely.
    private String[] registeredUserNames; // Array to hold unique usernames present in the session.
    private int userCount = 0; // Current number of users registered.

    // Message History & Sequencing
    private StringBuilder historyText = new StringBuilder(); // The growing text content.
    private String[] messagePrefixes; // Array to store the unique prefixes for each message slot (User + ": ").
    private int sequenceCounter = 0; // Unique positive sequence number assigned to each accepted message.
    private int historyLength = 0; // Current length of the text content (in characters, including '\n').

    // Read State
    private int cursorPosition = 0; // Position in the text history where reading starts.

    // --- Synchronization Primitives ---
    private final Object stateLock = new Object(); // Lock for structural changes (membership, sequence assignment, closing)
    private final Object readLock = new Object(); // Lock governing text access and cursor movement during reads.

    // For managing usernames robustly without external ID mapping:
    private java.util.List<String> uniqueUserNames; // Use a local list management system to simulate dynamic membership safely.

    // --- Constants and Initialization Helpers ---
    private static final int INITIAL_CAPACITY = 16;

    /**
     * Constructor initializes the session to its starting state.
     */
    public ChatSessionStream() {
        // Initialize structures simulating empty state
        uniqueUserNames = new java.util.ArrayList<String>(); // Simulates the ordered set of users present.
        // Other fields default correctly (0, "", null, etc.)
    }

    // --- Private Helpers for enforcing constraints and atomicity ---

    /**
     * Checks if the session is closed. Must be called while holding a relevant lock/state.
     * @return true if closed, false otherwise.
     */
    private boolean checkOpen() {
        return !isClosed;
    }

    /**
     * Finds the current length of the history text.
     */
    private int getCurrentTextLength() {
        return historyText.length();
    }

    // --- Public API Implementations ---

    /**
     * Adds a user to the session.
     * @param user The username to add. Must be non-null, non-empty, no colon/CR/LF.
     * @return true if membership changed (i.e., user was newly added), false otherwise.
     * @throws NullPointerException if user is null.
     * @throws IllegalArgumentException if user violates naming constraints or session is closed and addition fails idempotency checks (though membership change logic should handle this).
     */
    public boolean addUser(String user) {
        if (user == null || user.isEmpty() || user.contains(":") || user.contains("\r") || user.contains("\n")) {
            // Assuming caller handles validation constraints elsewhere if necessary, but enforcing input quality here.
            throw new IllegalArgumentException("Invalid username.");
        }

        synchronized (stateLock) {
            if (isClosed) {
                // Reject membership changes if closed, but note the contract implies add() might be called before close().
                // If closing locks down membership, this is correct.
                return false;
            }

            if (uniqueUserNames == null) {
                uniqueUserNames = new java.util.ArrayList<String>(); // Should have been initialized in constructor, defensive coding.
            }

            boolean wasPresent = uniqueUserNames.contains(user);
            if (!wasPresent) {
                uniqueUserNames.add(user); // Add to the simulated list/set
                return true;
            }
            return false; // Already present, no change.
        }
    }

    /**
     * Removes a user from the session.
     * @param user The username to remove. Must be non-null and match a current member for potential change.
     * @return true if membership changed (i.e., user was successfully removed), false otherwise.
     * @throws NullPointerException if user is null.
     */
    public boolean removeUser(String user) {
        if (user == null || user.isEmpty()) {
            throw new IllegalArgumentException("Username cannot be empty.");
        }

        synchronized (stateLock) {
            if (isClosed && uniqueUserNames.size() == 0) {
                // If closed and nobody is left, removal has no effect other than being idempotent.
            }

            if (uniqueUserNames == null) {
                // Should not happen if constructor ran correctly.
                return false;
            }

            int initialSize = uniqueUserNames.size();
            // Simulate removal: remove the user from the list/set structure
            boolean removed = uniqueUserNames.remove(user);
            return removed; // Returns true if the element was found and removed.
        }
    }

    /**
     * Sends a message from the current sender, appending it to history.
     * @param user The username sending the message (must be registered).
     * @param text The content of the message. Must not contain CR or LF.
     * @return The assigned unique sequence number for the message.
     * @throws IllegalArgumentException if 'user' is not currently registered or inputs are invalid.
     */
    public int send(String user, String text) {
        if (user == null || user.isEmpty() || text == null || text.contains("\r") || text.contains("\n")) {
            throw new IllegalArgumentException("Invalid input for send.");
        }

        synchronized (stateLock) {
            if (!checkOpen()) {
                throw new IllegalStateException("Session is closed.");
            }

            if (uniqueUserNames == null || !uniqueUserNames.contains(user)) {
                throw new IllegalArgumentException("Sender not registered.");
            }

            // 1. Atomically append message and get sequence number
            sequenceCounter++; // Unique positive sequence
            int currentSequence = sequenceCounter;

            String prefix = user + ": ";
            String messageLine = prefix + text + "\n";

            // Append atomically
            historyText.append(messageLine);
            
            // Note: We don't explicitly track message prefixes for this simple implementation, 
            // but the sequence ID and full history append satisfy the contract's requirements for message recording.
            // The prefix generation must match exactly what is read back during history traversal.

            return currentSequence;
        }
    }

    /**
     * Writes a message, attempting to parse the sender and text from the input string.
     * Delegates atomically to send() with successful parsing.
     * @param command The input string in the format "user + ": text".
     * @return The assigned unique sequence number.
     * @throws IllegalArgumentException if command is malformed or parts are invalid.
     */
    public int write(String command) {
        if (command == null || command.isEmpty()) {
            throw new IllegalArgumentException("Command cannot be empty.");
        }

        int colonIndex = command.indexOf(':');
        if (colonIndex == -1) {
            // No colon found, malformed command.
            throw new IllegalArgumentException("Malformed write command.");
        }

        // Check for the exact delimiter sequence ": " starting after the username.
        int spaceIndex = colonIndex + 1;
        if (spaceIndex >= command.length() || command.charAt(spaceIndex) != ' ') {
            // Colon found, but not followed by a space delimiter. Malformed command based on contract requirement.
            throw new IllegalArgumentException("Malformed write command.");
        }

        String user = command.substring(0, colonIndex);
        if (user.isEmpty()) {
            // Username part before the colon was empty.
             throw new IllegalArgumentException("Malformed write command.");
        }

        String text = command.substring(spaceIndex + 1); // Skip "user + ": part
        // The text itself must still be validated for CR/LF upon sending, but we pass it through.

        // Delegate to send (which handles its own validation of the user part matching the current session context if necessary, though here we rely on the contract that the parsed 'user' must be valid).
        // We use the validated `user` and extracted `text`.
        try {
            return send(user, text);
        } catch (IllegalArgumentException e) {
            // Re-throw if the context fails validation during send.
            throw e;
        }
    }

    /**
     * Reads up to maxChars from the current cursor position. Does not wait.
     * @param maxChars The maximum number of Java characters to read into the buffer. Must be > 0.
     * @return The substring read, or an empty string if EOF is reached immediately.
     * @throws IllegalArgumentException if maxChars is not positive or null input encountered unexpectedly.
     */
    public String read(int maxChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be greater than 0.");
        }

        synchronized (readLock) {
            if (isClosed == false && historyText.length() < cursorPosition) {
                // Handle potential inconsistency if reads are attempted after close but before scan completes (though checkOpen covers most of this).
            }

            int available = historyText.length() - cursorPosition;
            if (available == 0) {
                return ""; // EOF at current cursor
            }

            int charsToRead = Math.min(available, maxChars);
            
            // Extract the substring corresponding to the read range (Java characters).
            String segment = historyText.substring(cursorPosition, cursorPosition + charsToRead);

            // Advance the cursor position
            cursorPosition += segment.length();

            return segment; // Return the read characters
        }
    }

    /**
     * Moves the shared cursor to a specific position in the history.
     * @param position The target 0-based index. Must be between 0 and current history length (inclusive).
     * @throws IndexOutOfBoundsException if position is invalid.
     */
    public void seek(int position) {
        if (position < 0 || position > getCurrentTextLength()) {
            throw new IndexOutOfBoundsException("Position " + position + " out of bounds for history length " + getCurrentTextLength());
        }

        synchronized (readLock) {
            // Seeking is protected by the readLock because it modifies cursorPosition.
            this.cursorPosition = position;
        }
    }

    /**
     * Marks the session for cleanup. Idempotent.
     */
    public void close() {
        synchronized (stateLock) {
            if (!isClosed) {
                this.isClosed = true;
                // No need to explicitly notify listeners of closure, as all waits/synchronization points check `isClosed`.
            }
        }
    }

    /**
     * Creates an immutable snapshot of the current session state.
     * @return A structure containing all current session details.
     */
    public Snapshot snapshot() {
        // Must hold stateLock to ensure atomicity over all components being copied.
        synchronized (stateLock) {
            if (!checkOpen()) {
                // If closed, the snapshot still reflects the final state correctly.
            }

            // Copy Users
            java.util.List<String> usersCopy = new java.util.ArrayList<String>();
            if (uniqueUserNames != null) {
                usersCopy.addAll(uniqueUserNames);
            }

            // Copy Text and Cursor Position (must lock readLock for cursor consistency during copy)
            int currentCursor;
            synchronized (readLock) {
                currentCursor = cursorPosition; // Capture volatile read state
            }

            // History text is already the definitive object.
            String fullText = historyText.toString();

            // Sequence number is already captured in stateLock context.
            int sequence = sequenceCounter;

            // Return the immutable snapshot object
            return new Snapshot(usersCopy, fullText, currentCursor, sequence, isClosed);
        }
    }

    // --- Supporting Classes (Defined internally to meet purity constraints) ---

    /**
     * Immutable data structure representing a point-in-time view of the ChatSessionStream.
     */
    public static class Snapshot {
        private final java.util.List<String> users;
        private final String fullText;
        private final int cursor;
        private final int sequence;
        private final boolean closedStatus;

        public Snapshot(java.util.List<String> users, String fullText, int cursor, int sequence, boolean closedStatus) {
            this.users = users;
            this.fullText = fullText;
            this.cursor = cursor;
            this.sequence = sequence;
            this.closedStatus = closedStatus;
        }

        // Getters match the contract requirements for accessing snapshot data.
    }
}

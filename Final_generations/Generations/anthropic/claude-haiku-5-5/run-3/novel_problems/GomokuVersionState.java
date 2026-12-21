@GomokuVersionState.ThreadSafe
public class GomokuVersionState {
    @interface ThreadSafe {}


    private static final char EMPTY = '.';
    private static final char PLAYER_X = 'X';
    private static final char PLAYER_O = 'O';
    private static final char NO_WINNER = '.';

    public enum MoveStatus {
        OK,
        STALE_REVISION,
        FINISHED,
        WRONG_TURN,
        OCCUPIED
    }

    public static final class MoveResult {
        private final MoveStatus status;
        private final long revision;
        private final long generation;
        private final char winner;

        private MoveResult(MoveStatus status, long revision, long generation, char winner) {
            this.status = status;
            this.revision = revision;
            this.generation = generation;
            this.winner = winner;
        }

        public MoveStatus getStatus() {
            return status;
        }

        public long getRevision() {
            return revision;
        }

        public long getGeneration() {
            return generation;
        }

        /** 'X', 'O', or '.' when there is no winner. */
        public char getWinner() {
            return winner;
        }
    }

    public static final class Snapshot {
        private final int size;
        private final char[][] board;
        private final char currentPlayer;
        private final int moveCount;
        private final char winner;
        private final boolean draw;
        private final long revision;
        private final long generation;
        private final String version;

        private Snapshot(int size, char[][] board, char currentPlayer, int moveCount,
                         char winner, boolean draw, long revision, long generation,
                         String version) {
            this.size = size;
            this.board = board;
            this.currentPlayer = currentPlayer;
            this.moveCount = moveCount;
            this.winner = winner;
            this.draw = draw;
            this.revision = revision;
            this.generation = generation;
            this.version = version;
        }

        public int getSize() {
            return size;
        }

        /** Returns a deep copy of the board. */
        public char[][] getBoard() {
            return copyBoard(board, size);
        }

        public char getCurrentPlayer() {
            return currentPlayer;
        }

        public int getMoveCount() {
            return moveCount;
        }

        /** 'X', 'O', or '.' when there is no winner. */
        public char getWinner() {
            return winner;
        }

        public boolean isDraw() {
            return draw;
        }

        public boolean isFinished() {
            return winner != NO_WINNER || draw;
        }

        public long getRevision() {
            return revision;
        }

        public long getGeneration() {
            return generation;
        }

        public String getVersion() {
            return version;
        }
    }

    // All mutable state below is guarded by 'lock'.
    private final Object lock = new Object();
    private final int size;
    private final char[][] board;
    private char currentPlayer = PLAYER_X;
    private int moveCount;
    private char winner = NO_WINNER;
    private boolean draw;
    private long revision;
    private long generation;

    public GomokuVersionState(int boardSize) {
        if (boardSize < 5) {
            throw new IllegalArgumentException("board size must be at least 5");
        }
        this.size = boardSize;
        this.board = new char[boardSize][boardSize];
        for (int r = 0; r < boardSize; r++) {
            for (int c = 0; c < boardSize; c++) {
                board[r][c] = EMPTY;
            }
        }
    }

    /**
     * Attempts a move without blocking. Checks are performed in order:
     * revision, terminal state, turn, cell occupancy. Failures return a
     * status and do not mutate state or consume a revision.
     */
    public MoveResult makeMove(char player, int row, int column, long expectedRevision) {
        validatePlayer(player);
        if (row < 0 || row >= size || column < 0 || column >= size) {
            throw new IllegalArgumentException("coordinates out of bounds");
        }
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("revision must not be negative");
        }

        synchronized (lock) {
            if (expectedRevision != revision) {
                return new MoveResult(MoveStatus.STALE_REVISION, revision, generation, winner);
            }
            if (winner != NO_WINNER || draw) {
                return new MoveResult(MoveStatus.FINISHED, revision, generation, winner);
            }
            if (player != currentPlayer) {
                return new MoveResult(MoveStatus.WRONG_TURN, revision, generation, winner);
            }
            if (board[row][column] != EMPTY) {
                return new MoveResult(MoveStatus.OCCUPIED, revision, generation, winner);
            }
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }

            board[row][column] = player;
            moveCount++;

            if (hasFiveOrMore(row, column, player)) {
                winner = player;
            } else if (moveCount == size * size) {
                draw = true;
            } else {
                currentPlayer = (player == PLAYER_X) ? PLAYER_O : PLAYER_X;
            }

            revision++;
            return new MoveResult(MoveStatus.OK, revision, generation, winner);
        }
    }

    /**
     * Clears the board and restores the starting state. Advances generation
     * and revision once. Returns a deep snapshot of the new state.
     */
    public Snapshot reset() {
        synchronized (lock) {
            if (generation == Long.MAX_VALUE || revision == Long.MAX_VALUE) {
                throw new IllegalStateException("generation or revision overflow");
            }
            for (int r = 0; r < size; r++) {
                for (int c = 0; c < size; c++) {
                    board[r][c] = EMPTY;
                }
            }
            currentPlayer = PLAYER_X;
            moveCount = 0;
            winner = NO_WINNER;
            draw = false;
            generation++;
            revision++;
            return snapshotLocked();
        }
    }

    /** Returns a consistent deep snapshot of all state taken atomically. */
    public Snapshot snapshot() {
        synchronized (lock) {
            return snapshotLocked();
        }
    }

    // Must be called while holding lock.
    private Snapshot snapshotLocked() {
        String version = size + "." + moveCount + "." + (int) currentPlayer;
        if (winner == PLAYER_X) {
            version += ".WIN_X";
        } else if (winner == PLAYER_O) {
            version += ".WIN_O";
        } else if (draw) {
            version += ".DRAW";
        }
        return new Snapshot(size, copyBoard(board, size), currentPlayer, moveCount,
                winner, draw, revision, generation, version);
    }

    // Must be called while holding lock.
    private boolean hasFiveOrMore(int row, int column, char player) {
        int[][] directions = {{0, 1}, {1, 0}, {1, 1}, {1, -1}};
        for (int[] d : directions) {
            int count = 1;
            count += countDirection(row, column, d[0], d[1], player);
            count += countDirection(row, column, -d[0], -d[1], player);
            if (count >= 5) {
                return true;
            }
        }
        return false;
    }

    // Must be called while holding lock.
    private int countDirection(int row, int column, int dr, int dc, char player) {
        int count = 0;
        int r = row + dr;
        int c = column + dc;
        while (r >= 0 && r < size && c >= 0 && c < size && board[r][c] == player) {
            count++;
            r += dr;
            c += dc;
        }
        return count;
    }

    private static void validatePlayer(char player) {
        if (player != PLAYER_X && player != PLAYER_O) {
            throw new IllegalArgumentException("invalid player");
        }
    }

    private static char[][] copyBoard(char[][] source, int n) {
        char[][] copy = new char[n][];
        for (int r = 0; r < n; r++) {
            copy[r] = new char[n];
            System.arraycopy(source[r], 0, copy[r], 0, n);
        }
        return copy;
    }
}

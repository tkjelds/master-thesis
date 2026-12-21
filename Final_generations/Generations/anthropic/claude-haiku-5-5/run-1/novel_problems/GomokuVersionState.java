@GomokuVersionState.ThreadSafe
public final class GomokuVersionState {
    @interface ThreadSafe {}


    public static final char EMPTY = '.';
    public static final char X = 'X';
    public static final char O = 'O';

    public enum Status {
        OK,
        STALE_REVISION,
        FINISHED,
        WRONG_TURN,
        OCCUPIED
    }

    /**
     * Detached result of a makeMove call. Winner is 'X', 'O', or '.' when there is no winner.
     */
    public static final class MoveResult {
        private final Status status;
        private final long revision;
        private final long generation;
        private final char winner;

        MoveResult(Status status, long revision, long generation, char winner) {
            this.status = status;
            this.revision = revision;
            this.generation = generation;
            this.winner = winner;
        }

        public Status getStatus() {
            return status;
        }

        public long getRevision() {
            return revision;
        }

        public long getGeneration() {
            return generation;
        }

        public char getWinner() {
            return winner;
        }

        @Override
        public String toString() {
            return "MoveResult[status=" + status + ", revision=" + revision
                    + ", generation=" + generation + ", winner=" + winner + "]";
        }
    }

    /**
     * Deep-copied, internally consistent observation of the state.
     */
    public static final class Snapshot {
        private final char[][] board;
        private final char turn;
        private final char winner;
        private final boolean draw;
        private final int moveCount;
        private final long revision;
        private final long generation;
        private final String version;

        Snapshot(char[][] board, char turn, char winner, boolean draw,
                 int moveCount, long revision, long generation, String version) {
            this.board = board;
            this.turn = turn;
            this.winner = winner;
            this.draw = draw;
            this.moveCount = moveCount;
            this.revision = revision;
            this.generation = generation;
            this.version = version;
        }

        /** Returns a fresh deep copy of the board. */
        public char[][] getBoard() {
            return copyBoard(board);
        }

        public char getTurn() {
            return turn;
        }

        public char getWinner() {
            return winner;
        }

        public boolean isDraw() {
            return draw;
        }

        public boolean isFinished() {
            return winner != EMPTY || draw;
        }

        public int getMoveCount() {
            return moveCount;
        }

        public long getRevision() {
            return revision;
        }

        public long getGeneration() {
            return generation;
        }

        /** Display metadata only; not a concurrency token. */
        public String getVersion() {
            return version;
        }
    }

    private final int size;
    private final Object lock = new Object();

    // All mutable fields below are guarded by lock.
    private final char[][] board;
    private char currentPlayer = X;
    private int moveCount;
    private char winner = EMPTY;
    private boolean draw;
    private long generation;
    private long revision;

    /**
     * Operations never block: a move that cannot complete immediately returns a
     * failure status, and reset always completes once it enters the monitor.
     * Each operation holds the board monitor only for its short critical section.
     */
    public GomokuVersionState(int size) {
        if (size < 5) {
            throw new IllegalArgumentException("board size must be >= 5");
        }
        this.size = size;
        this.board = new char[size][size];
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                board[r][c] = EMPTY;
            }
        }
    }

    public MoveResult makeMove(char player, int row, int column, long expectedRevision) {
        validatePlayer(player);
        validateCoordinates(row, column);
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("expectedRevision must be non-negative");
        }

        synchronized (lock) {
            if (expectedRevision != revision) {
                return new MoveResult(Status.STALE_REVISION, revision, generation, winner);
            }
            if (isTerminal()) {
                return new MoveResult(Status.FINISHED, revision, generation, winner);
            }
            if (player != currentPlayer) {
                return new MoveResult(Status.WRONG_TURN, revision, generation, winner);
            }
            if (board[row][column] != EMPTY) {
                return new MoveResult(Status.OCCUPIED, revision, generation, winner);
            }
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }

            board[row][column] = player;
            moveCount++;

            if (hasFive(row, column, player)) {
                winner = player;
            } else if ((long) moveCount == (long) size * size) {
                draw = true;
            } else {
                currentPlayer = (player == X) ? O : X;
            }
            revision++;

            return new MoveResult(Status.OK, revision, generation, winner);
        }
    }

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
            currentPlayer = X;
            moveCount = 0;
            winner = EMPTY;
            draw = false;
            generation++;
            revision++;

            return buildSnapshotLocked();
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            return buildSnapshotLocked();
        }
    }

    // Must be called while holding lock.
    private Snapshot buildSnapshotLocked() {
        String version = size + "." + moveCount + "." + (int) currentPlayer;
        if (winner == X) {
            version += ".WIN_X";
        } else if (winner == O) {
            version += ".WIN_O";
        } else if (draw) {
            version += ".DRAW";
        }
        return new Snapshot(copyBoard(board), currentPlayer, winner, draw,
                moveCount, revision, generation, version);
    }

    // Must be called while holding lock.
    private boolean isTerminal() {
        return winner != EMPTY || draw;
    }

    // Must be called while holding lock. Checks the four line directions through (row, column).
    private boolean hasFive(int row, int column, char player) {
        int[][] directions = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
        for (int[] d : directions) {
            int count = 1 + countDirection(row, column, d[0], d[1], player)
                          + countDirection(row, column, -d[0], -d[1], player);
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

    private void validatePlayer(char player) {
        if (player != X && player != O) {
            throw new IllegalArgumentException("player must be 'X' or 'O'");
        }
    }

    private void validateCoordinates(int row, int column) {
        if (row < 0 || row >= size || column < 0 || column >= size) {
            throw new IllegalArgumentException("coordinates out of bounds");
        }
    }

    private static char[][] copyBoard(char[][] source) {
        char[][] copy = new char[source.length][];
        for (int r = 0; r < source.length; r++) {
            copy[r] = new char[source[r].length];
            System.arraycopy(source[r], 0, copy[r], 0, source[r].length);
        }
        return copy;
    }
}

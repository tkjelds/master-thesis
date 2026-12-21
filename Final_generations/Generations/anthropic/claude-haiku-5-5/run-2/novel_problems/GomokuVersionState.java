@GomokuVersionState.ThreadSafe
public class GomokuVersionState {
    @interface ThreadSafe {}


    public static final char EMPTY = '.';
    public static final char PLAYER_X = 'X';
    public static final char PLAYER_O = 'O';

    public enum Status {
        OK,
        STALE_REVISION,
        FINISHED,
        WRONG_TURN,
        OCCUPIED
    }

    /**
     * Detached result of a makeMove call. Immutable.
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

        /** Returns 'X', 'O', or '.' when there is no winner. */
        public char getWinner() {
            return winner;
        }
    }

    /**
     * Deep-copied, immutable view of the game state captured in one observation.
     */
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

        Snapshot(int size, char[][] board, char currentPlayer, int moveCount,
                 char winner, boolean draw, long revision, long generation) {
            this.size = size;
            this.board = copyBoard(board);
            this.currentPlayer = currentPlayer;
            this.moveCount = moveCount;
            this.winner = winner;
            this.draw = draw;
            this.revision = revision;
            this.generation = generation;
            String v = size + "." + moveCount + "." + ((int) currentPlayer);
            if (winner == PLAYER_X) {
                v += ".WIN_X";
            } else if (winner == PLAYER_O) {
                v += ".WIN_O";
            } else if (draw) {
                v += ".DRAW";
            }
            this.version = v;
        }

        public int getSize() {
            return size;
        }

        /** Returns a fresh deep copy of the board. */
        public char[][] getBoard() {
            return copyBoard(board);
        }

        public char getCurrentPlayer() {
            return currentPlayer;
        }

        public int getMoveCount() {
            return moveCount;
        }

        /** Returns 'X', 'O', or '.' when there is no winner. */
        public char getWinner() {
            return winner;
        }

        public boolean isDraw() {
            return draw;
        }

        public boolean isFinished() {
            return winner != EMPTY || draw;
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

        private static char[][] copyBoard(char[][] src) {
            char[][] copy = new char[src.length][];
            for (int i = 0; i < src.length; i++) {
                copy[i] = new char[src[i].length];
                System.arraycopy(src[i], 0, copy[i], 0, src[i].length);
            }
            return copy;
        }
    }

    // Single monitor guarding the one shared game state. Operations never block
    // waiting for conditions: they complete immediately and report failures via
    // status codes, so no wait/notify is required.
    private final Object lock = new Object();

    private final int size;
    private final char[][] board;
    private char currentPlayer = PLAYER_X;
    private int moveCount;
    private char winner = EMPTY;
    private boolean draw;
    private long generation;
    private long revision;

    public GomokuVersionState(int size) {
        if (size < 5) {
            throw new IllegalArgumentException("board size must be >= 5");
        }
        this.size = size;
        this.board = new char[size][size];
        for (int i = 0; i < size; i++) {
            for (int j = 0; j < size; j++) {
                board[i][j] = EMPTY;
            }
        }
    }

    /**
     * Attempts to place a stone. Checks, in order: revision, terminal state,
     * turn, and cell occupancy. Failed moves do not consume revisions.
     */
    public MoveResult makeMove(char player, int row, int column, long expectedRevision) {
        if (player != PLAYER_X && player != PLAYER_O) {
            throw new IllegalArgumentException("invalid player: " + player);
        }
        if (row < 0 || row >= size || column < 0 || column >= size) {
            throw new IllegalArgumentException("coordinates out of bounds");
        }
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("negative revision");
        }

        synchronized (lock) {
            if (expectedRevision != revision) {
                return new MoveResult(Status.STALE_REVISION, revision, generation, winner);
            }
            if (winner != EMPTY || draw) {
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

            if (isWinningMove(row, column, player)) {
                winner = player;
            } else if (moveCount == size * size) {
                draw = true;
            } else {
                currentPlayer = (player == PLAYER_X) ? PLAYER_O : PLAYER_X;
            }
            revision++;

            return new MoveResult(Status.OK, revision, generation, winner);
        }
    }

    /**
     * Clears the board and restores the starting state. Advances generation and
     * revision once. Returns a deep snapshot of the new state.
     */
    public Snapshot reset() {
        synchronized (lock) {
            if (generation == Long.MAX_VALUE || revision == Long.MAX_VALUE) {
                throw new IllegalStateException("generation/revision overflow");
            }
            for (int i = 0; i < size; i++) {
                for (int j = 0; j < size; j++) {
                    board[i][j] = EMPTY;
                }
            }
            currentPlayer = PLAYER_X;
            moveCount = 0;
            winner = EMPTY;
            draw = false;
            generation++;
            revision++;
            return buildSnapshotLocked();
        }
    }

    /**
     * Returns a deep-copied snapshot of board and all metadata, taken atomically.
     */
    public Snapshot snapshot() {
        synchronized (lock) {
            return buildSnapshotLocked();
        }
    }

    // Must be called while holding lock.
    private Snapshot buildSnapshotLocked() {
        return new Snapshot(size, board, currentPlayer, moveCount, winner, draw,
                revision, generation);
    }

    // Must be called while holding lock, after the stone has been placed.
    private boolean isWinningMove(int row, int column, char player) {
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

    private int countDirection(int row, int column, int dr, int dc, char player) {
        int n = 0;
        int r = row + dr;
        int c = column + dc;
        while (r >= 0 && r < size && c >= 0 && c < size && board[r][c] == player) {
            n++;
            r += dr;
            c += dc;
        }
        return n;
    }
}

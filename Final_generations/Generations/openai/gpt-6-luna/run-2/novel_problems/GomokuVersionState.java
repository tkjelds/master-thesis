@GomokuVersionState.ThreadSafe
public final class GomokuVersionState {
    @interface ThreadSafe {}

    public enum MoveStatus {
        SUCCESS,
        STALE_REVISION,
        FINISHED,
        WRONG_TURN,
        OCCUPIED;

        public static final MoveStatus MOVED = SUCCESS;
    }

    public static final class MoveResult {
        public final MoveStatus status;
        public final long revision;
        public final long generation;
        public final char winner;
        public final boolean draw;

        private MoveResult(MoveStatus status, long revision, long generation,
                           char winner, boolean draw) {
            this.status = status;
            this.revision = revision;
            this.generation = generation;
            this.winner = winner;
            this.draw = draw;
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

        public char getWinner() {
            return winner;
        }

        public boolean isDraw() {
            return draw;
        }
    }

    public static final class Snapshot {
        public final char[][] board;
        public final char currentPlayer;
        public final long moveCount;
        public final char winner;
        public final boolean draw;
        public final long generation;
        public final long revision;
        public final String version;
        public final int size;

        private Snapshot(char[][] sourceBoard, char currentPlayer, long moveCount,
                         char winner, boolean draw, long generation, long revision,
                         String version, int size) {
            this.board = copyBoard(sourceBoard);
            this.currentPlayer = currentPlayer;
            this.moveCount = moveCount;
            this.winner = winner;
            this.draw = draw;
            this.generation = generation;
            this.revision = revision;
            this.version = version;
            this.size = size;
        }

        public char[][] getBoard() {
            return copyBoard(board);
        }

        public char getCurrentPlayer() {
            return currentPlayer;
        }

        public long getMoveCount() {
            return moveCount;
        }

        public char getWinner() {
            return winner;
        }

        public boolean isDraw() {
            return draw;
        }

        public boolean isTerminal() {
            return winner != '.' || draw;
        }

        public long getGeneration() {
            return generation;
        }

        public long getRevision() {
            return revision;
        }

        public String getVersion() {
            return version;
        }

        public int getSize() {
            return size;
        }
    }

    private final int size;
    private char[][] board;
    private char currentPlayer;
    private long moveCount;
    private char winner;
    private boolean draw;
    private long generation;
    private long revision;
    private String version;

    public GomokuVersionState(int size) {
        if (size < 5) {
            throw new IllegalArgumentException("Board size must be at least 5");
        }

        this.size = size;
        this.board = newEmptyBoard(size);
        this.currentPlayer = 'X';
        this.moveCount = 0L;
        this.winner = '.';
        this.draw = false;
        this.generation = 0L;
        this.revision = 0L;
        this.version = makeVersion();
    }

    public MoveResult makeMove(char player, int row, int column, long expectedRevision) {
        if (player != 'X' && player != 'O') {
            throw new IllegalArgumentException("Player must be X or O");
        }
        if (row < 0 || row >= size || column < 0 || column >= size) {
            throw new IllegalArgumentException("Move is outside the board");
        }
        if (expectedRevision < 0L) {
            throw new IllegalArgumentException("Revision cannot be negative");
        }

        synchronized (this) {
            if (expectedRevision != revision) {
                return result(MoveStatus.STALE_REVISION);
            }
            if (winner != '.' || draw) {
                return result(MoveStatus.FINISHED);
            }
            if (player != currentPlayer) {
                return result(MoveStatus.WRONG_TURN);
            }
            if (board[row][column] != '.') {
                return result(MoveStatus.OCCUPIED);
            }
            if (revision == Long.MAX_VALUE) {
                throw new ArithmeticException("Revision overflow");
            }

            boolean wins = makesFive(board, row, column, player);
            long nextMoveCount = moveCount + 1L;
            boolean becomesDraw = !wins
                    && nextMoveCount == (long) size * (long) size;

            board[row][column] = player;
            moveCount = nextMoveCount;
            revision++;

            if (wins) {
                winner = player;
            } else if (becomesDraw) {
                draw = true;
            } else {
                currentPlayer = player == 'X' ? 'O' : 'X';
            }

            version = makeVersion();
            return result(MoveStatus.SUCCESS);
        }
    }

    public Snapshot reset() {
        synchronized (this) {
            if (generation == Long.MAX_VALUE) {
                throw new ArithmeticException("Generation overflow");
            }
            if (revision == Long.MAX_VALUE) {
                throw new ArithmeticException("Revision overflow");
            }

            char[][] emptyBoard = newEmptyBoard(size);
            board = emptyBoard;
            currentPlayer = 'X';
            moveCount = 0L;
            winner = '.';
            draw = false;
            generation++;
            revision++;
            version = makeVersion();

            return snapshotLocked();
        }
    }

    public Snapshot snapshot() {
        synchronized (this) {
            return snapshotLocked();
        }
    }

    public int getSize() {
        return size;
    }

    private MoveResult result(MoveStatus status) {
        return new MoveResult(status, revision, generation, winner, draw);
    }

    private Snapshot snapshotLocked() {
        return new Snapshot(board, currentPlayer, moveCount, winner, draw,
                generation, revision, version, size);
    }

    private String makeVersion() {
        String value = size + "." + moveCount + "." + (int) currentPlayer;
        if (winner == 'X') {
            value += ".WIN_X";
        } else if (winner == 'O') {
            value += ".WIN_O";
        } else if (draw) {
            value += ".DRAW";
        }
        return value;
    }

    private static boolean makesFive(char[][] board, int row, int column, char player) {
        return lineLength(board, row, column, player, 0, 1) >= 5L
                || lineLength(board, row, column, player, 1, 0) >= 5L
                || lineLength(board, row, column, player, 1, 1) >= 5L
                || lineLength(board, row, column, player, 1, -1) >= 5L;
    }

    private static long lineLength(char[][] board, int row, int column, char player,
                                   int rowStep, int columnStep) {
        long length = 1L;
        length += countDirection(board, row, column, player, rowStep, columnStep);
        length += countDirection(board, row, column, player, -rowStep, -columnStep);
        return length;
    }

    private static long countDirection(char[][] board, int row, int column, char player,
                                       int rowStep, int columnStep) {
        long count = 0L;
        int r = row + rowStep;
        int c = column + columnStep;

        while (r >= 0 && r < board.length && c >= 0 && c < board.length
                && board[r][c] == player) {
            count++;
            r += rowStep;
            c += columnStep;
        }
        return count;
    }

    private static char[][] newEmptyBoard(int size) {
        char[][] result = new char[size][size];
        for (int row = 0; row < size; row++) {
            for (int column = 0; column < size; column++) {
                result[row][column] = '.';
            }
        }
        return result;
    }

    private static char[][] copyBoard(char[][] source) {
        char[][] copy = new char[source.length][];
        for (int row = 0; row < source.length; row++) {
            copy[row] = new char[source[row].length];
            for (int column = 0; column < source[row].length; column++) {
                copy[row][column] = source[row][column];
            }
        }
        return copy;
    }
}

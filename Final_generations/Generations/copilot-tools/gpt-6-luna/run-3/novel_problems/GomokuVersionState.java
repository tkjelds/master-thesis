@GomokuVersionState.ThreadSafe
public final class GomokuVersionState {
    @interface ThreadSafe {}

    public enum MoveStatus {
        SUCCESS,
        STALE_REVISION,
        FINISHED,
        WRONG_TURN,
        OCCUPIED
    }

    public static final class MoveResult {
        public final MoveStatus status;
        public final long revision;
        public final long generation;
        public final char winner;

        private MoveResult(MoveStatus status, long revision, long generation, char winner) {
            this.status = status;
            this.revision = revision;
            this.generation = generation;
            this.winner = winner;
        }

        public MoveStatus status() {
            return status;
        }

        public long revision() {
            return revision;
        }

        public long generation() {
            return generation;
        }

        public char winner() {
            return winner;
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

        private Snapshot(char[][] board, char currentPlayer, long moveCount, char winner,
                         boolean draw, long generation, long revision, String version) {
            this.board = copyBoard(board);
            this.currentPlayer = currentPlayer;
            this.moveCount = moveCount;
            this.winner = winner;
            this.draw = draw;
            this.generation = generation;
            this.revision = revision;
            this.version = version;
        }

        public char[][] board() {
            return copyBoard(board);
        }

        public char currentPlayer() {
            return currentPlayer;
        }

        public long moveCount() {
            return moveCount;
        }

        public char winner() {
            return winner;
        }

        public boolean isDraw() {
            return draw;
        }

        public long generation() {
            return generation;
        }

        public long revision() {
            return revision;
        }

        public String version() {
            return version;
        }
    }

    private final Object lock = new Object();
    private final int size;
    private final char[][] board;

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
        this.board = new char[size][size];
        for (int row = 0; row < size; row++) {
            for (int column = 0; column < size; column++) {
                board[row][column] = '.';
            }
        }

        currentPlayer = 'X';
        version = makeVersion();
    }

    public MoveResult makeMove(char player, int row, int column, long expectedRevision) {
        if (player != 'X' && player != 'O') {
            throw new IllegalArgumentException("Player must be X or O");
        }
        if (row < 0 || row >= size || column < 0 || column >= size) {
            throw new IllegalArgumentException("Move is outside the board");
        }
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("Revision cannot be negative");
        }

        synchronized (lock) {
            if (expectedRevision != revision) {
                return result(MoveStatus.STALE_REVISION);
            }
            if (winner != '\0' || draw) {
                return result(MoveStatus.FINISHED);
            }
            if (player != currentPlayer) {
                return result(MoveStatus.WRONG_TURN);
            }
            if (board[row][column] != '.') {
                return result(MoveStatus.OCCUPIED);
            }
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("Revision overflow");
            }

            board[row][column] = player;
            moveCount++;
            revision++;

            if (hasFive(row, column, player)) {
                winner = player;
            } else if (moveCount == (long) size * size) {
                draw = true;
            } else {
                currentPlayer = player == 'X' ? 'O' : 'X';
            }

            version = makeVersion();
            return result(MoveStatus.SUCCESS);
        }
    }

    public Snapshot reset() {
        synchronized (lock) {
            if (generation == Long.MAX_VALUE || revision == Long.MAX_VALUE) {
                throw new IllegalStateException("Generation or revision overflow");
            }

            for (int row = 0; row < size; row++) {
                for (int column = 0; column < size; column++) {
                    board[row][column] = '.';
                }
            }

            currentPlayer = 'X';
            moveCount = 0;
            winner = '\0';
            draw = false;
            generation++;
            revision++;
            version = makeVersion();

            return snapshotLocked();
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            return snapshotLocked();
        }
    }

    private MoveResult result(MoveStatus status) {
        return new MoveResult(status, revision, generation, winner);
    }

    private Snapshot snapshotLocked() {
        return new Snapshot(board, currentPlayer, moveCount, winner, draw,
                            generation, revision, version);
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

    private boolean hasFive(int row, int column, char player) {
        return countInDirection(row, column, player, 0, 1) >= 5
                || countInDirection(row, column, player, 1, 0) >= 5
                || countInDirection(row, column, player, 1, 1) >= 5
                || countInDirection(row, column, player, 1, -1) >= 5;
    }

    private int countInDirection(int row, int column, char player, int rowStep, int columnStep) {
        int count = 1;
        count = countAlong(row, column, player, rowStep, columnStep, count);
        return countAlong(row, column, player, -rowStep, -columnStep, count);
    }

    private int countAlong(int row, int column, char player, int rowStep, int columnStep, int count) {
        int nextRow = row + rowStep;
        int nextColumn = column + columnStep;

        while (count < 5
                && nextRow >= 0 && nextRow < size
                && nextColumn >= 0 && nextColumn < size
                && board[nextRow][nextColumn] == player) {
            count++;
            nextRow += rowStep;
            nextColumn += columnStep;
        }

        return count;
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

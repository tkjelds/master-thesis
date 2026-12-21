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

        private MoveResult(MoveStatus status, State state) {
            this.status = status;
            this.revision = state.revision;
            this.generation = state.generation;
            this.winner = state.winner;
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
    }

    public static final class Snapshot {
        public final int size;
        public final char currentPlayer;
        public final long moveCount;
        public final char winner;
        public final boolean draw;
        public final long generation;
        public final long revision;
        public final String version;

        private final char[][] board;

        private Snapshot(State state, int size) {
            this.size = size;
            this.board = copyBoard(state.board);
            this.currentPlayer = state.currentPlayer;
            this.moveCount = state.moveCount;
            this.winner = state.winner;
            this.draw = state.draw;
            this.generation = state.generation;
            this.revision = state.revision;
            this.version = state.version;
        }

        public char[][] getBoard() {
            return copyBoard(board);
        }

        public int getSize() {
            return size;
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

        public boolean isFinished() {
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
    }

    private static final class State {
        final char[][] board;
        final char currentPlayer;
        final long moveCount;
        final char winner;
        final boolean draw;
        final long generation;
        final long revision;
        final String version;

        State(char[][] board, char currentPlayer, long moveCount,
              char winner, boolean draw, long generation, long revision) {
            this.board = board;
            this.currentPlayer = currentPlayer;
            this.moveCount = moveCount;
            this.winner = winner;
            this.draw = draw;
            this.generation = generation;
            this.revision = revision;

            String value = board.length + "." + moveCount + "." + (int) currentPlayer;
            if (winner == 'X') {
                value += ".WIN_X";
            } else if (winner == 'O') {
                value += ".WIN_O";
            } else if (draw) {
                value += ".DRAW";
            }
            this.version = value;
        }
    }

    private final int size;
    private final Object writeLock = new Object();
    private volatile State state;

    public GomokuVersionState(int size) {
        if (size < 5) {
            throw new IllegalArgumentException("Board size must be at least 5");
        }
        this.size = size;
        this.state = new State(emptyBoard(size), 'X', 0L, '.', false, 0L, 0L);
    }

    public MoveResult makeMove(char player, int row, int column, long expectedRevision) {
        if (player != 'X' && player != 'O') {
            throw new IllegalArgumentException("Invalid player");
        }
        if (row < 0 || row >= size || column < 0 || column >= size) {
            throw new IllegalArgumentException("Coordinates out of bounds");
        }
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("Negative revision");
        }

        State observed = state;
        MoveStatus failure = failureStatus(observed, player, row, column, expectedRevision);
        if (failure != null) {
            return new MoveResult(failure, observed);
        }

        synchronized (writeLock) {
            State current = state;
            failure = failureStatus(current, player, row, column, expectedRevision);
            if (failure != null) {
                return new MoveResult(failure, current);
            }
            if (current.revision == 9223372036854775807L) {
                throw new ArithmeticException("Revision overflow");
            }

            // Published rows are never modified. Copy the outer array and
            // the one row changed by this move.
            char[][] board = new char[size][];
            for (int i = 0; i < size; i++) {
                board[i] = current.board[i];
            }
            char[] changedRow = new char[size];
            for (int i = 0; i < size; i++) {
                changedRow[i] = current.board[row][i];
            }
            board[row] = changedRow;
            board[row][column] = player;

            long count = current.moveCount + 1L;
            char winner = hasFive(board, row, column, player) ? player : '.';
            boolean draw = winner == '.' && count == (long) size * size;
            char nextPlayer = current.currentPlayer;
            if (winner == '.' && !draw) {
                nextPlayer = player == 'X' ? 'O' : 'X';
            }

            State next = new State(board, nextPlayer, count, winner, draw,
                    current.generation, current.revision + 1L);
            MoveResult result = new MoveResult(MoveStatus.SUCCESS, next);
            state = next;
            return result;
        }
    }

    public Snapshot reset() {
        State next;
        synchronized (writeLock) {
            State current = state;
            if (current.revision == 9223372036854775807L) {
                throw new ArithmeticException("Revision overflow");
            }
            if (current.generation == 9223372036854775807L) {
                throw new ArithmeticException("Generation overflow");
            }

            next = new State(emptyBoard(size), 'X', 0L, '.', false,
                    current.generation + 1L, current.revision + 1L);
            state = next;
        }
        return new Snapshot(next, size);
    }

    public Snapshot snapshot() {
        State observed = state;
        return new Snapshot(observed, size);
    }

    private static MoveStatus failureStatus(State state, char player, int row,
                                            int column, long expectedRevision) {
        if (state.revision != expectedRevision) {
            return MoveStatus.STALE_REVISION;
        }
        if (state.winner != '.' || state.draw) {
            return MoveStatus.FINISHED;
        }
        if (state.currentPlayer != player) {
            return MoveStatus.WRONG_TURN;
        }
        if (state.board[row][column] != '.') {
            return MoveStatus.OCCUPIED;
        }
        return null;
    }

    private static char[][] emptyBoard(int size) {
        char[][] board = new char[size][size];
        for (int row = 0; row < size; row++) {
            for (int column = 0; column < size; column++) {
                board[row][column] = '.';
            }
        }
        return board;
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

    private static boolean hasFive(char[][] board, int row, int column, char player) {
        return lineHasFive(board, row, column, player, 0, 1)
                || lineHasFive(board, row, column, player, 1, 0)
                || lineHasFive(board, row, column, player, 1, 1)
                || lineHasFive(board, row, column, player, 1, -1);
    }

    private static boolean lineHasFive(char[][] board, int row, int column,
                                       char player, int rowStep, int columnStep) {
        int count = 1;
        count += countDirection(board, row, column, player, rowStep, columnStep);
        if (count >= 5) {
            return true;
        }
        count += countDirection(board, row, column, player, -rowStep, -columnStep);
        return count >= 5;
    }

    private static int countDirection(char[][] board, int row, int column,
                                      char player, int rowStep, int columnStep) {
        int count = 0;
        int r = row;
        int c = column;
        while (count < 4) {
            r += rowStep;
            c += columnStep;
            if (r < 0 || r >= board.length || c < 0 || c >= board.length
                    || board[r][c] != player) {
                break;
            }
            count++;
        }
        return count;
    }
}

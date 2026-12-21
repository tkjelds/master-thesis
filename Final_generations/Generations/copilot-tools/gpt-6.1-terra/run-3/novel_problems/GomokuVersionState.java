@GomokuVersionState.ThreadSafe
public final class GomokuVersionState {
    @interface ThreadSafe {}

    public enum MoveStatus {
        SUCCESS, STALE_REVISION, FINISHED, WRONG_TURN, OCCUPIED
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
    }

    public static final class Snapshot {
        public final char[][] board;
        public final int size;
        public final char currentPlayer;
        public final char winner;
        public final boolean draw;
        public final long moveCount;
        public final long generation;
        public final long revision;
        public final String version;

        private Snapshot(State state) {
            this.size = state.board.length;
            this.board = copyBoard(state.board);
            this.currentPlayer = state.currentPlayer;
            this.winner = state.winner;
            this.draw = state.draw;
            this.moveCount = state.moveCount;
            this.generation = state.generation;
            this.revision = state.revision;
            this.version = state.version;
        }
    }

    private static final class State {
        final char[][] board;
        final char currentPlayer;
        final char winner;
        final boolean draw;
        final long moveCount;
        final long generation;
        final long revision;
        final String version;

        State(char[][] board, char currentPlayer, char winner, boolean draw,
              long moveCount, long generation, long revision) {
            this.board = board;
            this.currentPlayer = currentPlayer;
            this.winner = winner;
            this.draw = draw;
            this.moveCount = moveCount;
            this.generation = generation;
            this.revision = revision;

            String value = board.length + "." + moveCount + "." + (int) currentPlayer;
            if (winner != '.') {
                value += ".WIN_" + winner;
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
        this.state = new State(emptyBoard(size), 'X', '.', false, 0, 0, 0);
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
        if (observed.revision != expectedRevision) {
            return new MoveResult(MoveStatus.STALE_REVISION, observed);
        }
        if (observed.winner != '.' || observed.draw) {
            return new MoveResult(MoveStatus.FINISHED, observed);
        }
        if (observed.currentPlayer != player) {
            return new MoveResult(MoveStatus.WRONG_TURN, observed);
        }
        if (observed.board[row][column] != '.') {
            return new MoveResult(MoveStatus.OCCUPIED, observed);
        }
        if (observed.revision == Long.MAX_VALUE) {
            throw new IllegalStateException("Revision overflow");
        }

        char[][] board = observed.board.clone();
        board[row] = observed.board[row].clone();
        board[row][column] = player;

        long moveCount = observed.moveCount + 1;
        boolean won = hasFive(board, row, column, player);
        boolean draw = !won && moveCount == (long) size * size;
        char nextPlayer = won || draw ? player : (player == 'X' ? 'O' : 'X');
        State next = new State(board, nextPlayer, won ? player : '.', draw,
                moveCount, observed.generation, observed.revision + 1);
        MoveResult success = new MoveResult(MoveStatus.SUCCESS, next);

        synchronized (writeLock) {
            if (state != observed) {
                return new MoveResult(MoveStatus.STALE_REVISION, state);
            }
            state = next;
            return success;
        }
    }

    public Snapshot reset() {
        State observed = state;
        checkResetOverflow(observed);
        char[][] board = emptyBoard(size);
        State next;

        synchronized (writeLock) {
            State current = state;
            checkResetOverflow(current);
            next = new State(board, 'X', '.', false, 0,
                    current.generation + 1, current.revision + 1);
            state = next;
        }
        return new Snapshot(next);
    }

    public Snapshot snapshot() {
        return new Snapshot(state);
    }

    private static void checkResetOverflow(State state) {
        if (state.revision == Long.MAX_VALUE || state.generation == Long.MAX_VALUE) {
            throw new IllegalStateException("Version overflow");
        }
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

    private static char[][] copyBoard(char[][] board) {
        char[][] copy = board.clone();
        for (int row = 0; row < board.length; row++) {
            copy[row] = board[row].clone();
        }
        return copy;
    }

    private static boolean hasFive(char[][] board, int row, int column, char player) {
        return lineLength(board, row, column, player, 0, 1) >= 5
                || lineLength(board, row, column, player, 1, 0) >= 5
                || lineLength(board, row, column, player, 1, 1) >= 5
                || lineLength(board, row, column, player, 1, -1) >= 5;
    }

    private static int lineLength(char[][] board, int row, int column, char player,
                                  int rowStep, int columnStep) {
        return 1
                + countDirection(board, row, column, player, rowStep, columnStep)
                + countDirection(board, row, column, player, -rowStep, -columnStep);
    }

    private static int countDirection(char[][] board, int row, int column, char player,
                                      int rowStep, int columnStep) {
        int count = 0;
        row += rowStep;
        column += columnStep;
        while (row >= 0 && row < board.length
                && column >= 0 && column < board.length
                && board[row][column] == player && count < 4) {
            count++;
            row += rowStep;
            column += columnStep;
        }
        return count;
    }
}

@GomokuVersionState.ThreadSafe
public final class GomokuVersionState {
    @interface ThreadSafe {}

    public enum Status {
        SUCCESS,
        STALE_REVISION,
        FINISHED,
        WRONG_TURN,
        OCCUPIED
    }

    public static final class MoveResult {
        public final Status status;
        public final long revision;
        public final long generation;
        public final char winner;

        private MoveResult(Status status, State state) {
            this.status = status;
            this.revision = state.revision;
            this.generation = state.generation;
            this.winner = state.winner;
        }
    }

    public static final class Snapshot {
        public final int size;
        public final char[][] board;
        public final char currentPlayer;
        public final long moveCount;
        public final char winner;
        public final boolean draw;
        public final long generation;
        public final long revision;
        public final String version;

        private Snapshot(int size, State state) {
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
        this.state = new State(emptyBoard(size), 'X', 0, '.', false, 0, 0);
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

        synchronized (writeLock) {
            State old = state;
            if (expectedRevision != old.revision) {
                return new MoveResult(Status.STALE_REVISION, old);
            }
            if (old.winner != '.' || old.draw) {
                return new MoveResult(Status.FINISHED, old);
            }
            if (player != old.currentPlayer) {
                return new MoveResult(Status.WRONG_TURN, old);
            }
            if (old.board[row][column] != '.') {
                return new MoveResult(Status.OCCUPIED, old);
            }
            if (old.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("Revision overflow");
            }

            char[][] board = old.board.clone();
            board[row] = old.board[row].clone();
            board[row][column] = player;

            long moveCount = old.moveCount + 1;
            char winner = isWinningMove(board, row, column, player) ? player : '.';
            boolean draw = winner == '.' && moveCount == (long) size * size;
            char nextPlayer = winner != '.' || draw
                    ? player : (player == 'X' ? 'O' : 'X');

            State next = new State(board, nextPlayer, moveCount, winner, draw,
                    old.generation, old.revision + 1);
            MoveResult result = new MoveResult(Status.SUCCESS, next);
            state = next;
            return result;
        }
    }

    public Snapshot reset() {
        synchronized (writeLock) {
            State old = state;
            if (old.revision == Long.MAX_VALUE || old.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("Revision or generation overflow");
            }

            State next = new State(emptyBoard(size), 'X', 0, '.', false,
                    old.generation + 1, old.revision + 1);
            Snapshot result = new Snapshot(size, next);
            state = next;
            return result;
        }
    }

    public Snapshot snapshot() {
        State observed = state;
        return new Snapshot(size, observed);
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
            copy[row] = source[row].clone();
        }
        return copy;
    }

    private static boolean isWinningMove(char[][] board, int row, int column, char player) {
        return lineLength(board, row, column, player, 0, 1) >= 5
                || lineLength(board, row, column, player, 1, 0) >= 5
                || lineLength(board, row, column, player, 1, 1) >= 5
                || lineLength(board, row, column, player, 1, -1) >= 5;
    }

    private static int lineLength(char[][] board, int row, int column,
                                  char player, int rowStep, int columnStep) {
        return 1 + countDirection(board, row, column, player, rowStep, columnStep)
                + countDirection(board, row, column, player, -rowStep, -columnStep);
    }

    private static int countDirection(char[][] board, int row, int column,
                                      char player, int rowStep, int columnStep) {
        int count = 0;
        int r = row + rowStep;
        int c = column + columnStep;
        while (r >= 0 && r < board.length && c >= 0 && c < board.length
                && board[r][c] == player) {
            count++;
            if (count == 4) {
                break;
            }
            r += rowStep;
            c += columnStep;
        }
        return count;
    }
}

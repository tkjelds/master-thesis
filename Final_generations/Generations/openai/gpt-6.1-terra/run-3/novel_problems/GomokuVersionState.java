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
        public final char currentPlayer;
        public final char winner;
        public final boolean draw;
        public final boolean finished;
        public final long moveCount;
        public final long generation;
        public final long revision;
        public final String version;

        private final char[][] board;

        private Snapshot(State state) {
            this.size = state.board.length;
            this.currentPlayer = state.currentPlayer;
            this.winner = state.winner;
            this.draw = state.draw;
            this.finished = state.winner != '.' || state.draw;
            this.moveCount = state.moveCount;
            this.generation = state.generation;
            this.revision = state.revision;
            this.version = state.version;
            this.board = copyBoard(state.board);
        }

        public char[][] getBoard() {
            return copyBoard(board);
        }

        public char getCell(int row, int column) {
            if (row < 0 || row >= size || column < 0 || column >= size) {
                throw new IllegalArgumentException("Coordinates out of bounds");
            }
            return board[row][column];
        }
    }

    private static final class State {
        private final char[][] board;
        private final char currentPlayer;
        private final char winner;
        private final boolean draw;
        private final long moveCount;
        private final long generation;
        private final long revision;
        private final String version;

        private State(char[][] board, char currentPlayer, char winner,
                      boolean draw, long moveCount, long generation,
                      long revision) {
            this.board = board;
            this.currentPlayer = currentPlayer;
            this.winner = winner;
            this.draw = draw;
            this.moveCount = moveCount;
            this.generation = generation;
            this.revision = revision;

            String display = board.length + "." + moveCount + "." + (int) currentPlayer;
            if (winner == 'X') {
                display += ".WIN_X";
            } else if (winner == 'O') {
                display += ".WIN_O";
            } else if (draw) {
                display += ".DRAW";
            }
            this.version = display;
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
        this.state = new State(emptyBoard(size), 'X', '.', false, 0L, 0L, 0L);
    }

    public MoveResult makeMove(char player, int row, int column,
                               long expectedRevision) {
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
        Status failure = failureStatus(observed, player, row, column, expectedRevision);
        if (failure != null) {
            return new MoveResult(failure, observed);
        }

        synchronized (writeLock) {
            State current = state;
            failure = failureStatus(current, player, row, column, expectedRevision);
            if (failure != null) {
                return new MoveResult(failure, current);
            }
            if (current.revision == 0x7fffffffffffffffL) {
                throw new ArithmeticException("Revision overflow");
            }

            char[][] nextBoard = current.board.clone();
            nextBoard[row] = current.board[row].clone();
            nextBoard[row][column] = player;

            long nextCount = current.moveCount + 1;
            boolean won = hasFive(nextBoard, row, column, player);
            char nextWinner = won ? player : '.';
            boolean draw = !won && nextCount == (long) size * size;
            char nextPlayer = (won || draw) ? player : (player == 'X' ? 'O' : 'X');

            State next = new State(nextBoard, nextPlayer, nextWinner, draw,
                                   nextCount, current.generation,
                                   current.revision + 1);
            MoveResult result = new MoveResult(Status.SUCCESS, next);
            state = next;
            return result;
        }
    }

    public Snapshot reset() {
        synchronized (writeLock) {
            State current = state;
            if (current.revision == 0x7fffffffffffffffL
                    || current.generation == 0x7fffffffffffffffL) {
                throw new ArithmeticException("Revision or generation overflow");
            }

            State next = new State(emptyBoard(size), 'X', '.', false, 0L,
                                   current.generation + 1, current.revision + 1);
            Snapshot result = new Snapshot(next);
            state = next;
            return result;
        }
    }

    public Snapshot snapshot() {
        return new Snapshot(state);
    }

    private static Status failureStatus(State state, char player, int row,
                                        int column, long expectedRevision) {
        if (state.revision != expectedRevision) {
            return Status.STALE_REVISION;
        }
        if (state.winner != '.' || state.draw) {
            return Status.FINISHED;
        }
        if (state.currentPlayer != player) {
            return Status.WRONG_TURN;
        }
        if (state.board[row][column] != '.') {
            return Status.OCCUPIED;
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

    private static char[][] copyBoard(char[][] board) {
        char[][] copy = new char[board.length][];
        for (int row = 0; row < board.length; row++) {
            copy[row] = board[row].clone();
        }
        return copy;
    }

    private static boolean hasFive(char[][] board, int row, int column, char player) {
        return countLine(board, row, column, player, 0, 1) >= 5
            || countLine(board, row, column, player, 1, 0) >= 5
            || countLine(board, row, column, player, 1, 1) >= 5
            || countLine(board, row, column, player, 1, -1) >= 5;
    }

    private static int countLine(char[][] board, int row, int column,
                                 char player, int rowStep, int columnStep) {
        int count = 1;
        count += countDirection(board, row, column, player, rowStep, columnStep);
        count += countDirection(board, row, column, player, -rowStep, -columnStep);
        return count;
    }

    private static int countDirection(char[][] board, int row, int column,
                                      char player, int rowStep, int columnStep) {
        int count = 0;
        int r = row + rowStep;
        int c = column + columnStep;
        while (r >= 0 && r < board.length && c >= 0 && c < board.length
                && board[r][c] == player && count < 4) {
            count++;
            r += rowStep;
            c += columnStep;
        }
        return count;
    }
}

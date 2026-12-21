@GomokuVersionState.ThreadSafe
public class GomokuVersionState {
    @interface ThreadSafe {}

    public enum Status {
        SUCCESS, STALE_REVISION, FINISHED, WRONG_TURN, OCCUPIED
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

        private Snapshot(State state) {
            this.size = state.size;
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

    private static final long MAX_COUNTER = 0x7fffffffffffffffL;

    private static final class State {
        final int size;
        final char[][] board;
        final char currentPlayer;
        final long moveCount;
        final char winner;
        final boolean draw;
        final long generation;
        final long revision;
        final String version;

        State(int size, char[][] board, char currentPlayer, long moveCount,
              char winner, boolean draw, long generation, long revision) {
            this.size = size;
            this.board = board;
            this.currentPlayer = currentPlayer;
            this.moveCount = moveCount;
            this.winner = winner;
            this.draw = draw;
            this.generation = generation;
            this.revision = revision;

            String display = size + "." + moveCount + "." + (int) currentPlayer;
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
    private final Object commitLock = new Object();
    private volatile State state;

    public GomokuVersionState(int size) {
        if (size < 5) {
            throw new IllegalArgumentException("Board size must be at least 5");
        }
        this.size = size;
        this.state = new State(size, emptyBoard(size), 'X', 0, '.', false, 0, 0);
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

        for (;;) {
            State observed = state;
            if (expectedRevision != observed.revision) {
                return new MoveResult(Status.STALE_REVISION, observed);
            }
            if (observed.winner != '.' || observed.draw) {
                return new MoveResult(Status.FINISHED, observed);
            }
            if (player != observed.currentPlayer) {
                return new MoveResult(Status.WRONG_TURN, observed);
            }
            if (observed.board[row][column] != '.') {
                return new MoveResult(Status.OCCUPIED, observed);
            }
            if (observed.revision == MAX_COUNTER) {
                throw new ArithmeticException("Revision overflow");
            }

            char[][] board = observed.board.clone();
            board[row] = board[row].clone();
            board[row][column] = player;

            long count = observed.moveCount + 1;
            char winner = hasFive(board, row, column, player) ? player : '.';
            boolean draw = winner == '.' && count == (long) size * size;
            char nextPlayer = winner != '.' || draw
                    ? player : (player == 'X' ? 'O' : 'X');
            State next = new State(size, board, nextPlayer, count, winner, draw,
                    observed.generation, observed.revision + 1);
            MoveResult result = new MoveResult(Status.SUCCESS, next);

            synchronized (commitLock) {
                if (state == observed) {
                    state = next;
                    return result;
                }
            }
        }
    }

    public Snapshot reset() {
        for (;;) {
            State observed = state;
            if (observed.revision == MAX_COUNTER) {
                throw new ArithmeticException("Revision overflow");
            }
            if (observed.generation == MAX_COUNTER) {
                throw new ArithmeticException("Generation overflow");
            }

            State next = new State(size, emptyBoard(size), 'X', 0, '.', false,
                    observed.generation + 1, observed.revision + 1);
            Snapshot result = new Snapshot(next);

            synchronized (commitLock) {
                if (state == observed) {
                    state = next;
                    return result;
                }
            }
        }
    }

    public Snapshot snapshot() {
        return new Snapshot(state);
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
        for (int row = 0; row < copy.length; row++) {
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

    private static int lineLength(char[][] board, int row, int column,
                                  char player, int rowStep, int columnStep) {
        return 1 + countDirection(board, row, column, player, rowStep, columnStep)
                + countDirection(board, row, column, player, -rowStep, -columnStep);
    }

    private static int countDirection(char[][] board, int row, int column,
                                      char player, int rowStep, int columnStep) {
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

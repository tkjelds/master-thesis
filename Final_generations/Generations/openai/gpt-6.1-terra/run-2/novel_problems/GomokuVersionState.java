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

        private MoveResult(Status status, long revision, long generation, char winner) {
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
    }

    public static final class Snapshot {
        private final char[][] board;
        public final int size;
        public final char currentPlayer;
        public final char winner;
        public final boolean draw;
        public final long moveCount;
        public final long generation;
        public final long revision;
        public final String version;

        private Snapshot(State state) {
            this.board = copyBoard(state.board);
            this.size = state.board.length;
            this.currentPlayer = state.currentPlayer;
            this.winner = state.winner;
            this.draw = state.draw;
            this.moveCount = state.moveCount;
            this.generation = state.generation;
            this.revision = state.revision;
            this.version = state.version;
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

        public int getSize() {
            return size;
        }

        public char getCurrentPlayer() {
            return currentPlayer;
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

        public long getMoveCount() {
            return moveCount;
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

    /*
     * A State and its board are never modified after publication.
     * Readers can therefore observe and copy a state without taking the
     * per-instance writer lock.
     */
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

            String display = board.length + "." + moveCount + "." + (int) currentPlayer;
            if (winner != '.') {
                display += ".WIN_" + winner;
            } else if (draw) {
                display += ".DRAW";
            }
            this.version = display;
        }
    }

    private final int size;
    private final Object writerLock = new Object();
    private volatile State state;

    public GomokuVersionState(int size) {
        if (size < 5) {
            throw new IllegalArgumentException("Board size must be at least 5");
        }
        this.size = size;
        this.state = new State(emptyBoard(size), 'X', '.', false, 0L, 0L, 0L);
    }

    public MoveResult makeMove(char player, int row, int column, long expectedRevision) {
        if (player != 'X' && player != 'O') {
            throw new IllegalArgumentException("Player must be X or O");
        }
        if (row < 0 || row >= size || column < 0 || column >= size) {
            throw new IllegalArgumentException("Coordinates out of bounds");
        }
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("Revision must be nonnegative");
        }

        synchronized (writerLock) {
            State current = state;
            if (expectedRevision != current.revision) {
                return result(Status.STALE_REVISION, current);
            }
            if (current.winner != '.' || current.draw) {
                return result(Status.FINISHED, current);
            }
            if (player != current.currentPlayer) {
                return result(Status.WRONG_TURN, current);
            }
            if (current.board[row][column] != '.') {
                return result(Status.OCCUPIED, current);
            }
            if (current.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("Revision overflow");
            }

            char[][] board = copyBoard(current.board);
            board[row][column] = player;
            long moveCount = current.moveCount + 1;
            char winner = hasFive(board, row, column, player) ? player : '.';
            boolean draw = winner == '.' && moveCount == (long) size * size;
            char nextPlayer = current.currentPlayer;
            if (winner == '.' && !draw) {
                nextPlayer = player == 'X' ? 'O' : 'X';
            }

            State next = new State(board, nextPlayer, winner, draw, moveCount,
                    current.generation, current.revision + 1);
            MoveResult result = result(Status.SUCCESS, next);
            state = next;
            return result;
        }
    }

    public Snapshot reset() {
        State next;
        synchronized (writerLock) {
            State current = state;
            if (current.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("Revision overflow");
            }
            if (current.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("Generation overflow");
            }
            next = new State(emptyBoard(size), 'X', '.', false, 0L,
                    current.generation + 1, current.revision + 1);
            state = next;
        }
        return new Snapshot(next);
    }

    public Snapshot snapshot() {
        State observed = state;
        return new Snapshot(observed);
    }

    private static MoveResult result(Status status, State state) {
        return new MoveResult(status, state.revision, state.generation, state.winner);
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
        int size = source.length;
        char[][] copy = new char[size][size];
        for (int row = 0; row < size; row++) {
            for (int column = 0; column < size; column++) {
                copy[row][column] = source[row][column];
            }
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
        int r = row + rowStep;
        int c = column + columnStep;
        int size = board.length;
        while (r >= 0 && r < size && c >= 0 && c < size && board[r][c] == player) {
            count++;
            r += rowStep;
            c += columnStep;
        }
        return count;
    }
}

@GomokuVersionState.ThreadSafe
public final class GomokuVersionState {
    @interface ThreadSafe {}

    public enum MoveStatus {
        MOVED,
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
        public final boolean draw;

        private MoveResult(MoveStatus status, State state) {
            this.status = status;
            this.revision = state.revision;
            this.generation = state.generation;
            this.winner = state.winner;
            this.draw = state.draw;
        }
    }

    public static final class Snapshot {
        public final char[][] board;
        public final char currentPlayer;
        public final char winner;
        public final boolean draw;
        public final long moveCount;
        public final long generation;
        public final long revision;
        public final String version;

        private Snapshot(State state) {
            this.board = copyBoard(state.board);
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

        private State(
                char[][] board,
                char currentPlayer,
                char winner,
                boolean draw,
                long moveCount,
                long generation,
                long revision,
                int size) {
            this.board = board;
            this.currentPlayer = currentPlayer;
            this.winner = winner;
            this.draw = draw;
            this.moveCount = moveCount;
            this.generation = generation;
            this.revision = revision;

            String value = size + "." + moveCount + "." + (int) currentPlayer;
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
    private final Object writerLock = new Object();
    private volatile State state;

    public GomokuVersionState(int size) {
        if (size < 5) {
            throw new IllegalArgumentException("Board size must be at least 5");
        }
        this.size = size;
        char[][] board = new char[size][size];
        for (int row = 0; row < size; row++) {
            for (int column = 0; column < size; column++) {
                board[row][column] = '.';
            }
        }
        this.state = new State(board, 'X', '.', false, 0L, 0L, 0L, size);
    }

    public MoveResult makeMove(char player, int row, int column, long expectedRevision) {
        if (player != 'X' && player != 'O') {
            throw new IllegalArgumentException("Player must be X or O");
        }
        if (row < 0 || row >= size || column < 0 || column >= size) {
            throw new IllegalArgumentException("Coordinates are outside the board");
        }
        if (expectedRevision < 0L) {
            throw new IllegalArgumentException("Revision must not be negative");
        }

        synchronized (writerLock) {
            State current = state;

            if (expectedRevision != current.revision) {
                return new MoveResult(MoveStatus.STALE_REVISION, current);
            }
            if (current.winner != '.' || current.draw) {
                return new MoveResult(MoveStatus.FINISHED, current);
            }
            if (player != current.currentPlayer) {
                return new MoveResult(MoveStatus.WRONG_TURN, current);
            }
            if (current.board[row][column] != '.') {
                return new MoveResult(MoveStatus.OCCUPIED, current);
            }
            if (current.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("Revision counter overflow");
            }

            char[][] nextBoard = copyBoard(current.board);
            nextBoard[row][column] = player;
            long nextMoveCount = current.moveCount + 1L;
            char nextWinner = hasFive(nextBoard, row, column, player) ? player : '.';
            boolean nextDraw = nextWinner == '.'
                    && nextMoveCount == (long) size * (long) size;
            char nextPlayer = (nextWinner != '.' || nextDraw)
                    ? current.currentPlayer
                    : (player == 'X' ? 'O' : 'X');

            State next = new State(
                    nextBoard,
                    nextPlayer,
                    nextWinner,
                    nextDraw,
                    nextMoveCount,
                    current.generation,
                    current.revision + 1L,
                    size);
            state = next;
            return new MoveResult(MoveStatus.MOVED, next);
        }
    }

    public Snapshot reset() {
        State resetState;
        synchronized (writerLock) {
            State current = state;
            if (current.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("Revision counter overflow");
            }
            if (current.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("Generation counter overflow");
            }

            char[][] board = new char[size][size];
            for (int row = 0; row < size; row++) {
                for (int column = 0; column < size; column++) {
                    board[row][column] = '.';
                }
            }

            resetState = new State(
                    board,
                    'X',
                    '.',
                    false,
                    0L,
                    current.generation + 1L,
                    current.revision + 1L,
                    size);
            state = resetState;
        }
        return new Snapshot(resetState);
    }

    public Snapshot snapshot() {
        State observed = state;
        return new Snapshot(observed);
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

    private boolean hasFive(char[][] board, int row, int column, char player) {
        return lineLength(board, row, column, player, 0, 1) >= 5
                || lineLength(board, row, column, player, 1, 0) >= 5
                || lineLength(board, row, column, player, 1, 1) >= 5
                || lineLength(board, row, column, player, 1, -1) >= 5;
    }

    private int lineLength(
            char[][] board, int row, int column, char player, int rowStep, int columnStep) {
        return 1
                + countDirection(board, row, column, player, rowStep, columnStep)
                + countDirection(board, row, column, player, -rowStep, -columnStep);
    }

    private int countDirection(
            char[][] board, int row, int column, char player, int rowStep, int columnStep) {
        int count = 0;
        int nextRow = row + rowStep;
        int nextColumn = column + columnStep;
        while (nextRow >= 0 && nextRow < size
                && nextColumn >= 0 && nextColumn < size
                && board[nextRow][nextColumn] == player) {
            count++;
            nextRow += rowStep;
            nextColumn += columnStep;
        }
        return count;
    }
}

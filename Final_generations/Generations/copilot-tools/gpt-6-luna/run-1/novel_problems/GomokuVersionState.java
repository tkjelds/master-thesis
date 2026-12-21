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
        private final MoveStatus status;
        private final long revision;
        private final long generation;
        private final char winner;
        private final boolean draw;

        private MoveResult(MoveStatus status, State state) {
            this.status = status;
            this.revision = state.revision;
            this.generation = state.generation;
            this.winner = state.winner;
            this.draw = state.draw;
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
        private final int size;
        private final char[][] board;
        private final char currentPlayer;
        private final long moveCount;
        private final char winner;
        private final boolean draw;
        private final long generation;
        private final long revision;
        private final String version;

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

        public int getSize() {
            return size;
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
        private final char[][] board;
        private final char currentPlayer;
        private final long moveCount;
        private final char winner;
        private final boolean draw;
        private final long generation;
        private final long revision;
        private final String version;

        private State(
                char[][] board,
                char currentPlayer,
                long moveCount,
                char winner,
                boolean draw,
                long generation,
                long revision,
                String version) {
            this.board = board;
            this.currentPlayer = currentPlayer;
            this.moveCount = moveCount;
            this.winner = winner;
            this.draw = draw;
            this.generation = generation;
            this.revision = revision;
            this.version = version;
        }
    }

    private final int size;
    private final Object mutationLock = new Object();
    private volatile State state;

    public GomokuVersionState(int size) {
        if (size < 5) {
            throw new IllegalArgumentException("Board size must be at least 5");
        }

        this.size = size;
        char[][] board = emptyBoard(size);
        this.state = new State(
                board,
                'X',
                0L,
                '\0',
                false,
                0L,
                0L,
                makeVersion(size, 0L, 'X', '\0', false));
    }

    public MoveResult makeMove(char player, int row, int column, long expectedRevision) {
        if (player != 'X' && player != 'O') {
            throw new IllegalArgumentException("Player must be X or O");
        }
        if (row < 0 || row >= size || column < 0 || column >= size) {
            throw new IllegalArgumentException("Move is out of bounds");
        }
        if (expectedRevision < 0L) {
            throw new IllegalArgumentException("Revision cannot be negative");
        }

        synchronized (mutationLock) {
            State current = state;

            if (expectedRevision != current.revision) {
                return new MoveResult(MoveStatus.STALE_REVISION, current);
            }
            if (current.winner != '\0' || current.draw) {
                return new MoveResult(MoveStatus.FINISHED, current);
            }
            if (player != current.currentPlayer) {
                return new MoveResult(MoveStatus.WRONG_TURN, current);
            }
            if (current.board[row][column] != '.') {
                return new MoveResult(MoveStatus.OCCUPIED, current);
            }
            if (current.revision == Long.MAX_VALUE) {
                throw new ArithmeticException("Revision overflow");
            }

            char[][] nextBoard = copyBoard(current.board);
            nextBoard[row][column] = player;
            long nextMoveCount = current.moveCount + 1L;
            char nextWinner = hasFive(nextBoard, row, column, player) ? player : '\0';
            boolean nextDraw = nextWinner == '\0'
                    && nextMoveCount == (long) size * (long) size;
            char nextPlayer = (nextWinner != '\0' || nextDraw)
                    ? current.currentPlayer
                    : (player == 'X' ? 'O' : 'X');
            long nextRevision = current.revision + 1L;
            String nextVersion = makeVersion(
                    size, nextMoveCount, nextPlayer, nextWinner, nextDraw);

            State next = new State(
                    nextBoard,
                    nextPlayer,
                    nextMoveCount,
                    nextWinner,
                    nextDraw,
                    current.generation,
                    nextRevision,
                    nextVersion);
            state = next;
            return new MoveResult(MoveStatus.SUCCESS, next);
        }
    }

    public Snapshot reset() {
        synchronized (mutationLock) {
            State current = state;
            if (current.generation == Long.MAX_VALUE || current.revision == Long.MAX_VALUE) {
                throw new ArithmeticException("Generation or revision overflow");
            }

            long nextGeneration = current.generation + 1L;
            long nextRevision = current.revision + 1L;
            char[][] board = emptyBoard(size);
            State next = new State(
                    board,
                    'X',
                    0L,
                    '\0',
                    false,
                    nextGeneration,
                    nextRevision,
                    makeVersion(size, 0L, 'X', '\0', false));
            state = next;
            return new Snapshot(size, next);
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

    private static String makeVersion(
            int size, long moveCount, char currentPlayer, char winner, boolean draw) {
        String version = size + "." + moveCount + "." + (int) currentPlayer;
        if (winner == 'X') {
            return version + ".WIN_X";
        }
        if (winner == 'O') {
            return version + ".WIN_O";
        }
        if (draw) {
            return version + ".DRAW";
        }
        return version;
    }

    private static boolean hasFive(char[][] board, int row, int column, char player) {
        return hasFiveInDirection(board, row, column, player, 1, 0)
                || hasFiveInDirection(board, row, column, player, 0, 1)
                || hasFiveInDirection(board, row, column, player, 1, 1)
                || hasFiveInDirection(board, row, column, player, 1, -1);
    }

    private static boolean hasFiveInDirection(
            char[][] board, int row, int column, char player, int rowStep, int columnStep) {
        long count = 1L;
        count += countInDirection(board, row, column, player, rowStep, columnStep);
        count += countInDirection(board, row, column, player, -rowStep, -columnStep);
        return count >= 5L;
    }

    private static int countInDirection(
            char[][] board, int row, int column, char player, int rowStep, int columnStep) {
        int count = 0;
        int nextRow = row;
        int nextColumn = column;

        while (true) {
            nextRow += rowStep;
            nextColumn += columnStep;
            if (nextRow < 0 || nextRow >= board.length
                    || nextColumn < 0 || nextColumn >= board.length
                    || board[nextRow][nextColumn] != player) {
                return count;
            }
            count++;
        }
    }
}

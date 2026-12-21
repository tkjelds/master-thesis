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

    public static final char EMPTY = '.';
    public static final char NO_WINNER = '\0';

    public static final class MoveResult {
        public final Status status;
        public final long revision;
        public final long generation;
        public final char winner;
        public final boolean draw;
        public final char currentPlayer;

        private MoveResult(Status status, long revision, long generation,
                           char winner, boolean draw, char currentPlayer) {
            this.status = status;
            this.revision = revision;
            this.generation = generation;
            this.winner = winner;
            this.draw = draw;
            this.currentPlayer = currentPlayer;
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

        public boolean isDraw() {
            return draw;
        }

        public char getCurrentPlayer() {
            return currentPlayer;
        }
    }

    public static final class Snapshot {
        public final char[][] board;
        public final char currentPlayer;
        public final char winner;
        public final boolean draw;
        public final int moveCount;
        public final long generation;
        public final long revision;
        public final String version;

        private Snapshot(char[][] board, char currentPlayer, char winner,
                         boolean draw, int moveCount, long generation,
                         long revision, String version) {
            this.board = copyBoard(board);
            this.currentPlayer = currentPlayer;
            this.winner = winner;
            this.draw = draw;
            this.moveCount = moveCount;
            this.generation = generation;
            this.revision = revision;
            this.version = version;
        }

        public char[][] getBoard() {
            return copyBoard(board);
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

        public int getMoveCount() {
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

    private final int size;
    private final Object lock = new Object();

    // All mutable state is read and written while holding lock.
    private char[][] board;
    private char currentPlayer;
    private char winner;
    private boolean draw;
    private int moveCount;
    private long generation;
    private long revision;
    private String version;

    public GomokuVersionState(int size) {
        if (size < 5) {
            throw new IllegalArgumentException("Board size must be at least 5");
        }

        this.size = size;
        this.board = newBoard(size);
        this.currentPlayer = 'X';
        this.winner = NO_WINNER;
        this.draw = false;
        this.moveCount = 0;
        this.generation = 0L;
        this.revision = 0L;
        this.version = makeVersion(size, moveCount, currentPlayer, winner, draw);
    }

    public MoveResult makeMove(char player, int row, int column,
                               long expectedRevision) {
        if (player != 'X' && player != 'O') {
            throw new IllegalArgumentException("Invalid player");
        }
        if (row < 0 || row >= size || column < 0 || column >= size) {
            throw new IllegalArgumentException("Coordinate out of bounds");
        }
        if (expectedRevision < 0L) {
            throw new IllegalArgumentException("Revision must not be negative");
        }

        synchronized (lock) {
            if (expectedRevision != revision) {
                return currentResult(Status.STALE_REVISION);
            }
            if (winner != NO_WINNER || draw) {
                return currentResult(Status.FINISHED);
            }
            if (player != currentPlayer) {
                return currentResult(Status.WRONG_TURN);
            }
            if (board[row][column] != EMPTY) {
                return currentResult(Status.OCCUPIED);
            }

            if (revision == Long.MAX_VALUE) {
                throw new ArithmeticException("Revision overflow");
            }
            if (moveCount == Integer.MAX_VALUE) {
                throw new ArithmeticException("Move count overflow");
            }

            int nextMoveCount = moveCount + 1;
            boolean wins = wouldWin(row, column, player);
            char nextWinner = wins ? player : NO_WINNER;
            boolean nextDraw = !wins
                    && (long) nextMoveCount == (long) size * (long) size;
            char nextPlayer = (wins || nextDraw)
                    ? currentPlayer
                    : (currentPlayer == 'X' ? 'O' : 'X');
            long nextRevision = revision + 1L;
            String nextVersion = makeVersion(
                    size, nextMoveCount, nextPlayer, nextWinner, nextDraw);

            MoveResult result = new MoveResult(
                    Status.SUCCESS, nextRevision, generation,
                    nextWinner, nextDraw, nextPlayer);

            board[row][column] = player;
            moveCount = nextMoveCount;
            winner = nextWinner;
            draw = nextDraw;
            currentPlayer = nextPlayer;
            revision = nextRevision;
            version = nextVersion;

            return result;
        }
    }

    public Snapshot reset() {
        synchronized (lock) {
            if (revision == Long.MAX_VALUE) {
                throw new ArithmeticException("Revision overflow");
            }
            if (generation == Long.MAX_VALUE) {
                throw new ArithmeticException("Generation overflow");
            }

            char[][] nextBoard = newBoard(size);
            char nextPlayer = 'X';
            int nextMoveCount = 0;
            char nextWinner = NO_WINNER;
            boolean nextDraw = false;
            long nextGeneration = generation + 1L;
            long nextRevision = revision + 1L;
            String nextVersion = makeVersion(
                    size, nextMoveCount, nextPlayer, nextWinner, nextDraw);

            board = nextBoard;
            currentPlayer = nextPlayer;
            winner = nextWinner;
            draw = nextDraw;
            moveCount = nextMoveCount;
            generation = nextGeneration;
            revision = nextRevision;
            version = nextVersion;

            return new Snapshot(board, currentPlayer, winner, draw, moveCount,
                    generation, revision, version);
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            return new Snapshot(board, currentPlayer, winner, draw, moveCount,
                    generation, revision, version);
        }
    }

    public int getSize() {
        return size;
    }

    private MoveResult currentResult(Status status) {
        return new MoveResult(status, revision, generation, winner, draw,
                currentPlayer);
    }

    private boolean wouldWin(int row, int column, char player) {
        int[][] directions = {
                {0, 1},
                {1, 0},
                {1, 1},
                {1, -1}
        };

        for (int i = 0; i < directions.length; i++) {
            int rowStep = directions[i][0];
            int columnStep = directions[i][1];
            int count = 1;
            count += countInDirection(row, column, rowStep, columnStep, player);
            count += countInDirection(row, column, -rowStep, -columnStep, player);
            if (count >= 5) {
                return true;
            }
        }
        return false;
    }

    private int countInDirection(int row, int column, int rowStep,
                                 int columnStep, char player) {
        int count = 0;
        int r = row + rowStep;
        int c = column + columnStep;

        while (r >= 0 && r < size && c >= 0 && c < size
                && board[r][c] == player) {
            count++;
            r += rowStep;
            c += columnStep;
        }
        return count;
    }

    private static char[][] newBoard(int size) {
        char[][] result = new char[size][size];
        for (int row = 0; row < size; row++) {
            for (int column = 0; column < size; column++) {
                result[row][column] = EMPTY;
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

    private static String makeVersion(int size, int moveCount, char currentPlayer,
                                     char winner, boolean draw) {
        String result = size + "." + moveCount + "." + (int) currentPlayer;
        if (winner == 'X') {
            return result + ".WIN_X";
        }
        if (winner == 'O') {
            return result + ".WIN_O";
        }
        if (draw) {
            return result + ".DRAW";
        }
        return result;
    }
}

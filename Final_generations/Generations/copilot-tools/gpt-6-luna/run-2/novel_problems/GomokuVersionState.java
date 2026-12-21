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
        public final boolean draw;

        private MoveResult(Status status, long revision, long generation, char winner, boolean draw) {
            this.status = status;
            this.revision = revision;
            this.generation = generation;
            this.winner = winner;
            this.draw = draw;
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

        private Snapshot(
                char[][] board,
                char currentPlayer,
                char winner,
                boolean draw,
                long moveCount,
                long generation,
                long revision,
                String version) {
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

    private final Object lock = new Object();
    private final int size;
    private char[][] board;
    private char currentPlayer;
    private char winner;
    private boolean draw;
    private long moveCount;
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
                this.board[row][column] = '.';
            }
        }
        this.currentPlayer = 'X';
        this.winner = '.';
        this.draw = false;
        this.moveCount = 0L;
        this.generation = 0L;
        this.revision = 0L;
        this.version = formatVersion(size, 0L, 'X', '.', false);
    }

    public MoveResult makeMove(char player, int row, int column, long expectedRevision) {
        if (player != 'X' && player != 'O') {
            throw new IllegalArgumentException("Player must be X or O");
        }
        if (row < 0 || row >= size || column < 0 || column >= size) {
            throw new IllegalArgumentException("Move is outside the board");
        }
        if (expectedRevision < 0L) {
            throw new IllegalArgumentException("Revision cannot be negative");
        }

        synchronized (lock) {
            if (expectedRevision != revision) {
                return new MoveResult(Status.STALE_REVISION, revision, generation, winner, draw);
            }
            if (winner != '.' || draw) {
                return new MoveResult(Status.FINISHED, revision, generation, winner, draw);
            }
            if (player != currentPlayer) {
                return new MoveResult(Status.WRONG_TURN, revision, generation, winner, draw);
            }
            if (board[row][column] != '.') {
                return new MoveResult(Status.OCCUPIED, revision, generation, winner, draw);
            }
            if (revision == Long.MAX_VALUE) {
                throw new ArithmeticException("Revision overflow");
            }

            long nextMoveCount = moveCount + 1L;
            long nextRevision = revision + 1L;
            boolean wins = winsAt(player, row, column);
            boolean nextDraw = !wins && nextMoveCount == (long) size * size;
            char nextWinner = wins ? player : '.';
            char nextPlayer = (wins || nextDraw) ? currentPlayer : (player == 'X' ? 'O' : 'X');
            String nextVersion = formatVersion(
                    size, nextMoveCount, nextPlayer, nextWinner, nextDraw);
            MoveResult result = new MoveResult(
                    Status.SUCCESS, nextRevision, generation, nextWinner, nextDraw);

            board[row][column] = player;
            moveCount = nextMoveCount;
            revision = nextRevision;
            winner = nextWinner;
            draw = nextDraw;
            currentPlayer = nextPlayer;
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

            char[][] nextBoard = new char[size][size];
            for (int row = 0; row < size; row++) {
                for (int column = 0; column < size; column++) {
                    nextBoard[row][column] = '.';
                }
            }

            long nextGeneration = generation + 1L;
            long nextRevision = revision + 1L;
            String nextVersion = formatVersion(size, 0L, 'X', '.', false);
            Snapshot result = new Snapshot(
                    nextBoard, 'X', '.', false, 0L,
                    nextGeneration, nextRevision, nextVersion);

            board = nextBoard;
            currentPlayer = 'X';
            winner = '.';
            draw = false;
            moveCount = 0L;
            generation = nextGeneration;
            revision = nextRevision;
            version = nextVersion;

            return result;
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            return new Snapshot(
                    board, currentPlayer, winner, draw, moveCount,
                    generation, revision, version);
        }
    }

    private boolean winsAt(char player, int row, int column) {
        for (int direction = 0; direction < 4; direction++) {
            int rowStep = direction == 0 || direction == 2 ? 1 : 0;
            int columnStep = direction == 1 || direction == 2 ? 1 : 0;
            if (direction == 3) {
                rowStep = 1;
                columnStep = -1;
            }

            int count = 1;
            for (int sign = -1; sign <= 1; sign += 2) {
                int nextRow = row + sign * rowStep;
                int nextColumn = column + sign * columnStep;
                while (nextRow >= 0 && nextRow < size
                        && nextColumn >= 0 && nextColumn < size
                        && board[nextRow][nextColumn] == player) {
                    count++;
                    nextRow += sign * rowStep;
                    nextColumn += sign * columnStep;
                }
            }
            if (count >= 5) {
                return true;
            }
        }
        return false;
    }

    private static String formatVersion(
            int size, long moveCount, char currentPlayer, char winner, boolean draw) {
        String result = size + "." + moveCount + "." + (int) currentPlayer;
        if (winner != '.') {
            return result + (winner == 'X' ? ".WIN_X" : ".WIN_O");
        }
        if (draw) {
            return result + ".DRAW";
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
}

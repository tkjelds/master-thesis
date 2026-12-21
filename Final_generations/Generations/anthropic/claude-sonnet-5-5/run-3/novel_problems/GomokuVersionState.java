import java.util.Arrays;

@GomokuVersionState.ThreadSafe
public class GomokuVersionState {
    @interface ThreadSafe {}


    public enum Status {
        SUCCESS,
        STALE_REVISION,
        FINISHED,
        WRONG_TURN,
        OCCUPIED
    }

    public static final class MoveResult {
        private final Status status;
        private final long revision;
        private final long generation;
        private final char winner;

        private MoveResult(Status status, long revision, long generation, char winner) {
            this.status = status;
            this.revision = revision;
            this.generation = generation;
            this.winner = winner;
        }

        public Status getStatus() { return status; }
        public long getRevision() { return revision; }
        public long getGeneration() { return generation; }
        /** 'X' or 'O' if there is a winner, otherwise '.'. */
        public char getWinner() { return winner; }

        @Override
        public String toString() {
            return "MoveResult[status=" + status + ", revision=" + revision
                    + ", generation=" + generation + ", winner=" + winner + "]";
        }
    }

    public static final class Snapshot {
        private final char[][] board;
        private final char currentPlayer;
        private final char winner;
        private final boolean draw;
        private final int moveCount;
        private final String version;
        private final long generation;
        private final long revision;

        private Snapshot(char[][] board, char currentPlayer, char winner, boolean draw,
                         int moveCount, String version, long generation, long revision) {
            this.board = board;
            this.currentPlayer = currentPlayer;
            this.winner = winner;
            this.draw = draw;
            this.moveCount = moveCount;
            this.version = version;
            this.generation = generation;
            this.revision = revision;
        }

        public char[][] getBoard() {
            char[][] copy = new char[board.length][];
            for (int i = 0; i < board.length; i++) {
                copy[i] = Arrays.copyOf(board[i], board[i].length);
            }
            return copy;
        }

        public char getCell(int row, int column) { return board[row][column]; }
        public int getSize() { return board.length; }
        public char getCurrentPlayer() { return currentPlayer; }
        public char getWinner() { return winner; }
        public boolean isDraw() { return draw; }
        public boolean isFinished() { return winner != '.' || draw; }
        public int getMoveCount() { return moveCount; }
        public String getVersion() { return version; }
        public long getGeneration() { return generation; }
        public long getRevision() { return revision; }
    }

    private final Object lock = new Object();
    private final int size;
    private final char[][] board;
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
        this.board = new char[size][size];
        for (int i = 0; i < size; i++) {
            Arrays.fill(board[i], '.');
        }
        this.currentPlayer = 'X';
        this.winner = '.';
        this.draw = false;
        this.moveCount = 0;
        this.generation = 0L;
        this.revision = 0L;
        this.version = buildVersion();
    }

    // Must be called with lock held (or during construction).
    private String buildVersion() {
        String v = size + "." + moveCount + "." + (int) currentPlayer;
        if (winner == 'X') {
            v += ".WIN_X";
        } else if (winner == 'O') {
            v += ".WIN_O";
        } else if (draw) {
            v += ".DRAW";
        }
        return v;
    }

    public MoveResult makeMove(char player, int row, int column, long expectedRevision) {
        if (player != 'X' && player != 'O') {
            throw new IllegalArgumentException("Invalid player: " + player);
        }
        if (row < 0 || row >= size || column < 0 || column >= size) {
            throw new IllegalArgumentException("Coordinates out of bounds");
        }
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("Negative revision");
        }
        synchronized (lock) {
            if (expectedRevision != revision) {
                return new MoveResult(Status.STALE_REVISION, revision, generation, winner);
            }
            if (winner != '.' || draw) {
                return new MoveResult(Status.FINISHED, revision, generation, winner);
            }
            if (player != currentPlayer) {
                return new MoveResult(Status.WRONG_TURN, revision, generation, winner);
            }
            if (board[row][column] != '.') {
                return new MoveResult(Status.OCCUPIED, revision, generation, winner);
            }
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("Revision overflow");
            }
            board[row][column] = player;
            moveCount++;
            revision++;
            if (hasFive(row, column, player)) {
                winner = player;
            } else if (moveCount == size * size) {
                draw = true;
            } else {
                currentPlayer = (player == 'X') ? 'O' : 'X';
            }
            version = buildVersion();
            return new MoveResult(Status.SUCCESS, revision, generation, winner);
        }
    }

    private boolean hasFive(int row, int col, char player) {
        int[][] dirs = {{0, 1}, {1, 0}, {1, 1}, {1, -1}};
        for (int[] d : dirs) {
            int count = 1;
            count += countDir(row, col, d[0], d[1], player);
            count += countDir(row, col, -d[0], -d[1], player);
            if (count >= 5) {
                return true;
            }
        }
        return false;
    }

    private int countDir(int row, int col, int dr, int dc, char player) {
        int n = 0;
        int r = row + dr;
        int c = col + dc;
        while (r >= 0 && r < size && c >= 0 && c < size && board[r][c] == player) {
            n++;
            r += dr;
            c += dc;
        }
        return n;
    }

    public Snapshot reset() {
        synchronized (lock) {
            if (revision == Long.MAX_VALUE || generation == Long.MAX_VALUE) {
                throw new IllegalStateException("Revision or generation overflow");
            }
            for (int i = 0; i < size; i++) {
                Arrays.fill(board[i], '.');
            }
            currentPlayer = 'X';
            winner = '.';
            draw = false;
            moveCount = 0;
            generation++;
            revision++;
            version = buildVersion();
            return takeSnapshot();
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            return takeSnapshot();
        }
    }

    // Must be called with lock held.
    private Snapshot takeSnapshot() {
        char[][] copy = new char[size][];
        for (int i = 0; i < size; i++) {
            copy[i] = Arrays.copyOf(board[i], size);
        }
        return new Snapshot(copy, currentPlayer, winner, draw, moveCount, version,
                generation, revision);
    }
}

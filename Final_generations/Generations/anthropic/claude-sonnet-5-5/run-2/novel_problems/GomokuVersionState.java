import java.util.*;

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

        MoveResult(Status status, long revision, long generation, char winner) {
            this.status = status;
            this.revision = revision;
            this.generation = generation;
            this.winner = winner;
        }

        public Status getStatus() { return status; }
        public long getRevision() { return revision; }
        public long getGeneration() { return generation; }
        public char getWinner() { return winner; }

        @Override
        public String toString() {
            return "MoveResult{" + status + ", rev=" + revision + ", gen=" + generation
                    + ", winner=" + winner + "}";
        }
    }

    public static final class Snapshot {
        private final char[][] board;
        private final char currentPlayer;
        private final char winner;
        private final boolean draw;
        private final int moveCount;
        private final long generation;
        private final long revision;
        private final String version;

        Snapshot(char[][] src, char currentPlayer, char winner, boolean draw,
                 int moveCount, long generation, long revision, String version) {
            this.board = deepCopy(src);
            this.currentPlayer = currentPlayer;
            this.winner = winner;
            this.draw = draw;
            this.moveCount = moveCount;
            this.generation = generation;
            this.revision = revision;
            this.version = version;
        }

        public char[][] getBoard() { return deepCopy(board); }
        public char getCurrentPlayer() { return currentPlayer; }
        public char getWinner() { return winner; }
        public boolean isDraw() { return draw; }
        public boolean isFinished() { return draw || winner != EMPTY; }
        public int getMoveCount() { return moveCount; }
        public long getGeneration() { return generation; }
        public long getRevision() { return revision; }
        public String getVersion() { return version; }
    }

    public static final char EMPTY = '.';

    private static char[][] deepCopy(char[][] src) {
        char[][] c = new char[src.length][];
        for (int i = 0; i < src.length; i++) {
            c[i] = src[i].clone();
        }
        return c;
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
            throw new IllegalArgumentException("size must be >= 5");
        }
        this.size = size;
        this.board = new char[size][size];
        for (int i = 0; i < size; i++) {
            Arrays.fill(board[i], EMPTY);
        }
        this.currentPlayer = 'X';
        this.winner = EMPTY;
        this.draw = false;
        this.moveCount = 0;
        this.generation = 0;
        this.revision = 0;
        this.version = buildVersion();
    }

    // Must be called with lock held (or in constructor).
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
            throw new IllegalArgumentException("invalid player");
        }
        if (row < 0 || row >= size || column < 0 || column >= size) {
            throw new IllegalArgumentException("coordinates out of bounds");
        }
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("negative revision");
        }
        synchronized (lock) {
            if (expectedRevision != revision) {
                return new MoveResult(Status.STALE_REVISION, revision, generation, winner);
            }
            if (winner != EMPTY || draw) {
                return new MoveResult(Status.FINISHED, revision, generation, winner);
            }
            if (player != currentPlayer) {
                return new MoveResult(Status.WRONG_TURN, revision, generation, winner);
            }
            if (board[row][column] != EMPTY) {
                return new MoveResult(Status.OCCUPIED, revision, generation, winner);
            }
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            board[row][column] = player;
            moveCount++;
            revision++;
            if (wins(player, row, column)) {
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

    private boolean wins(char p, int r, int c) {
        int[][] dirs = {{0, 1}, {1, 0}, {1, 1}, {1, -1}};
        for (int[] d : dirs) {
            int count = 1;
            count += run(p, r, c, d[0], d[1]);
            count += run(p, r, c, -d[0], -d[1]);
            if (count >= 5) {
                return true;
            }
        }
        return false;
    }

    private int run(char p, int r, int c, int dr, int dc) {
        int n = 0;
        int rr = r + dr;
        int cc = c + dc;
        while (rr >= 0 && rr < size && cc >= 0 && cc < size && board[rr][cc] == p) {
            n++;
            rr += dr;
            cc += dc;
        }
        return n;
    }

    public Snapshot reset() {
        synchronized (lock) {
            if (revision == Long.MAX_VALUE || generation == Long.MAX_VALUE) {
                throw new IllegalStateException("revision or generation overflow");
            }
            for (int i = 0; i < size; i++) {
                Arrays.fill(board[i], EMPTY);
            }
            currentPlayer = 'X';
            winner = EMPTY;
            draw = false;
            moveCount = 0;
            generation++;
            revision++;
            version = buildVersion();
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
}

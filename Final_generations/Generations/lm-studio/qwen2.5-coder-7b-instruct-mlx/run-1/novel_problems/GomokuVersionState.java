@GomokuVersionState.ThreadSafe
class GomokuVersionState {
    @interface ThreadSafe {}

    private static final char EMPTY = '.';
    private final int size;
    private char[] board;
    private char currentPlayer;
    private int moveCount;
    private char winner;
    private long revision;
    private int generation;

    public GomokuVersionState(int size) {
        if (size < 5) throw new IllegalArgumentException("Board size must be at least 5");
        this.size = size;
        board = new char[size * size];
        reset();
    }

    public Result makeMove(char player, int row, int column, long expectedRevision) {
        synchronized (this) {
            if (player != 'X' && player != 'O') throw new IllegalArgumentException("Invalid player");
            if (row < 0 || row >= size || column < 0 || column >= size) throw new IllegalArgumentException("Out-of-bounds coordinates");
            if (expectedRevision < 0) throw new IllegalArgumentException("Negative revision");
            if (revision != expectedRevision) return Result.STALE_REVISION;
            if (winner != EMPTY || moveCount == size * size) return Result.FINISHED;

            int index = row * size + column;
            if (board[index] != EMPTY) return Result.OCCUPIED;

            board[index] = player;
            moveCount++;
            if (checkWin(player, row, column)) winner = player;

            revision++;
            return new Result(STatus.SUCCESS, revision, generation, winner);
        }
    }

    public void reset() {
        synchronized (this) {
            board = new char[size * size];
            currentPlayer = 'X';
            moveCount = 0;
            winner = EMPTY;
            revision++;
            generation++;
        }
    }

    public Snapshot snapshot() {
        synchronized (this) {
            return new Snapshot(board.clone(), currentPlayer, moveCount, winner, revision, generation);
        }
    }

    private boolean checkWin(char player, int row, int column) {
        return checkDirection(player, row, column, 0, 1) || // Horizontal
               checkDirection(player, row, column, 1, 0) || // Vertical
               checkDirection(player, row, column, 1, 1) || // Diagonal /
               checkDirection(player, row, column, 1, -1);  // Diagonal \
    }

    private boolean checkDirection(char player, int row, int column, int dRow, int dCol) {
        int count = 1;
        for (int r = row - dRow, c = column - dCol; r >= 0 && c >= 0 && board[r * size + c] == player; r -= dRow, c -= dCol) count++;
        for (int r = row + dRow, c = column + dCol; r < size && c < size && board[r * size + c] == player; r += dRow, c += dCol) count++;
        return count >= 5;
    }

    static class Result {
        final Status status;
        final long revision;
        final int generation;
        final char winner;

        Result(Status status, long revision, int generation, char winner) {
            this.status = status;
            this.revision = revision;
            this.generation = generation;
            this.winner = winner;
        }

        enum Status {
            SUCCESS, STALE_REVISION, FINISHED, WRONG_TURN, OCCUPIED
        }
    }

    static class Snapshot {
        final char[] board;
        final char currentPlayer;
        final int moveCount;
        final char winner;
        final long revision;
        final int generation;

        Snapshot(char[] board, char currentPlayer, int moveCount, char winner, long revision, int generation) {
            this.board = board;
            this.currentPlayer = currentPlayer;
            this.moveCount = moveCount;
            this.winner = winner;
            this.revision = revision;
            this.generation = generation;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < board.length; i++) {
                if (i % size == 0) sb.append("\n");
                sb.append(board[i]);
            }
            return "Snapshot{" +
                    "board=" + Arrays.toString(board) +
                    ", currentPlayer='" + currentPlayer + '\'' +
                    ", moveCount=" + moveCount +
                    ", winner='" + winner + '\'' +
                    ", revision=" + revision +
                    ", generation=" + generation +
                    '}';
        }
    }

    public static void main(String[] args) {
        GomokuVersionState state = new GomokuVersionState(10);
        System.out.println(state.makeMove('X', 5, 5, 0));
        System.out.println(state.snapshot());
        state.reset();
        System.out.println(state.snapshot());
    }
}

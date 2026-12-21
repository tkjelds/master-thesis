@GomokuVersionState.ThreadSafe
public class GomokuVersionState {
    @interface ThreadSafe {}

    private static final char EMPTY = '.';
    private static final char PLAYER_X = 'X';
    private static final char PLAYER_O = 'O';
    private static final int MIN_SIZE = 5;
    private static final String VERSION_PREFIX = "Version ";
    private static final String WIN_X_SUFFIX = ".WIN_X";
    private static final String WIN_O_SUFFIX = ".WIN_O";
    private static final String DRAW_SUFFIX = ".DRAW";

    private int size;
    private char[][] board;
    private char currentPlayer;
    private int moveCount;
    private String winner;
    private long generation;
    private long revision;

    public GomokuVersionState(int size) {
        if (size < MIN_SIZE) throw new IllegalArgumentException("Board size must be >= 5");
        this.size = size;
        this.board = new char[size][size];
        for (int i = 0; i < size; i++) {
            for (int j = 0; j < size; j++) {
                board[i][j] = EMPTY;
            }
        }
        this.currentPlayer = PLAYER_X;
        this.moveCount = 0;
        this.winner = null;
        this.generation = 1;
        this.revision = 0;
    }

    public MoveResult makeMove(char player, int row, int column, long expectedRevision) {
        synchronized (this) {
            if (player != PLAYER_X && player != PLAYER_O ||
                row < 0 || row >= size || column < 0 || column >= size ||
                expectedRevision != revision) {
                return new MoveResult(MoveStatus.MOVE_INVALID, revision, generation, winner);
            }
            if (board[row][column] != EMPTY) {
                return new MoveResult(MoveStatus.OCCUPIED, revision, generation, winner);
            }
            board[row][column] = player;
            moveCount++;
            revision++;
            if (checkWin(player, row, column)) {
                winner = String.valueOf(player) + "_WIN";
                return new MoveResult(MoveStatus.MOVE_SUCCESS, revision, generation, winner);
            }
            currentPlayer = (player == PLAYER_X) ? PLAYER_O : PLAYER_X;
            return new MoveResult(MoveStatus.MOVE_SUCCESS, revision, generation, winner);
        }
    }

    private boolean checkWin(char player, int row, int column) {
        return checkDirection(player, row, 1, 0) ||
               checkDirection(player, 0, column, 1) ||
               checkDirection(player, 1, 1, 1) ||
               checkDirection(player, 1, -1, 1);
    }

    private boolean checkDirection(char player, int startRow, int startCol, int rowIncrement, int colIncrement) {
        for (int i = 0; i < 5; i++) {
            int checkRow = startRow + (i - 2) * rowIncrement;
            int checkCol = startCol + (i - 2) * colIncrement;
            if (checkRow < 0 || checkRow >= size || checkCol < 0 || checkCol >= size ||
                board[checkRow][checkCol] != player) {
                return false;
            }
        }
        return true;
    }

    public void reset() {
        synchronized (this) {
            for (int i = 0; i < size; i++) {
                for (int j = 0; j < size; j++) {
                    board[i][j] = EMPTY;
                }
            }
            currentPlayer = PLAYER_X;
            moveCount = 0;
            winner = null;
            generation++;
            revision = 1; // Resetting the revision counter
        }
    }

    public BoardSnapshot snapshot() {
        synchronized (this) {
            char[][] clonedBoard = new char[size][size];
            for (int i = 0; i < size; i++) {
                System.arraycopy(board[i], 0, clonedBoard[i], 0, size);
            }
            return new BoardSnapshot(clonedBoard, currentPlayer, winner, moveCount, generation, revision);
        }
    }

    public static class MoveResult {
        private final MoveStatus status;
        private final long revision;
        private final long generation;
        private final String winner;

        public MoveResult(MoveStatus status, long revision, long generation, String winner) {
            this.status = status;
            this.revision = revision;
            this.generation = generation;
            this.winner = winner;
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

        public String getWinner() {
            return winner;
        }
    }

    public enum MoveStatus {
        MOVE_SUCCESS, STALE_REVISION, FINISHED, WRONG_TURN, OCCUPIED, MOVE_INVALID
    }

    public static class BoardSnapshot {
        private final char[][] board;
        private final char currentPlayer;
        private final String winner;
        private final int moveCount;
        private final long generation;
        private final long revision;

        public BoardSnapshot(char[][] board, char currentPlayer, String winner, int moveCount, long generation, long revision) {
            this.board = board;
            this.currentPlayer = currentPlayer;
            this.winner = winner;
            this.moveCount = moveCount;
            this.generation = generation;
            this.revision = revision;
        }

        public char[][] getBoard() {
            return board;
        }

        public char getCurrentPlayer() {
            return currentPlayer;
        }

        public String getWinner() {
            return winner;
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
    }
}

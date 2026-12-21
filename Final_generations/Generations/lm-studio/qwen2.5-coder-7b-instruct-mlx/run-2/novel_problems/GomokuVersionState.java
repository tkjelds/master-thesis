@GomokuVersionState.ThreadSafe
public class GomokuVersionState {
    @interface ThreadSafe {}

    private static final char EMPTY = '.';
    private static final char PLAYER_X = 'X';
    private static final char PLAYER_O = 'O';
    private static final String WIN_X = ".WIN_X";
    private static final String WIN_O = ".WIN_O";
    private static final String DRAW = ".DRAW";

    private final char[][] board;
    private final int size;
    private char currentPlayer = PLAYER_X;
    private int moveCount = 0;
    private char winner = EMPTY;
    private long revision = 0;
    private long generation = 0;

    public GomokuVersionState(int size) {
        if (size < 5) throw new IllegalArgumentException("Board size must be at least 5");
        this.size = size;
        board = new char[size][size];
    }

    public MoveResult makeMove(char player, int row, int column, long expectedRevision) {
        synchronized (this) {
            if (!isValidPlayer(player)) throw new IllegalArgumentException("Invalid player");
            if (!isInBounds(row, column)) throw new IllegalArgumentException("Out of bounds coordinates");
            if (expectedRevision < 0) throw new IllegalArgumentException("Negative revision");

            if (revision != expectedRevision) return MoveResult.STALE_REVISION;
            if (isFinished()) return MoveResult.FINISHED;
            if (currentPlayer != player) return MoveResult.WRONG_TURN;
            if (!isEmpty(row, column)) return MoveResult.OCCUPIED;

            board[row][column] = player;
            moveCount++;
            revision++;
            if (checkWin(row, column)) {
                winner = player;
            }
            currentPlayer = (currentPlayer == PLAYER_X) ? PLAYER_O : PLAYER_X;

            return new MoveResult(MoveStatus.SUCCESS, revision, generation, winner);
        }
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
            winner = EMPTY;
            generation++;
            revision++;

            System.out.println(displayMetadata());
        }
    }

    public BoardSnapshot snapshot() {
        synchronized (this) {
            char[][] copiedBoard = new char[size][size];
            for (int i = 0; i < size; i++) {
                System.arraycopy(board[i], 0, copiedBoard[i], 0, size);
            }
            return new BoardSnapshot(copiedBoard, currentPlayer, winner, moveCount, generation, revision);
        }
    }

    private boolean isValidPlayer(char player) {
        return player == PLAYER_X || player == PLAYER_O;
    }

    private boolean isInBounds(int row, int column) {
        return row >= 0 && row < size && column >= 0 && column < size;
    }

    private boolean isEmpty(int row, int column) {
        return board[row][column] == EMPTY;
    }

    private boolean isFinished() {
        return winner != EMPTY || moveCount >= size * size;
    }

    private boolean checkWin(int row, int column) {
        return checkDirection(row, column, 0, 1) || // Horizontal
               checkDirection(row, column, 1, 0) || // Vertical
               checkDirection(row, column, 1, 1) || // Diagonal /
               checkDirection(row, column, -1, 1); // Diagonal \
    }

    private boolean checkDirection(int row, int column, int dRow, int dCol) {
        char player = board[row][column];
        int count = 1;

        for (int i = 1; i < 5 && isInBounds(row + dRow * i, column + dCol * i); i++) {
            if (board[row + dRow * i][column + dCol * i] == player) count++;
            else break;
        }

        for (int i = 1; i < 5 && isInBounds(row - dRow * i, column - dCol * i); i++) {
            if (board[row - dRow * i][column - dCol * i] == player) count++;
            else break;
        }

        return count >= 5;
    }

    private String displayMetadata() {
        StringBuilder metadata = new StringBuilder(size + ".");
        metadata.append(moveCount).append(".");
        metadata.append(currentPlayer);

        if (winner == PLAYER_X) {
            metadata.append(WIN_X);
        } else if (winner == PLAYER_O) {
            metadata.append(WIN_O);
        } else if (moveCount == size * size) {
            metadata.append(DRAW);
        }

        return metadata.toString();
    }

    public static class MoveResult {
        private final MoveStatus status;
        private final long revision;
        private final long generation;
        private final char winner;

        public MoveResult(MoveStatus status, long revision, long generation, char winner) {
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

        public char getWinner() {
            return winner;
        }
    }

    public enum MoveStatus {
        SUCCESS, STALE_REVISION, FINISHED, WRONG_TURN, OCCUPIED
    }

    public static class BoardSnapshot {
        private final char[][] board;
        private final char currentPlayer;
        private final char winner;
        private final int moveCount;
        private final long generation;
        private final long revision;

        public BoardSnapshot(char[][] board, char currentPlayer, char winner, int moveCount, long generation, long revision) {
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

        public char getWinner() {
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

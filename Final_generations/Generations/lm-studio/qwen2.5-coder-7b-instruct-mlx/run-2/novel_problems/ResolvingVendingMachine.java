@ResolvingVendingMachine.ThreadSafe
public class ResolvingVendingMachine {
    @interface ThreadSafe {}

    private final int[] prices;
    private final Dispenser dispenser;
    private final long[] stock;
    private final long[] funds;
    private final boolean[] reserved;
    private final Object lock = new Object();

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        this.prices = prices.clone();
        this.dispenser = dispenser;
        this.stock = new long[prices.length];
        this.funds = new long[0];
        this.reserved = new boolean[prices.length];
    }

    public synchronized void restock(int product, int quantity) {
        if (product < 0 || product >= prices.length || quantity < 0) {
            throw new IllegalArgumentException("Invalid product or negative quantity");
        }
        synchronized (lock) {
            stock[product] += quantity;
            // Check for overflow
            if (stock[product] < 0) {
                throw new ArithmeticException("Arithmetic overflow");
            }
        }
    }

    public synchronized void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Invalid amount");
        }
        synchronized (lock) {
            funds = Arrays.copyOf(funds, funds.length + 1);
            funds[funds.length - 1] = amount;
        }
    }

    public synchronized boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0 || Arrays.stream(quantities).anyMatch(q -> q < 0)) {
            throw new IllegalArgumentException("Invalid transaction ID or negative quantity");
        }
        synchronized (lock) {
            if (reserved[transactionId]) {
                throw new IllegalStateException("Transaction already reserved");
            }
            long totalCost = 0;
            for (int i = 0; i < quantities.length; i++) {
                if (quantities[i] > stock[i]) {
                    return false; // Insufficient stock
                }
                totalCost += prices[i] * quantities[i];
            }
            if (totalCost > Arrays.stream(funds).asLongStream().sum()) {
                return false; // Insufficient funds
            }
            reserved[transactionId] = true;
            for (int i = 0; i < quantities.length; i++) {
                stock[i] -= quantities[i];
            }
        }
        boolean result = dispenser.dispense(transactionId, Arrays.copyOf(quantities, quantities.length));
        synchronized (lock) {
            if (!result) {
                for (int i = 0; i < quantities.length; i++) {
                    stock[i] += quantities[i];
                }
            } else {
                // Remove the transaction from funds
                long[] newFunds = new long[funds.length - 1];
                System.arraycopy(funds, 0, newFunds, 0, transactionId);
                System.arraycopy(funds, transactionId + 1, newFunds, transactionId, funds.length - transactionId - 1);
                funds = newFunds;
            }
        }
        return result;
    }

    public synchronized boolean cancel(long transactionId) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("Invalid transaction ID");
        }
        synchronized (lock) {
            if (!reserved[transactionId]) {
                return false; // Transaction not reserved
            }
            for (int i = 0; i < quantities.length; i++) {
                stock[i] += quantities[i];
            }
            reserved[transactionId] = false;
        }
        return true;
    }

    public synchronized long[] snapshot() {
        long[] snapshotFunds = funds.clone();
        boolean[] snapshotReserved = reserved.clone();
        long[] snapshotStock = stock.clone();
        return new long[] {Arrays.stream(snapshotFunds).sum(), Arrays.stream(snapshotStock).sum()};
    }

    public interface Dispenser {
        boolean dispense(long transactionId, int[] quantities);
    }
}

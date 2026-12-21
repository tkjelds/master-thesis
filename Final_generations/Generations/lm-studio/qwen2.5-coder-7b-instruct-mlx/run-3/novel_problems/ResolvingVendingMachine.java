@ResolvingVendingMachine.ThreadSafe
public class ResolvingVendingMachine {
    @interface ThreadSafe {}

    private final int[] prices;
    private long funds;
    private final Dispenser dispenser;
    private final TransactionManager transactionManager;

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        this.prices = prices.clone();
        this.dispenser = dispenser;
        this.transactionManager = new TransactionManager();
    }

    public synchronized void restock(int product, int quantity) {
        if (product < 0 || product >= prices.length || quantity < 0) {
            throw new IllegalArgumentException("Invalid product or negative quantity");
        }
        // Implement restock logic here
    }

    public synchronized boolean insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Invalid amount");
        }
        funds += amount;
        return true; // Implement logic to handle partial transactions
    }

    public synchronized boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionManager.isTransactionActive(transactionId)) {
            throw new IllegalArgumentException("Duplicate transaction ID");
        }
        if (!validateQuantities(quantities)) {
            throw new IllegalArgumentException("Invalid bundle quantities");
        }
        if (!reserveResources(transactionId, quantities)) {
            return false;
        }
        try {
            boolean dispensed = dispenser.dispense(transactionId, quantities.clone());
            if (dispensed) {
                commitTransaction(transactionId);
            } else {
                cancelTransaction(transactionId);
            }
            return dispensed;
        } catch (RuntimeException e) {
            cancelTransaction(transactionId);
            throw e;
        }
    }

    public synchronized boolean cancel(long transactionId) {
        if (!transactionManager.isTransactionActive(transactionId)) {
            return false;
        }
        cancelTransaction(transactionId);
        return true;
    }

    public synchronized Snapshot snapshot() {
        return new Snapshot(prices.clone(), funds, transactionManager.getTransactionStatuses());
    }

    private boolean validateQuantities(int[] quantities) {
        for (int quantity : quantities) {
            if (quantity < 0) {
                return false;
            }
        }
        for (int i = 0; i < quantities.length; i++) {
            if (quantities[i] == 0 && prices[i] != 0) {
                return false;
            }
        }
        return true;
    }

    private boolean reserveResources(long transactionId, int[] quantities) {
        // Implement logic to reserve resources here
        return true; // Placeholder return value
    }

    private void commitTransaction(long transactionId) {
        for (int i = 0; i < prices.length; i++) {
            funds -= prices[i] * quantities[i];
        }
        transactionManager.completeTransaction(transactionId);
    }

    private void cancelTransaction(long transactionId) {
        // Implement logic to cancel transaction here
        transactionManager.abortTransaction(transactionId);
    }

    private static class TransactionManager {
        // Implement logic to manage transactions here
    }

    public interface Dispenser {
        boolean dispense(long transactionId, int[] quantities);
    }

    public static class Snapshot {
        private final int[] prices;
        private final long funds;
        private final Map<Long, TransactionStatus> transactionStatuses;

        public Snapshot(int[] prices, long funds, Map<Long, TransactionStatus> transactionStatuses) {
            this.prices = prices;
            this.funds = funds;
            this.transactionStatuses = transactionStatuses;
        }

        // Getters for prices, funds, and transaction statuses
    }

    public static enum TransactionStatus {
        ACTIVE,
        COMMITTED,
        ABORTED
    }
}

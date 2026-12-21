@ResolvingVendingMachine.ThreadSafe
public class ResolvingVendingMachine {
    @interface ThreadSafe {}

    private final int[] prices;
    private final long[] stock;
    private final long funds;
    private final Transaction[] transactions;

    public ResolvingVendingMachine(int[] prices) {
        this.prices = prices;
        this.stock = new long[prices.length];
        this.funds = 0;
        this.transactions = new Transaction[1000]; // Assuming up to 1000 concurrent transactions
    }

    public synchronized void restock(int product, int quantity) {
        if (product < 0 || product >= prices.length) {
            throw new IllegalArgumentException("Invalid product");
        }
        if (quantity < 0) {
            throw new IllegalArgumentException("Invalid quantity");
        }

        stock[product] += quantity;
    }

    public synchronized boolean insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Invalid amount");
        }

        funds += amount;
        return true;
    }

    public synchronized boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("Invalid transaction ID");
        }
        if (transactions[transactionId] != null) {
            throw new IllegalArgumentException("Duplicate transaction ID");
        }

        if (!validateQuantities(quantities)) {
            return false;
        }

        Transaction transaction = new Transaction(transactionId, quantities);
        if (!validateFunds(transaction)) {
            return false;
        }

        transactions[transactionId] = transaction;
        boolean dispenseResult = true;
        try {
            dispenseResult = dispense(transactionId, quantities);
        } catch (RuntimeException e) {
            rollback(transactionId);
            throw e;
        }

        if (dispenseResult) {
            commit(transactionId);
        } else {
            rollback(transactionId);
        }

        return dispenseResult;
    }

    public synchronized boolean cancel(long transactionId) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("Invalid transaction ID");
        }

        Transaction transaction = transactions[transactionId];
        if (transaction != null) {
            rollback(transactionId);
            return true;
        }

        return false;
    }

    public synchronized Snapshot snapshot() {
        long[] stockSnapshot = new long[stock.length];
        System.arraycopy(stock, 0, stockSnapshot, 0, stock.length);
        return new Snapshot(prices, stockSnapshot, funds, transactions);
    }

    private boolean validateQuantities(int[] quantities) {
        for (int quantity : quantities) {
            if (quantity < 0) {
                return false;
            }
        }

        for (int i = 0; i < quantities.length; i++) {
            if (quantities[i] > 0 && stock[i] < quantities[i]) {
                return false;
            }
        }

        return true;
    }

    private boolean validateFunds(Transaction transaction) {
        long totalCost = calculateTotalCost(transaction.quantities);
        return funds >= totalCost;
    }

    private void commit(long transactionId) {
        Transaction transaction = transactions[transactionId];
        for (int i = 0; i < transaction.quantities.length; i++) {
            stock[i] -= transaction.quantities[i];
            funds += transaction.quantities[i] * prices[i];
        }
    }

    private void rollback(long transactionId) {
        Transaction transaction = transactions[transactionId];
        for (int i = 0; i < transaction.quantities.length; i++) {
            stock[i] += transaction.quantities[i];
        }
    }

    private boolean dispense(long transactionId, int[] quantities) {
        // Simulate external dispenser
        return true;
    }

    private long calculateTotalCost(int[] quantities) {
        long total = 0;
        for (int i = 0; i < quantities.length; i++) {
            total += prices[i] * quantities[i];
        }
        return total;
    }

    private static class Transaction {
        final long id;
        final int[] quantities;

        public Transaction(long id, int[] quantities) {
            this.id = id;
            this.quantities = quantities;
        }
    }

    public static class Snapshot {
        private final int[] prices;
        private final long[] stock;
        private final long funds;
        private final Transaction[] transactions;

        public Snapshot(int[] prices, long[] stock, long funds, Transaction[] transactions) {
            this.prices = prices;
            this.stock = stock;
            this.funds = funds;
            this.transactions = transactions;
        }

        public int[] getPrices() {
            return prices;
        }

        public long[] getStock() {
            return stock;
        }

        public long getFunds() {
            return funds;
        }

        public Transaction[] getTransactions() {
            return transactions;
        }
    }
}

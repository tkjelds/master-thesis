@ResolvingVendingMachine.ThreadSafe
public final class ResolvingVendingMachine {
    @interface ThreadSafe {}

    public interface Dispenser {
        boolean dispense(long transactionId, int[] quantities);
    }

    public enum TransactionStatus {
        PENDING,
        COMMITTED,
        ROLLED_BACK,
        CANCELLED,
        UNAVAILABLE
    }

    public static final class Snapshot {
        private final int[] availableStock;
        private final long availableFunds;
        private final long[] transactionIds;
        private final TransactionStatus[] transactionStatuses;

        private Snapshot(int[] availableStock, long availableFunds,
                         long[] transactionIds, TransactionStatus[] transactionStatuses) {
            this.availableStock = copy(availableStock);
            this.availableFunds = availableFunds;
            this.transactionIds = copy(transactionIds);
            this.transactionStatuses = copy(transactionStatuses);
        }

        public int[] availableStock() {
            return copy(availableStock);
        }

        public long availableFunds() {
            return availableFunds;
        }

        public long[] transactionIds() {
            return copy(transactionIds);
        }

        public TransactionStatus[] transactionStatuses() {
            return copy(transactionStatuses);
        }

        public TransactionStatus statusOf(long transactionId) {
            for (int i = 0; i < transactionIds.length; i++) {
                if (transactionIds[i] == transactionId) {
                    return transactionStatuses[i];
                }
            }
            return null;
        }
    }

    private static final class Transaction {
        final long id;
        final int[] quantities;
        final long price;
        TransactionStatus status;

        Transaction(long id, int[] quantities, long price, TransactionStatus status) {
            this.id = id;
            this.quantities = quantities;
            this.price = price;
            this.status = status;
        }
    }

    private final Object stateLock = new Object();
    private final int[] prices;
    private final int[] availableStock;
    private final long[] reservedStock;
    private final Dispenser dispenser;

    private long availableFunds;
    private long reservedFunds;
    private Transaction[] transactions = new Transaction[8];
    private int transactionCount;

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null) {
            throw new IllegalArgumentException("prices must not be null");
        }
        if (dispenser == null) {
            throw new IllegalArgumentException("dispenser must not be null");
        }

        this.prices = copy(prices);
        for (int price : this.prices) {
            if (price < 0) {
                throw new IllegalArgumentException("prices must be nonnegative");
            }
        }

        this.dispenser = dispenser;
        this.availableStock = new int[prices.length];
        this.reservedStock = new long[prices.length];
    }

    public ResolvingVendingMachine(Dispenser dispenser, int[] prices) {
        this(prices, dispenser);
    }

    public void restock(int product, int quantity) {
        if (quantity < 0) {
            throw new IllegalArgumentException("quantity must be nonnegative");
        }

        synchronized (stateLock) {
            checkProduct(product);
            long totalStock = (long) availableStock[product] + reservedStock[product];
            if ((long) quantity > Integer.MAX_VALUE - totalStock) {
                throw new ArithmeticException("stock overflow");
            }
            availableStock[product] += quantity;
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("amount must be nonnegative");
        }

        synchronized (stateLock) {
            long totalFunds = availableFunds + reservedFunds;
            if (amount > Long.MAX_VALUE - totalFunds) {
                throw new ArithmeticException("funds overflow");
            }
            availableFunds += amount;
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("transactionId must be positive");
        }
        if (quantities == null || quantities.length != prices.length) {
            throw new IllegalArgumentException("bundle must contain one quantity per product");
        }

        int[] bundle = copy(quantities);
        boolean hasPositiveQuantity = false;
        long cost = 0;
        for (int i = 0; i < bundle.length; i++) {
            if (bundle[i] < 0) {
                throw new IllegalArgumentException("quantities must be nonnegative");
            }
            if (bundle[i] > 0) {
                hasPositiveQuantity = true;
            }
            long itemCost = (long) prices[i] * bundle[i];
            if (itemCost > Long.MAX_VALUE - cost) {
                throw new ArithmeticException("bundle price overflow");
            }
            cost += itemCost;
        }
        if (!hasPositiveQuantity) {
            throw new IllegalArgumentException("bundle must contain a positive quantity");
        }

        Transaction transaction;
        synchronized (stateLock) {
            if (findTransaction(transactionId) != null) {
                throw new IllegalArgumentException("transactionId has already been used");
            }
            ensureTransactionCapacity();

            boolean available = cost <= availableFunds;
            for (int i = 0; i < bundle.length && available; i++) {
                if (bundle[i] > availableStock[i]) {
                    available = false;
                }
            }

            if (!available) {
                transactions[transactionCount++] =
                        new Transaction(transactionId, bundle, cost, TransactionStatus.UNAVAILABLE);
                return false;
            }

            transaction = new Transaction(transactionId, bundle, cost, TransactionStatus.PENDING);
            transactions[transactionCount++] = transaction;

            for (int i = 0; i < bundle.length; i++) {
                availableStock[i] -= bundle[i];
                reservedStock[i] += bundle[i];
            }
            availableFunds -= cost;
            reservedFunds += cost;
        }

        boolean dispensed;
        try {
            dispensed = dispenser.dispense(transactionId, copy(bundle));
        } catch (RuntimeException exception) {
            synchronized (stateLock) {
                if (transaction.status == TransactionStatus.PENDING) {
                    rollback(transaction, TransactionStatus.ROLLED_BACK);
                }
            }
            throw exception;
        }

        synchronized (stateLock) {
            if (transaction.status != TransactionStatus.PENDING) {
                return false;
            }

            if (dispensed) {
                releaseReservation(transaction);
                transaction.status = TransactionStatus.COMMITTED;
                return true;
            }

            rollback(transaction, TransactionStatus.ROLLED_BACK);
            return false;
        }
    }

    public boolean cancel(long transactionId) {
        synchronized (stateLock) {
            Transaction transaction = findTransaction(transactionId);
            if (transaction == null || transaction.status != TransactionStatus.PENDING) {
                return false;
            }
            rollback(transaction, TransactionStatus.CANCELLED);
            return true;
        }
    }

    public Snapshot snapshot() {
        synchronized (stateLock) {
            long[] ids = new long[transactionCount];
            TransactionStatus[] statuses = new TransactionStatus[transactionCount];
            for (int i = 0; i < transactionCount; i++) {
                ids[i] = transactions[i].id;
                statuses[i] = transactions[i].status;
            }
            return new Snapshot(availableStock, availableFunds, ids, statuses);
        }
    }

    private void checkProduct(int product) {
        if (product < 0 || product >= prices.length) {
            throw new IllegalArgumentException("invalid product index");
        }
    }

    private Transaction findTransaction(long transactionId) {
        for (int i = 0; i < transactionCount; i++) {
            if (transactions[i].id == transactionId) {
                return transactions[i];
            }
        }
        return null;
    }

    private void ensureTransactionCapacity() {
        if (transactionCount < transactions.length) {
            return;
        }
        int newLength = transactions.length == 0 ? 1 : transactions.length * 2;
        if (newLength < transactions.length) {
            throw new OutOfMemoryError("too many transactions");
        }
        Transaction[] expanded = new Transaction[newLength];
        for (int i = 0; i < transactionCount; i++) {
            expanded[i] = transactions[i];
        }
        transactions = expanded;
    }

    private void releaseReservation(Transaction transaction) {
        for (int i = 0; i < transaction.quantities.length; i++) {
            reservedStock[i] -= transaction.quantities[i];
        }
        reservedFunds -= transaction.price;
    }

    private void rollback(Transaction transaction, TransactionStatus finalStatus) {
        for (int i = 0; i < transaction.quantities.length; i++) {
            int quantity = transaction.quantities[i];
            reservedStock[i] -= quantity;
            availableStock[i] += quantity;
        }
        reservedFunds -= transaction.price;
        availableFunds += transaction.price;
        transaction.status = finalStatus;
    }

    private static int[] copy(int[] source) {
        int[] result = new int[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static long[] copy(long[] source) {
        long[] result = new long[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static TransactionStatus[] copy(TransactionStatus[] source) {
        TransactionStatus[] result = new TransactionStatus[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }
}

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
        private final long[] availableStock;
        private final long availableFunds;
        private final long[] transactionIds;
        private final TransactionStatus[] transactionStatuses;

        private Snapshot(long[] availableStock, long availableFunds,
                         long[] transactionIds, TransactionStatus[] transactionStatuses) {
            this.availableStock = availableStock;
            this.availableFunds = availableFunds;
            this.transactionIds = transactionIds;
            this.transactionStatuses = transactionStatuses;
        }

        public long[] getAvailableStock() {
            return availableStock.clone();
        }

        public long getAvailableFunds() {
            return availableFunds;
        }

        public long[] getTransactionIds() {
            return transactionIds.clone();
        }

        public TransactionStatus[] getTransactionStatuses() {
            return transactionStatuses.clone();
        }

        public int getTransactionCount() {
            return transactionIds.length;
        }
    }

    private static final class Transaction {
        private final long id;
        private final int[] quantities;
        private final long price;
        private TransactionStatus status;

        private Transaction(long id, int[] quantities, long price) {
            this.id = id;
            this.quantities = quantities;
            this.price = price;
            this.status = TransactionStatus.PENDING;
        }
    }

    private final Object stateLock = new Object();
    private final int[] prices;
    private final long[] availableStock;
    private final Dispenser dispenser;
    private long availableFunds;
    private long reservedFunds;
    private final long[] reservedStock;

    private Transaction[] transactions = new Transaction[16];
    private int transactionCount;

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null) {
            throw new IllegalArgumentException("prices must not be null");
        }
        if (dispenser == null) {
            throw new IllegalArgumentException("dispenser must not be null");
        }

        this.prices = prices.clone();
        for (int price : this.prices) {
            if (price < 0) {
                throw new IllegalArgumentException("prices must be nonnegative");
            }
        }

        this.dispenser = dispenser;
        this.availableStock = new long[this.prices.length];
        this.reservedStock = new long[this.prices.length];
    }

    public void restock(int product, int quantity) {
        if (product < 0 || product >= prices.length) {
            throw new IndexOutOfBoundsException("product index out of range");
        }
        if (quantity < 0) {
            throw new IllegalArgumentException("quantity must be nonnegative");
        }

        synchronized (stateLock) {
            long committedAndReserved = availableStock[product] + reservedStock[product];
            if ((long) quantity > Long.MAX_VALUE - committedAndReserved) {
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
            long committedAndReserved = availableFunds + reservedFunds;
            if (amount > Long.MAX_VALUE - committedAndReserved) {
                throw new ArithmeticException("funds overflow");
            }
            availableFunds += amount;
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("transaction ID must be positive");
        }
        if (quantities == null || quantities.length != prices.length) {
            throw new IllegalArgumentException("bundle must contain one quantity per product");
        }

        int[] bundle = quantities.clone();
        boolean containsProduct = false;
        long totalPrice = 0;
        for (int i = 0; i < bundle.length; i++) {
            int quantity = bundle[i];
            if (quantity < 0) {
                throw new IllegalArgumentException("quantities must be nonnegative");
            }
            if (quantity > 0) {
                containsProduct = true;
            }

            long unitPrice = prices[i];
            if (unitPrice != 0 && (long) quantity > Long.MAX_VALUE / unitPrice) {
                throw new ArithmeticException("price overflow");
            }
            long itemPrice = (long) quantity * unitPrice;
            if (itemPrice > Long.MAX_VALUE - totalPrice) {
                throw new ArithmeticException("price overflow");
            }
            totalPrice += itemPrice;
        }
        if (!containsProduct) {
            throw new IllegalArgumentException("bundle must contain a positive quantity");
        }

        Transaction transaction = new Transaction(transactionId, bundle, totalPrice);
        synchronized (stateLock) {
            if (findTransaction(transactionId) != null) {
                throw new IllegalArgumentException("transaction ID has already been used");
            }
            ensureTransactionCapacity();
            insertTransaction(transaction);

            if (availableFunds < totalPrice) {
                transaction.status = TransactionStatus.UNAVAILABLE;
                return false;
            }
            for (int i = 0; i < bundle.length; i++) {
                if (availableStock[i] < bundle[i]) {
                    transaction.status = TransactionStatus.UNAVAILABLE;
                    return false;
                }
            }

            availableFunds -= totalPrice;
            reservedFunds += totalPrice;
            for (int i = 0; i < bundle.length; i++) {
                availableStock[i] -= bundle[i];
                reservedStock[i] += bundle[i];
            }
        }

        boolean dispensed;
        try {
            dispensed = dispenser.dispense(transactionId, bundle.clone());
        } catch (RuntimeException exception) {
            synchronized (stateLock) {
                if (transaction.status == TransactionStatus.PENDING) {
                    rollback(transaction);
                    transaction.status = TransactionStatus.ROLLED_BACK;
                }
            }
            throw exception;
        }

        synchronized (stateLock) {
            if (transaction.status != TransactionStatus.PENDING) {
                return false;
            }
            if (!dispensed) {
                rollback(transaction);
                transaction.status = TransactionStatus.ROLLED_BACK;
                return false;
            }

            reservedFunds -= transaction.price;
            for (int i = 0; i < bundle.length; i++) {
                reservedStock[i] -= bundle[i];
            }
            transaction.status = TransactionStatus.COMMITTED;
            return true;
        }
    }

    public boolean cancel(long transactionId) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("transaction ID must be positive");
        }

        synchronized (stateLock) {
            Transaction transaction = findTransaction(transactionId);
            if (transaction == null || transaction.status != TransactionStatus.PENDING) {
                return false;
            }
            rollback(transaction);
            transaction.status = TransactionStatus.CANCELLED;
            return true;
        }
    }

    public Snapshot snapshot() {
        synchronized (stateLock) {
            long[] stockCopy = availableStock.clone();
            long[] ids = new long[transactionCount];
            TransactionStatus[] statuses = new TransactionStatus[transactionCount];
            int index = 0;
            for (Transaction transaction : transactions) {
                if (transaction != null) {
                    ids[index] = transaction.id;
                    statuses[index] = transaction.status;
                    index++;
                }
            }
            return new Snapshot(stockCopy, availableFunds, ids, statuses);
        }
    }

    private void rollback(Transaction transaction) {
        reservedFunds -= transaction.price;
        availableFunds += transaction.price;
        for (int i = 0; i < transaction.quantities.length; i++) {
            int quantity = transaction.quantities[i];
            reservedStock[i] -= quantity;
            availableStock[i] += quantity;
        }
    }

    private Transaction findTransaction(long id) {
        int mask = transactions.length - 1;
        int index = hash(id) & mask;
        while (transactions[index] != null) {
            if (transactions[index].id == id) {
                return transactions[index];
            }
            index = (index + 1) & mask;
        }
        return null;
    }

    private void insertTransaction(Transaction transaction) {
        int mask = transactions.length - 1;
        int index = hash(transaction.id) & mask;
        while (transactions[index] != null) {
            index = (index + 1) & mask;
        }
        transactions[index] = transaction;
        transactionCount++;
    }

    private void ensureTransactionCapacity() {
        if (transactionCount < transactions.length / 2) {
            return;
        }
        if (transactions.length > Integer.MAX_VALUE / 2) {
            throw new IllegalStateException("transaction registry is full");
        }

        Transaction[] expanded = new Transaction[transactions.length * 2];
        for (Transaction transaction : transactions) {
            if (transaction != null) {
                int mask = expanded.length - 1;
                int index = hash(transaction.id) & mask;
                while (expanded[index] != null) {
                    index = (index + 1) & mask;
                }
                expanded[index] = transaction;
            }
        }
        transactions = expanded;
    }

    private static int hash(long id) {
        long value = id;
        value ^= value >>> 33;
        value *= 0xff51afd7ed558ccdL;
        value ^= value >>> 33;
        value *= 0xc4ceb9fe1a85ec53L;
        value ^= value >>> 33;
        return (int) value;
    }
}

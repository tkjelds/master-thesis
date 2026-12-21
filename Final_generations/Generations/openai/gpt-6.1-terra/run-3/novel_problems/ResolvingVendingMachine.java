@ResolvingVendingMachine.ThreadSafe
public class ResolvingVendingMachine {
    @interface ThreadSafe {}

    public interface Dispenser {
        boolean dispense(long transactionId, int[] quantities);
    }

    public enum Status {
        PENDING,
        COMMITTED,
        FAILED,
        CANCELLED
    }

    public static final class TransactionStatus {
        public final long transactionId;
        public final Status status;

        private TransactionStatus(long transactionId, Status status) {
            this.transactionId = transactionId;
            this.status = status;
        }
    }

    public static final class Snapshot {
        public final long[] availableStock;
        public final long availableFunds;
        public final TransactionStatus[] transactions;

        private Snapshot(long[] availableStock, long availableFunds,
                         TransactionStatus[] transactions) {
            this.availableStock = availableStock;
            this.availableFunds = availableFunds;
            this.transactions = transactions;
        }
    }

    private static final class Transaction {
        final long id;
        final long price;
        int[] quantities;
        Status status;
        Transaction next;

        Transaction(long id, long price, int[] quantities) {
            this.id = id;
            this.price = price;
            this.quantities = quantities;
            this.status = Status.PENDING;
        }
    }

    private final Object stateMonitor = new Object();
    private final int[] prices;
    private final Dispenser dispenser;

    private final long[] availableStock;
    // Totals include resources currently reserved by pending transactions.
    private final long[] totalStock;
    private long availableFunds;
    private long totalFunds;

    private Transaction[] transactions = new Transaction[16];
    private int transactionCount;

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null || dispenser == null) {
            throw new IllegalArgumentException("Prices and dispenser are required");
        }

        int[] copiedPrices = prices.clone();
        for (int i = 0; i < copiedPrices.length; i++) {
            if (copiedPrices[i] < 0) {
                throw new IllegalArgumentException("Prices must be nonnegative");
            }
        }

        this.prices = copiedPrices;
        this.dispenser = dispenser;
        this.availableStock = new long[copiedPrices.length];
        this.totalStock = new long[copiedPrices.length];
    }

    public void restock(int product, int quantity) {
        if (product < 0 || product >= prices.length || quantity < 0) {
            throw new IllegalArgumentException("Invalid product or quantity");
        }

        synchronized (stateMonitor) {
            if (totalStock[product] > Long.MAX_VALUE - quantity) {
                throw new ArithmeticException("Stock overflow");
            }
            totalStock[product] += quantity;
            availableStock[product] += quantity;
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Amount must be nonnegative");
        }

        synchronized (stateMonitor) {
            if (totalFunds > Long.MAX_VALUE - amount) {
                throw new ArithmeticException("Funds overflow");
            }
            totalFunds += amount;
            availableFunds += amount;
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0 || quantities == null
                || quantities.length != prices.length) {
            throw new IllegalArgumentException("Invalid transaction or bundle");
        }

        int[] reservation = quantities.clone();
        boolean positive = false;
        long price = 0;

        for (int i = 0; i < reservation.length; i++) {
            int quantity = reservation[i];
            if (quantity < 0) {
                throw new IllegalArgumentException("Quantities must be nonnegative");
            }
            if (quantity > 0) {
                positive = true;
            }

            long itemPrice = (long) prices[i] * quantity;
            if (price > Long.MAX_VALUE - itemPrice) {
                throw new ArithmeticException("Bundle price overflow");
            }
            price += itemPrice;
        }

        if (!positive) {
            throw new IllegalArgumentException("Bundle must not be empty");
        }

        // Allocate the callback copy before registering the reservation.
        int[] callbackQuantities = reservation.clone();
        Transaction transaction = new Transaction(transactionId, price, reservation);

        synchronized (stateMonitor) {
            if (findTransaction(transactionId) != null) {
                throw new IllegalArgumentException("Transaction ID already used");
            }
            if (transactionCount == Integer.MAX_VALUE) {
                throw new IllegalStateException("Too many transactions");
            }

            boolean available = availableFunds >= price;
            for (int i = 0; i < reservation.length && available; i++) {
                if (availableStock[i] < reservation[i]) {
                    available = false;
                }
            }

            ensureTransactionCapacity();
            if (!available) {
                transaction.status = Status.FAILED;
                transaction.quantities = null;
                addTransaction(transaction);
                return false;
            }

            addTransaction(transaction);
            availableFunds -= price;
            for (int i = 0; i < reservation.length; i++) {
                availableStock[i] -= reservation[i];
            }
        }

        final boolean dispensed;
        try {
            dispensed = dispenser.dispense(transactionId, callbackQuantities);
        } catch (RuntimeException exception) {
            failPendingTransaction(transaction);
            throw exception;
        } catch (Error error) {
            failPendingTransaction(transaction);
            throw error;
        }

        synchronized (stateMonitor) {
            if (transaction.status != Status.PENDING) {
                return false;
            }

            if (!dispensed) {
                rollback(transaction, Status.FAILED);
                return false;
            }

            totalFunds -= transaction.price;
            for (int i = 0; i < transaction.quantities.length; i++) {
                totalStock[i] -= transaction.quantities[i];
            }
            transaction.quantities = null;
            transaction.status = Status.COMMITTED;
            return true;
        }
    }

    public boolean cancel(long transactionId) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("Transaction ID must be positive");
        }

        synchronized (stateMonitor) {
            Transaction transaction = findTransaction(transactionId);
            if (transaction == null || transaction.status != Status.PENDING) {
                return false;
            }
            rollback(transaction, Status.CANCELLED);
            return true;
        }
    }

    public Snapshot snapshot() {
        synchronized (stateMonitor) {
            long[] stockCopy = availableStock.clone();
            TransactionStatus[] statusCopy = new TransactionStatus[transactionCount];
            int index = 0;

            for (int i = 0; i < transactions.length; i++) {
                for (Transaction current = transactions[i];
                     current != null; current = current.next) {
                    statusCopy[index++] =
                            new TransactionStatus(current.id, current.status);
                }
            }

            return new Snapshot(stockCopy, availableFunds, statusCopy);
        }
    }

    private void failPendingTransaction(Transaction transaction) {
        synchronized (stateMonitor) {
            if (transaction.status == Status.PENDING) {
                rollback(transaction, Status.FAILED);
            }
        }
    }

    // Called only while holding stateMonitor.
    private void rollback(Transaction transaction, Status finalStatus) {
        availableFunds += transaction.price;
        for (int i = 0; i < transaction.quantities.length; i++) {
            availableStock[i] += transaction.quantities[i];
        }
        transaction.quantities = null;
        transaction.status = finalStatus;
    }

    // The following transaction-table helpers require stateMonitor.
    private Transaction findTransaction(long id) {
        int bucket = bucketIndex(id, transactions.length);
        for (Transaction current = transactions[bucket];
             current != null; current = current.next) {
            if (current.id == id) {
                return current;
            }
        }
        return null;
    }

    private void addTransaction(Transaction transaction) {
        int bucket = bucketIndex(transaction.id, transactions.length);
        transaction.next = transactions[bucket];
        transactions[bucket] = transaction;
        transactionCount++;
    }

    private void ensureTransactionCapacity() {
        int oldLength = transactions.length;
        if (oldLength >= (1 << 30)
                || transactionCount < oldLength - oldLength / 4) {
            return;
        }

        Transaction[] expanded = new Transaction[oldLength * 2];
        for (int i = 0; i < oldLength; i++) {
            Transaction current = transactions[i];
            while (current != null) {
                Transaction next = current.next;
                int bucket = bucketIndex(current.id, expanded.length);
                current.next = expanded[bucket];
                expanded[bucket] = current;
                current = next;
            }
        }
        transactions = expanded;
    }

    private static int bucketIndex(long id, int capacity) {
        long mixed = id;
        mixed ^= mixed >>> 33;
        mixed *= 0xff51afd7ed558ccdL;
        mixed ^= mixed >>> 33;
        mixed *= 0xc4ceb9fe1a85ec53L;
        mixed ^= mixed >>> 33;
        return ((int) mixed) & (capacity - 1);
    }
}

@ResolvingVendingMachine.ThreadSafe
public final class ResolvingVendingMachine {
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
        public final int[] availableStock;
        public final long availableFunds;
        public final TransactionStatus[] transactions;

        private Snapshot(int[] availableStock, long availableFunds,
                         TransactionStatus[] transactions) {
            this.availableStock = availableStock;
            this.availableFunds = availableFunds;
            this.transactions = transactions;
        }
    }

    private static final int STRIPES = 16;
    private static final int FUNDS_LOCK = STRIPES;

    private static final class Transaction {
        final long id;
        final int[] quantities;
        final long price;
        final int resourceMask;
        Status status;
        Transaction next;

        Transaction(long id, int[] quantities, long price, int resourceMask) {
            this.id = id;
            this.quantities = quantities;
            this.price = price;
            this.resourceMask = resourceMask;
            this.status = Status.PENDING;
        }
    }

    private final int[] prices;
    private final int[] availableStock;
    private final int[] reservedStock;
    private long availableFunds;
    private long reservedFunds;
    private final Dispenser dispenser;

    private final Object[] transactionLocks;
    private final Transaction[] transactions;
    private final Object[] resourceLocks;

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null || dispenser == null) {
            throw new IllegalArgumentException("Prices and dispenser are required");
        }

        int[] copiedPrices = prices.clone();
        for (int i = 0; i < copiedPrices.length; i++) {
            if (copiedPrices[i] < 0) {
                throw new IllegalArgumentException("Negative price");
            }
        }

        this.prices = copiedPrices;
        this.dispenser = dispenser;
        this.availableStock = new int[copiedPrices.length];
        this.reservedStock = new int[copiedPrices.length];

        this.transactionLocks = new Object[STRIPES];
        this.transactions = new Transaction[STRIPES];
        this.resourceLocks = new Object[STRIPES + 1];

        for (int i = 0; i < STRIPES; i++) {
            transactionLocks[i] = new Object();
        }
        for (int i = 0; i < resourceLocks.length; i++) {
            resourceLocks[i] = new Object();
        }
    }

    public void restock(int product, int quantity) {
        if (product < 0 || product >= prices.length || quantity < 0) {
            throw new IllegalArgumentException("Invalid product or quantity");
        }

        synchronized (resourceLocks[product & (STRIPES - 1)]) {
            if (quantity > Integer.MAX_VALUE
                    - availableStock[product] - reservedStock[product]) {
                throw new IllegalArgumentException("Stock overflow");
            }
            availableStock[product] += quantity;
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Negative amount");
        }

        synchronized (resourceLocks[FUNDS_LOCK]) {
            if (amount > Long.MAX_VALUE - availableFunds - reservedFunds) {
                throw new IllegalArgumentException("Funds overflow");
            }
            availableFunds += amount;
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0 || quantities == null
                || quantities.length != prices.length) {
            throw new IllegalArgumentException("Invalid transaction or bundle");
        }

        int[] bundle = quantities.clone();
        long price = 0;
        int mask = 0;
        boolean nonempty = false;

        for (int i = 0; i < bundle.length; i++) {
            int quantity = bundle[i];
            if (quantity < 0) {
                throw new IllegalArgumentException("Negative quantity");
            }
            if (quantity != 0) {
                nonempty = true;
                mask |= 1 << (i & (STRIPES - 1));
            }

            long itemPrice = (long) prices[i] * quantity;
            if (itemPrice > Long.MAX_VALUE - price) {
                throw new IllegalArgumentException("Bundle price overflow");
            }
            price += itemPrice;
        }

        if (!nonempty) {
            throw new IllegalArgumentException("Empty bundle");
        }

        int stripe = transactionStripe(transactionId);
        Transaction transaction;

        synchronized (transactionLocks[stripe]) {
            if (findTransaction(stripe, transactionId) != null) {
                throw new IllegalArgumentException("Duplicate transaction ID");
            }

            transaction = new Transaction(transactionId, bundle, price, mask);
            transaction.next = transactions[stripe];
            transactions[stripe] = transaction;

            if (!reserveWithLocks(transaction, 0)) {
                return false;
            }
        }

        boolean dispensed;
        try {
            dispensed = dispenser.dispense(transactionId, bundle.clone());
        } catch (RuntimeException exception) {
            resolve(transaction, false);
            throw exception;
        } catch (Error error) {
            resolve(transaction, false);
            throw error;
        }

        return resolve(transaction, dispensed);
    }

    public boolean cancel(long transactionId) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("Invalid transaction ID");
        }

        int stripe = transactionStripe(transactionId);
        synchronized (transactionLocks[stripe]) {
            Transaction transaction = findTransaction(stripe, transactionId);
            if (transaction == null || transaction.status != Status.PENDING) {
                return false;
            }
            finishWithLocks(transaction, 0, Status.CANCELLED);
            return true;
        }
    }

    public Snapshot snapshot() {
        return snapshotWithTransactionLocks(0);
    }

    private int transactionStripe(long id) {
        long mixed = id ^ (id >>> 32);
        mixed ^= mixed >>> 16;
        return (int) mixed & (STRIPES - 1);
    }

    private Transaction findTransaction(int stripe, long id) {
        Transaction current = transactions[stripe];
        while (current != null) {
            if (current.id == id) {
                return current;
            }
            current = current.next;
        }
        return null;
    }

    private boolean reserveWithLocks(Transaction transaction, int stripe) {
        if (stripe == STRIPES) {
            synchronized (resourceLocks[FUNDS_LOCK]) {
                if (availableFunds < transaction.price) {
                    transaction.status = Status.FAILED;
                    return false;
                }

                for (int i = 0; i < transaction.quantities.length; i++) {
                    if (availableStock[i] < transaction.quantities[i]) {
                        transaction.status = Status.FAILED;
                        return false;
                    }
                }

                for (int i = 0; i < transaction.quantities.length; i++) {
                    int quantity = transaction.quantities[i];
                    if (quantity != 0) {
                        availableStock[i] -= quantity;
                        reservedStock[i] += quantity;
                    }
                }
                availableFunds -= transaction.price;
                reservedFunds += transaction.price;
                return true;
            }
        }

        if ((transaction.resourceMask & (1 << stripe)) == 0) {
            return reserveWithLocks(transaction, stripe + 1);
        }

        synchronized (resourceLocks[stripe]) {
            return reserveWithLocks(transaction, stripe + 1);
        }
    }

    private boolean resolve(Transaction transaction, boolean commit) {
        int stripe = transactionStripe(transaction.id);
        synchronized (transactionLocks[stripe]) {
            if (transaction.status != Status.PENDING) {
                return false;
            }

            Status result = commit ? Status.COMMITTED : Status.FAILED;
            finishWithLocks(transaction, 0, result);
            return commit;
        }
    }

    private void finishWithLocks(Transaction transaction, int stripe, Status result) {
        if (stripe == STRIPES) {
            synchronized (resourceLocks[FUNDS_LOCK]) {
                boolean rollback = result != Status.COMMITTED;
                for (int i = 0; i < transaction.quantities.length; i++) {
                    int quantity = transaction.quantities[i];
                    if (quantity != 0) {
                        reservedStock[i] -= quantity;
                        if (rollback) {
                            availableStock[i] += quantity;
                        }
                    }
                }
                reservedFunds -= transaction.price;
                if (rollback) {
                    availableFunds += transaction.price;
                }
                transaction.status = result;
            }
            return;
        }

        if ((transaction.resourceMask & (1 << stripe)) == 0) {
            finishWithLocks(transaction, stripe + 1, result);
            return;
        }

        synchronized (resourceLocks[stripe]) {
            finishWithLocks(transaction, stripe + 1, result);
        }
    }

    private Snapshot snapshotWithTransactionLocks(int stripe) {
        if (stripe == STRIPES) {
            return snapshotWithResourceLocks(0);
        }
        synchronized (transactionLocks[stripe]) {
            return snapshotWithTransactionLocks(stripe + 1);
        }
    }

    private Snapshot snapshotWithResourceLocks(int stripe) {
        if (stripe == resourceLocks.length) {
            int count = 0;
            for (int i = 0; i < STRIPES; i++) {
                for (Transaction current = transactions[i];
                     current != null; current = current.next) {
                    count++;
                }
            }

            TransactionStatus[] statuses = new TransactionStatus[count];
            int index = 0;
            for (int i = 0; i < STRIPES; i++) {
                for (Transaction current = transactions[i];
                     current != null; current = current.next) {
                    statuses[index++] = new TransactionStatus(current.id, current.status);
                }
            }

            return new Snapshot(availableStock.clone(), availableFunds, statuses);
        }

        synchronized (resourceLocks[stripe]) {
            return snapshotWithResourceLocks(stripe + 1);
        }
    }
}

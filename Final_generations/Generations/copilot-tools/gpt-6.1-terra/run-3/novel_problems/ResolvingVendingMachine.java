@ResolvingVendingMachine.ThreadSafe
public final class ResolvingVendingMachine {
    @interface ThreadSafe {}

    public interface Dispenser {
        boolean dispense(long transactionId, int[] quantities);
    }

    public enum Status {
        PENDING, COMMITTED, FAILED, CANCELLED
    }

    public static final class TransactionSnapshot {
        public final long transactionId;
        public final Status status;

        private TransactionSnapshot(long transactionId, Status status) {
            this.transactionId = transactionId;
            this.status = status;
        }
    }

    public static final class Snapshot {
        public final int[] availableStock;
        public final long availableFunds;
        public final TransactionSnapshot[] transactions;

        private Snapshot(int[] availableStock, long availableFunds,
                         TransactionSnapshot[] transactions) {
            this.availableStock = availableStock;
            this.availableFunds = availableFunds;
            this.transactions = transactions;
        }
    }

    private static final int BUCKET_COUNT = 64;

    private static final class Transaction {
        final long id;
        final int[] quantities;
        final long price;
        final Transaction next;
        Status status;

        Transaction(long id, int[] quantities, long price,
                    Status status, Transaction next) {
            this.id = id;
            this.quantities = quantities;
            this.price = price;
            this.status = status;
            this.next = next;
        }
    }

    private final int[] prices;
    private final int[] availableStock;
    private final int[] reservedStock;
    private long availableFunds;
    private long reservedFunds;
    private final Dispenser dispenser;
    private final Transaction[] transactions = new Transaction[BUCKET_COUNT];

    /*
     * Logical locks allow disjoint operations to proceed concurrently.
     * The monitor protects only lock acquisition and release.
     */
    private final Object lockMonitor = new Object();
    private final boolean[] locked;
    private final int fundsLock;
    private final int bucketLockStart;

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null || dispenser == null
                || prices.length > Integer.MAX_VALUE - BUCKET_COUNT - 1) {
            throw new IllegalArgumentException();
        }

        this.prices = prices.clone();
        for (int price : this.prices) {
            if (price < 0) {
                throw new IllegalArgumentException();
            }
        }

        this.dispenser = dispenser;
        this.availableStock = new int[prices.length];
        this.reservedStock = new int[prices.length];
        this.fundsLock = prices.length;
        this.bucketLockStart = prices.length + 1;
        this.locked = new boolean[prices.length + 1 + BUCKET_COUNT];
    }

    public void restock(int product, int quantity) {
        if (product < 0 || product >= prices.length || quantity < 0) {
            throw new IllegalArgumentException();
        }

        int[] locks = { product };
        acquire(locks);
        try {
            long total = (long) availableStock[product]
                    + reservedStock[product] + quantity;
            if (total > Integer.MAX_VALUE) {
                throw new ArithmeticException("Stock overflow");
            }
            availableStock[product] += quantity;
        } finally {
            release(locks);
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException();
        }

        int[] locks = { fundsLock };
        acquire(locks);
        try {
            if (amount > Long.MAX_VALUE - availableFunds - reservedFunds) {
                throw new ArithmeticException("Funds overflow");
            }
            availableFunds += amount;
        } finally {
            release(locks);
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0 || quantities == null
                || quantities.length != prices.length) {
            throw new IllegalArgumentException();
        }

        int[] bundle = quantities.clone();
        long price = 0;
        boolean nonempty = false;
        for (int i = 0; i < bundle.length; i++) {
            if (bundle[i] < 0) {
                throw new IllegalArgumentException();
            }
            if (bundle[i] > 0) {
                nonempty = true;
            }
            long itemPrice = (long) bundle[i] * prices[i];
            if (itemPrice > Long.MAX_VALUE - price) {
                throw new ArithmeticException("Bundle price overflow");
            }
            price += itemPrice;
        }
        if (!nonempty) {
            throw new IllegalArgumentException();
        }

        int bucket = bucket(transactionId);
        int[] locks = transactionLocks(bucket, bundle);
        Transaction transaction;

        acquire(locks);
        try {
            if (find(bucket, transactionId) != null) {
                throw new IllegalArgumentException("Duplicate transaction ID");
            }

            boolean available = availableFunds >= price;
            for (int i = 0; i < bundle.length; i++) {
                if (availableStock[i] < bundle[i]) {
                    available = false;
                }
            }

            transaction = new Transaction(transactionId, bundle, price,
                    available ? Status.PENDING : Status.FAILED,
                    transactions[bucket]);
            transactions[bucket] = transaction;

            if (!available) {
                return false;
            }

            for (int i = 0; i < bundle.length; i++) {
                if (bundle[i] != 0) {
                    availableStock[i] -= bundle[i];
                    reservedStock[i] += bundle[i];
                }
            }
            availableFunds -= price;
            reservedFunds += price;
        } finally {
            release(locks);
        }

        boolean dispensed;
        try {
            dispensed = dispenser.dispense(transactionId, bundle.clone());
        } catch (RuntimeException exception) {
            finish(transaction, bucket, false);
            throw exception;
        } catch (Error error) {
            finish(transaction, bucket, false);
            throw error;
        }
        return finish(transaction, bucket, dispensed);
    }

    public boolean cancel(long transactionId) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException();
        }

        int bucket = bucket(transactionId);
        int[] bucketOnly = { bucketLockStart + bucket };
        Transaction transaction;

        acquire(bucketOnly);
        try {
            transaction = find(bucket, transactionId);
        } finally {
            release(bucketOnly);
        }

        if (transaction == null) {
            return false;
        }

        int[] locks = transactionLocks(bucket, transaction.quantities);
        acquire(locks);
        try {
            if (transaction.status != Status.PENDING) {
                return false;
            }
            rollback(transaction);
            transaction.status = Status.CANCELLED;
            return true;
        } finally {
            release(locks);
        }
    }

    public Snapshot snapshot() {
        int[] locks = new int[locked.length];
        for (int i = 0; i < locks.length; i++) {
            locks[i] = i;
        }

        acquire(locks);
        try {
            int count = 0;
            for (Transaction head : transactions) {
                for (Transaction t = head; t != null; t = t.next) {
                    count++;
                }
            }

            TransactionSnapshot[] statuses = new TransactionSnapshot[count];
            int index = 0;
            for (Transaction head : transactions) {
                for (Transaction t = head; t != null; t = t.next) {
                    statuses[index++] = new TransactionSnapshot(t.id, t.status);
                }
            }
            return new Snapshot(availableStock.clone(), availableFunds, statuses);
        } finally {
            release(locks);
        }
    }

    private boolean finish(Transaction transaction, int bucket, boolean success) {
        int[] locks = transactionLocks(bucket, transaction.quantities);
        acquire(locks);
        try {
            if (transaction.status != Status.PENDING) {
                return false;
            }
            if (success) {
                for (int i = 0; i < transaction.quantities.length; i++) {
                    if (transaction.quantities[i] != 0) {
                        reservedStock[i] -= transaction.quantities[i];
                    }
                }
                reservedFunds -= transaction.price;
                transaction.status = Status.COMMITTED;
                return true;
            }
            rollback(transaction);
            transaction.status = Status.FAILED;
            return false;
        } finally {
            release(locks);
        }
    }

    private void rollback(Transaction transaction) {
        for (int i = 0; i < transaction.quantities.length; i++) {
            int quantity = transaction.quantities[i];
            if (quantity != 0) {
                reservedStock[i] -= quantity;
                availableStock[i] += quantity;
            }
        }
        reservedFunds -= transaction.price;
        availableFunds += transaction.price;
    }

    private Transaction find(int bucket, long id) {
        for (Transaction t = transactions[bucket]; t != null; t = t.next) {
            if (t.id == id) {
                return t;
            }
        }
        return null;
    }

    private int bucket(long id) {
        return (int) (id ^ (id >>> 32)) & (BUCKET_COUNT - 1);
    }

    private int[] transactionLocks(int bucket, int[] quantities) {
        int count = 2;
        for (int quantity : quantities) {
            if (quantity != 0) {
                count++;
            }
        }

        int[] locks = new int[count];
        int index = 0;
        for (int i = 0; i < quantities.length; i++) {
            if (quantities[i] != 0) {
                locks[index++] = i;
            }
        }
        locks[index++] = fundsLock;
        locks[index] = bucketLockStart + bucket;
        return locks;
    }

    private void acquire(int[] locks) {
        boolean interrupted = false;
        synchronized (lockMonitor) {
            while (true) {
                boolean available = true;
                for (int lock : locks) {
                    if (locked[lock]) {
                        available = false;
                        break;
                    }
                }
                if (available) {
                    for (int lock : locks) {
                        locked[lock] = true;
                    }
                    break;
                }
                try {
                    lockMonitor.wait();
                } catch (InterruptedException exception) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void release(int[] locks) {
        synchronized (lockMonitor) {
            for (int lock : locks) {
                locked[lock] = false;
            }
            lockMonitor.notifyAll();
        }
    }
}

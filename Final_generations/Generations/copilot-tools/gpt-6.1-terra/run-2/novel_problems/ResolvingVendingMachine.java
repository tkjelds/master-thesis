@ResolvingVendingMachine.ThreadSafe
public class ResolvingVendingMachine {
    @interface ThreadSafe {}

    public interface Dispenser {
        boolean dispense(long transactionId, int[] quantities);
    }

    public enum Status {
        PENDING, COMMITTED, FAILED, CANCELLED, UNAVAILABLE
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

        private Snapshot(int[] stock, long funds, TransactionStatus[] transactions) {
            this.availableStock = stock;
            this.availableFunds = funds;
            this.transactions = transactions;
        }
    }

    private static final int STRIPE_COUNT = 64;

    private static final class ResourceLock {
        boolean held;
    }

    private static final class Transaction {
        final long id;
        final int hash;
        final int[] quantities;
        final long price;
        Status status;
        Transaction next;

        Transaction(long id, int hash, int[] quantities, long price) {
            this.id = id;
            this.hash = hash;
            this.quantities = quantities;
            this.price = price;
            this.status = Status.UNAVAILABLE;
        }
    }

    private static final class Stripe {
        Transaction[] buckets = new Transaction[16];
        int size;

        Transaction find(long id, int hash) {
            int index = (hash >>> 6) & (buckets.length - 1);
            for (Transaction t = buckets[index]; t != null; t = t.next) {
                if (t.id == id) {
                    return t;
                }
            }
            return null;
        }

        void add(Transaction transaction) {
            if (size >= buckets.length - buckets.length / 4
                    && buckets.length < (1 << 30)) {
                Transaction[] expanded = new Transaction[buckets.length * 2];
                for (int i = 0; i < buckets.length; i++) {
                    Transaction t = buckets[i];
                    while (t != null) {
                        Transaction next = t.next;
                        int index = (t.hash >>> 6) & (expanded.length - 1);
                        t.next = expanded[index];
                        expanded[index] = t;
                        t = next;
                    }
                }
                buckets = expanded;
            }
            int index = (transaction.hash >>> 6) & (buckets.length - 1);
            transaction.next = buckets[index];
            buckets[index] = transaction;
            size++;
        }
    }

    private final int[] prices;
    private final int[] stock;
    private final int[] reservedStock;
    private long funds;
    private long reservedFunds;
    private final Dispenser dispenser;
    private final ResourceLock[] productLocks;
    private final ResourceLock fundsLock = new ResourceLock();
    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    private final Object snapshotGate = new Object();
    private int activeOperations;
    private int waitingSnapshots;
    private boolean snapshotActive;

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null || dispenser == null) {
            throw new IllegalArgumentException("Prices and dispenser are required");
        }
        this.prices = new int[prices.length];
        this.stock = new int[prices.length];
        this.reservedStock = new int[prices.length];
        this.productLocks = new ResourceLock[prices.length];
        for (int i = 0; i < prices.length; i++) {
            int price = prices[i];
            if (price < 0) {
                throw new IllegalArgumentException("Negative price");
            }
            this.prices[i] = price;
            this.productLocks[i] = new ResourceLock();
        }
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
        this.dispenser = dispenser;
    }

    public void restock(int product, int quantity) {
        if (product < 0 || product >= stock.length || quantity < 0) {
            throw new IllegalArgumentException("Invalid product or quantity");
        }
        enterOperation();
        try {
            acquire(productLocks[product]);
            try {
                long total = (long) stock[product] + reservedStock[product] + quantity;
                if (total > Integer.MAX_VALUE) {
                    throw new ArithmeticException("Stock overflow");
                }
                stock[product] += quantity;
            } finally {
                release(productLocks[product]);
            }
        } finally {
            leaveOperation();
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Negative amount");
        }
        enterOperation();
        try {
            acquire(fundsLock);
            try {
                if (amount > Long.MAX_VALUE - funds - reservedFunds) {
                    throw new ArithmeticException("Funds overflow");
                }
                funds += amount;
            } finally {
                release(fundsLock);
            }
        } finally {
            leaveOperation();
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0 || quantities == null || quantities.length != prices.length) {
            throw new IllegalArgumentException("Invalid transaction or bundle");
        }

        int[] bundle = new int[quantities.length];
        long price = 0;
        boolean nonempty = false;
        for (int i = 0; i < bundle.length; i++) {
            int quantity = quantities[i];
            if (quantity < 0) {
                throw new IllegalArgumentException("Negative quantity");
            }
            bundle[i] = quantity;
            if (quantity > 0) {
                nonempty = true;
            }
            long itemPrice = (long) prices[i] * quantity;
            if (itemPrice > Long.MAX_VALUE - price) {
                throw new ArithmeticException("Bundle price overflow");
            }
            price += itemPrice;
        }
        if (!nonempty) {
            throw new IllegalArgumentException("Empty bundle");
        }

        int hash = hash(transactionId);
        Stripe stripe = stripe(hash);
        Transaction transaction = new Transaction(transactionId, hash, bundle, price);
        boolean reserved = false;

        enterOperation();
        try {
            synchronized (stripe) {
                if (stripe.find(transactionId, hash) != null) {
                    throw new IllegalArgumentException("Transaction ID already used");
                }
                lockResources(transaction);
                try {
                    stripe.add(transaction);
                    boolean available = funds >= price;
                    for (int i = 0; i < bundle.length; i++) {
                        if (stock[i] < bundle[i]) {
                            available = false;
                        }
                    }
                    if (available) {
                        for (int i = 0; i < bundle.length; i++) {
                            stock[i] -= bundle[i];
                            reservedStock[i] += bundle[i];
                        }
                        funds -= price;
                        reservedFunds += price;
                        transaction.status = Status.PENDING;
                        reserved = true;
                    }
                } finally {
                    unlockResources(transaction);
                }
            }
        } finally {
            leaveOperation();
        }

        if (!reserved) {
            return false;
        }

        int[] callbackBundle = new int[bundle.length];
        for (int i = 0; i < bundle.length; i++) {
            callbackBundle[i] = bundle[i];
        }

        boolean dispensed;
        try {
            dispensed = dispenser.dispense(transactionId, callbackBundle);
        } catch (RuntimeException exception) {
            resolve(transaction, stripe, false);
            throw exception;
        }
        return resolve(transaction, stripe, dispensed);
    }

    public boolean cancel(long transactionId) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("Invalid transaction ID");
        }
        int hash = hash(transactionId);
        Stripe stripe = stripe(hash);
        enterOperation();
        try {
            synchronized (stripe) {
                Transaction transaction = stripe.find(transactionId, hash);
                if (transaction == null || transaction.status != Status.PENDING) {
                    return false;
                }
                lockResources(transaction);
                try {
                    rollback(transaction);
                    transaction.status = Status.CANCELLED;
                    return true;
                } finally {
                    unlockResources(transaction);
                }
            }
        } finally {
            leaveOperation();
        }
    }

    public Snapshot snapshot() {
        beginSnapshot();
        try {
            int[] stockCopy = new int[stock.length];
            for (int i = 0; i < stock.length; i++) {
                stockCopy[i] = stock[i];
            }
            long count = 0;
            for (int i = 0; i < stripes.length; i++) {
                count += stripes[i].size;
            }
            if (count > Integer.MAX_VALUE) {
                throw new ArithmeticException("Too many transactions for a snapshot");
            }
            TransactionStatus[] transactions = new TransactionStatus[(int) count];
            int index = 0;
            for (int i = 0; i < stripes.length; i++) {
                Transaction[] buckets = stripes[i].buckets;
                for (int j = 0; j < buckets.length; j++) {
                    for (Transaction t = buckets[j]; t != null; t = t.next) {
                        transactions[index++] = new TransactionStatus(t.id, t.status);
                    }
                }
            }
            return new Snapshot(stockCopy, funds, transactions);
        } finally {
            endSnapshot();
        }
    }

    private boolean resolve(Transaction transaction, Stripe stripe, boolean commit) {
        enterOperation();
        try {
            synchronized (stripe) {
                if (transaction.status != Status.PENDING) {
                    return false;
                }
                lockResources(transaction);
                try {
                    if (commit) {
                        for (int i = 0; i < stock.length; i++) {
                            reservedStock[i] -= transaction.quantities[i];
                        }
                        reservedFunds -= transaction.price;
                        transaction.status = Status.COMMITTED;
                        return true;
                    }
                    rollback(transaction);
                    transaction.status = Status.FAILED;
                    return false;
                } finally {
                    unlockResources(transaction);
                }
            }
        } finally {
            leaveOperation();
        }
    }

    private void rollback(Transaction transaction) {
        for (int i = 0; i < stock.length; i++) {
            int quantity = transaction.quantities[i];
            reservedStock[i] -= quantity;
            stock[i] += quantity;
        }
        reservedFunds -= transaction.price;
        funds += transaction.price;
    }

    private void lockResources(Transaction transaction) {
        for (int i = 0; i < productLocks.length; i++) {
            if (transaction.quantities[i] != 0) {
                acquire(productLocks[i]);
            }
        }
        if (transaction.price != 0) {
            acquire(fundsLock);
        }
    }

    private void unlockResources(Transaction transaction) {
        if (transaction.price != 0) {
            release(fundsLock);
        }
        for (int i = productLocks.length - 1; i >= 0; i--) {
            if (transaction.quantities[i] != 0) {
                release(productLocks[i]);
            }
        }
    }

    private static int hash(long id) {
        int value = (int) (id ^ (id >>> 32));
        return value ^ (value >>> 16);
    }

    private Stripe stripe(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    // Contended operations wait without a timeout; interruption is restored on return.
    private static void acquire(ResourceLock lock) {
        boolean interrupted = false;
        synchronized (lock) {
            while (lock.held) {
                try {
                    lock.wait();
                } catch (InterruptedException exception) {
                    interrupted = true;
                }
            }
            lock.held = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void release(ResourceLock lock) {
        synchronized (lock) {
            lock.held = false;
            lock.notifyAll();
        }
    }

    private void enterOperation() {
        boolean interrupted = false;
        synchronized (snapshotGate) {
            while (snapshotActive || waitingSnapshots != 0) {
                try {
                    snapshotGate.wait();
                } catch (InterruptedException exception) {
                    interrupted = true;
                }
            }
            activeOperations++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveOperation() {
        synchronized (snapshotGate) {
            activeOperations--;
            if (activeOperations == 0) {
                snapshotGate.notifyAll();
            }
        }
    }

    private void beginSnapshot() {
        boolean interrupted = false;
        synchronized (snapshotGate) {
            waitingSnapshots++;
            while (snapshotActive || activeOperations != 0) {
                try {
                    snapshotGate.wait();
                } catch (InterruptedException exception) {
                    interrupted = true;
                }
            }
            waitingSnapshots--;
            snapshotActive = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void endSnapshot() {
        synchronized (snapshotGate) {
            snapshotActive = false;
            snapshotGate.notifyAll();
        }
    }
}

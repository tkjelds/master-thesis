@ResolvingVendingMachine.ThreadSafe
public final class ResolvingVendingMachine {
    @interface ThreadSafe {}

    public interface Dispenser {
        boolean dispense(long transactionId, int[] quantities);
    }

    public enum Status {
        PENDING, COMMITTED, FAILED, CANCELLED
    }

    public static final class Snapshot {
        public final int[] availableStock;
        public final long availableFunds;
        public final long[] transactionIds;
        public final Status[] transactionStatuses;

        private Snapshot(int[] stock, long funds, long[] ids, Status[] statuses) {
            availableStock = stock;
            availableFunds = funds;
            transactionIds = ids;
            transactionStatuses = statuses;
        }
    }

    private static final class Mutex {
        private boolean held;

        void acquire() {
            boolean interrupted = false;
            synchronized (this) {
                while (held) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                held = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void release() {
            synchronized (this) {
                held = false;
                notifyAll();
            }
        }
    }

    private static final class Transaction {
        final long id;
        final int[] quantities;
        final int[] products;
        final long price;
        Status status;
        Transaction next;

        Transaction(long id, int[] quantities, int[] products, long price) {
            this.id = id;
            this.quantities = quantities;
            this.products = products;
            this.price = price;
            this.status = Status.PENDING;
        }
    }

    private static final int BUCKET_COUNT = 64;

    private final int[] prices;
    private final Dispenser dispenser;
    private final int[] stock;
    private final int[] reservedStock;
    private long funds;
    private long reservedFunds;
    private final Mutex[] productLocks;
    private final Mutex fundsLock = new Mutex();
    private final Mutex[] bucketLocks = new Mutex[BUCKET_COUNT];
    private final Transaction[] buckets = new Transaction[BUCKET_COUNT];

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null || dispenser == null) {
            throw new IllegalArgumentException("prices and dispenser must not be null");
        }
        this.prices = prices.clone();
        for (int price : this.prices) {
            if (price < 0) {
                throw new IllegalArgumentException("negative price");
            }
        }
        this.dispenser = dispenser;
        stock = new int[prices.length];
        reservedStock = new int[prices.length];
        productLocks = new Mutex[prices.length];
        for (int i = 0; i < productLocks.length; i++) {
            productLocks[i] = new Mutex();
        }
        for (int i = 0; i < bucketLocks.length; i++) {
            bucketLocks[i] = new Mutex();
        }
    }

    public void restock(int product, int quantity) {
        if (product < 0 || product >= stock.length || quantity < 0) {
            throw new IllegalArgumentException("invalid product or quantity");
        }
        Mutex lock = productLocks[product];
        lock.acquire();
        try {
            if (quantity > Integer.MAX_VALUE - stock[product] - reservedStock[product]) {
                throw new ArithmeticException("stock overflow");
            }
            stock[product] += quantity;
        } finally {
            lock.release();
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("negative amount");
        }
        fundsLock.acquire();
        try {
            if (amount > Long.MAX_VALUE - funds - reservedFunds) {
                throw new ArithmeticException("funds overflow");
            }
            funds += amount;
        } finally {
            fundsLock.release();
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0 || quantities == null || quantities.length != prices.length) {
            throw new IllegalArgumentException("invalid transaction or bundle");
        }
        int[] bundle = quantities.clone();
        long price = 0;
        int count = 0;
        for (int i = 0; i < bundle.length; i++) {
            if (bundle[i] < 0) {
                throw new IllegalArgumentException("negative quantity");
            }
            if (bundle[i] > 0) {
                count++;
            }
            long itemPrice = (long) bundle[i] * prices[i];
            if (itemPrice > Long.MAX_VALUE - price) {
                throw new ArithmeticException("bundle price overflow");
            }
            price += itemPrice;
        }
        if (count == 0) {
            throw new IllegalArgumentException("empty bundle");
        }
        int[] products = new int[count];
        for (int i = 0, j = 0; i < bundle.length; i++) {
            if (bundle[i] != 0) {
                products[j++] = i;
            }
        }
        int[] callbackBundle = bundle.clone();
        Transaction transaction = new Transaction(transactionId, bundle, products, price);
        int bucket = bucketFor(transactionId);
        bucketLocks[bucket].acquire();
        try {
            if (find(bucket, transactionId) != null) {
                throw new IllegalArgumentException("duplicate transaction ID");
            }
            lockProducts(products);
            try {
                if (price != 0) {
                    fundsLock.acquire();
                }
                try {
                    boolean available = price == 0 || funds >= price;
                    for (int product : products) {
                        if (stock[product] < bundle[product]) {
                            available = false;
                        }
                    }
                    transaction.next = buckets[bucket];
                    buckets[bucket] = transaction;
                    if (!available) {
                        transaction.status = Status.FAILED;
                        return false;
                    }
                    for (int product : products) {
                        stock[product] -= bundle[product];
                        reservedStock[product] += bundle[product];
                    }
                    if (price != 0) {
                        funds -= price;
                        reservedFunds += price;
                    }
                } finally {
                    if (price != 0) {
                        fundsLock.release();
                    }
                }
            } finally {
                unlockProducts(products);
            }
        } finally {
            bucketLocks[bucket].release();
        }

        boolean dispensed;
        try {
            dispensed = dispenser.dispense(transactionId, callbackBundle);
        } catch (RuntimeException e) {
            resolve(bucket, transaction, false);
            throw e;
        } catch (Error e) {
            resolve(bucket, transaction, false);
            throw e;
        }
        return resolve(bucket, transaction, dispensed);
    }

    public boolean cancel(long transactionId) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException("invalid transaction ID");
        }
        int bucket = bucketFor(transactionId);
        bucketLocks[bucket].acquire();
        try {
            Transaction transaction = find(bucket, transactionId);
            if (transaction == null || transaction.status != Status.PENDING) {
                return false;
            }
            finish(transaction, Status.CANCELLED);
            return true;
        } finally {
            bucketLocks[bucket].release();
        }
    }

    public Snapshot snapshot() {
        int lockedBuckets = 0;
        int lockedProducts = 0;
        boolean lockedFunds = false;
        try {
            for (; lockedBuckets < bucketLocks.length; lockedBuckets++) {
                bucketLocks[lockedBuckets].acquire();
            }
            for (; lockedProducts < productLocks.length; lockedProducts++) {
                productLocks[lockedProducts].acquire();
            }
            fundsLock.acquire();
            lockedFunds = true;
            int count = 0;
            for (Transaction head : buckets) {
                for (Transaction t = head; t != null; t = t.next) {
                    if (count == Integer.MAX_VALUE) {
                        throw new IllegalStateException("too many transactions for a snapshot");
                    }
                    count++;
                }
            }
            long[] ids = new long[count];
            Status[] statuses = new Status[count];
            int i = 0;
            for (Transaction head : buckets) {
                for (Transaction t = head; t != null; t = t.next) {
                    ids[i] = t.id;
                    statuses[i++] = t.status;
                }
            }
            return new Snapshot(stock.clone(), funds, ids, statuses);
        } finally {
            if (lockedFunds) {
                fundsLock.release();
            }
            for (int i = lockedProducts - 1; i >= 0; i--) {
                productLocks[i].release();
            }
            for (int i = lockedBuckets - 1; i >= 0; i--) {
                bucketLocks[i].release();
            }
        }
    }

    private boolean resolve(int bucket, Transaction transaction, boolean commit) {
        bucketLocks[bucket].acquire();
        try {
            if (transaction.status != Status.PENDING) {
                return false;
            }
            finish(transaction, commit ? Status.COMMITTED : Status.FAILED);
            return commit;
        } finally {
            bucketLocks[bucket].release();
        }
    }

    // The transaction's bucket is held; resources are acquired in index order.
    private void finish(Transaction transaction, Status status) {
        lockProducts(transaction.products);
        try {
            if (transaction.price != 0) {
                fundsLock.acquire();
            }
            try {
                for (int product : transaction.products) {
                    int quantity = transaction.quantities[product];
                    reservedStock[product] -= quantity;
                    if (status != Status.COMMITTED) {
                        stock[product] += quantity;
                    }
                }
                if (transaction.price != 0) {
                    reservedFunds -= transaction.price;
                    if (status != Status.COMMITTED) {
                        funds += transaction.price;
                    }
                }
                transaction.status = status;
            } finally {
                if (transaction.price != 0) {
                    fundsLock.release();
                }
            }
        } finally {
            unlockProducts(transaction.products);
        }
    }

    private void lockProducts(int[] products) {
        for (int product : products) {
            productLocks[product].acquire();
        }
    }

    private void unlockProducts(int[] products) {
        for (int i = products.length - 1; i >= 0; i--) {
            productLocks[products[i]].release();
        }
    }

    private int bucketFor(long id) {
        return (int) (id ^ (id >>> 32)) & (BUCKET_COUNT - 1);
    }

    private Transaction find(int bucket, long id) {
        for (Transaction t = buckets[bucket]; t != null; t = t.next) {
            if (t.id == id) {
                return t;
            }
        }
        return null;
    }
}

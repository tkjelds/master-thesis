@ResolvingVendingMachine.ThreadSafe
public final class ResolvingVendingMachine {
    @interface ThreadSafe {}

    public interface Dispenser {
        boolean dispense(long transactionId, int[] quantities);
    }

    public enum TransactionStatus {
        PENDING, COMMITTED, FAILED, CANCELLED
    }

    public static final class Snapshot {
        public final long[] availableStock;
        public final long availableFunds;
        public final long[] transactionIds;
        public final TransactionStatus[] transactionStatuses;

        private Snapshot(long[] stock, long funds, long[] ids,
                         TransactionStatus[] statuses) {
            this.availableStock = stock;
            this.availableFunds = funds;
            this.transactionIds = ids;
            this.transactionStatuses = statuses;
        }
    }

    private static final int STRIPES = 64;
    private static final int BUCKETS = 64;
    private static final long MAX_VALUE = 0x7fffffffffffffffL;

    private static final class Transaction {
        final long id;
        final int[] quantities;
        final boolean[] stripes;
        final long price;
        TransactionStatus status;
        Transaction next;

        Transaction(long id, int[] quantities, boolean[] stripes, long price) {
            this.id = id;
            this.quantities = quantities;
            this.stripes = stripes;
            this.price = price;
        }
    }

    private static final class Bucket {
        Transaction first;
    }

    private final int[] prices;
    private final Dispenser dispenser;
    private final long[] stock;
    private final long[] reservedStock;
    private final Object[] stockLocks;
    private final Object fundsLock = new Object();
    private final Bucket[] buckets;
    private long funds;
    private long reservedFunds;

    public ResolvingVendingMachine(int[] prices, Dispenser dispenser) {
        if (prices == null || dispenser == null) {
            throw new IllegalArgumentException();
        }

        int[] copiedPrices = prices.clone();
        for (int i = 0; i < copiedPrices.length; i++) {
            if (copiedPrices[i] < 0) {
                throw new IllegalArgumentException();
            }
        }

        this.prices = copiedPrices;
        this.dispenser = dispenser;
        this.stock = new long[copiedPrices.length];
        this.reservedStock = new long[copiedPrices.length];
        this.stockLocks = new Object[STRIPES];
        this.buckets = new Bucket[BUCKETS];

        for (int i = 0; i < STRIPES; i++) {
            stockLocks[i] = new Object();
        }
        for (int i = 0; i < BUCKETS; i++) {
            buckets[i] = new Bucket();
        }
    }

    public void restock(int product, int quantity) {
        if (product < 0 || product >= prices.length || quantity < 0) {
            throw new IllegalArgumentException();
        }

        synchronized (stockLocks[product % STRIPES]) {
            if ((long) quantity > MAX_VALUE - reservedStock[product] - stock[product]) {
                throw new IllegalArgumentException("Stock overflow");
            }
            stock[product] += quantity;
        }
    }

    public void insertFunds(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException();
        }

        synchronized (fundsLock) {
            if (amount > MAX_VALUE - reservedFunds - funds) {
                throw new IllegalArgumentException("Funds overflow");
            }
            funds += amount;
        }
    }

    public boolean purchaseBundle(long transactionId, int[] quantities) {
        if (transactionId <= 0 || quantities == null ||
                quantities.length != prices.length) {
            throw new IllegalArgumentException();
        }

        int[] bundle = quantities.clone();
        boolean[] usedStripes = new boolean[STRIPES];
        boolean positive = false;
        long total = 0;

        for (int i = 0; i < bundle.length; i++) {
            int quantity = bundle[i];
            if (quantity < 0) {
                throw new IllegalArgumentException();
            }
            if (quantity > 0) {
                positive = true;
                usedStripes[i % STRIPES] = true;
                if ((long) prices[i] > (MAX_VALUE - total) / quantity) {
                    throw new IllegalArgumentException("Price overflow");
                }
                total += (long) prices[i] * quantity;
            }
        }

        if (!positive) {
            throw new IllegalArgumentException();
        }

        int[] callbackBundle = bundle.clone();
        Transaction transaction =
                new Transaction(transactionId, bundle, usedStripes, total);

        if (!register(transaction, 0)) {
            return false;
        }

        boolean dispensed;
        try {
            dispensed = dispenser.dispense(transactionId, callbackBundle);
        } catch (RuntimeException exception) {
            resolve(transaction, false, false, 0);
            throw exception;
        } catch (Error error) {
            resolve(transaction, false, false, 0);
            throw error;
        }

        return resolve(transaction, dispensed, false, 0) && dispensed;
    }

    public boolean cancel(long transactionId) {
        if (transactionId <= 0) {
            throw new IllegalArgumentException();
        }

        Bucket bucket = bucketFor(transactionId);
        Transaction transaction;
        synchronized (bucket) {
            transaction = find(bucket, transactionId);
            if (transaction == null || transaction.status != TransactionStatus.PENDING) {
                return false;
            }
        }

        return resolve(transaction, false, true, 0);
    }

    public Snapshot snapshot() {
        return snapshotStockLocks(0);
    }

    private Bucket bucketFor(long id) {
        int hash = (int) (id ^ (id >>> 32));
        return buckets[hash & (BUCKETS - 1)];
    }

    private Transaction find(Bucket bucket, long id) {
        for (Transaction current = bucket.first; current != null; current = current.next) {
            if (current.id == id) {
                return current;
            }
        }
        return null;
    }

    /*
     * Lock order: stock stripes in ascending order, funds, then transaction
     * buckets in ascending order. A single-transaction operation takes only
     * its own bucket.
     */
    private boolean register(Transaction transaction, int stripe) {
        if (stripe < STRIPES) {
            if (transaction.stripes[stripe]) {
                synchronized (stockLocks[stripe]) {
                    return register(transaction, stripe + 1);
                }
            }
            return register(transaction, stripe + 1);
        }

        synchronized (fundsLock) {
            Bucket bucket = bucketFor(transaction.id);
            synchronized (bucket) {
                if (find(bucket, transaction.id) != null) {
                    throw new IllegalArgumentException("Duplicate transaction ID");
                }

                boolean available = funds >= transaction.price;
                for (int i = 0; i < transaction.quantities.length; i++) {
                    if (transaction.quantities[i] > 0 &&
                            stock[i] < transaction.quantities[i]) {
                        available = false;
                    }
                }

                if (available) {
                    for (int i = 0; i < transaction.quantities.length; i++) {
                        int quantity = transaction.quantities[i];
                        if (quantity > 0) {
                            stock[i] -= quantity;
                            reservedStock[i] += quantity;
                        }
                    }
                    funds -= transaction.price;
                    reservedFunds += transaction.price;
                    transaction.status = TransactionStatus.PENDING;
                } else {
                    transaction.status = TransactionStatus.FAILED;
                }

                transaction.next = bucket.first;
                bucket.first = transaction;
                return available;
            }
        }
    }

    private boolean resolve(Transaction transaction, boolean commit,
                            boolean cancellation, int stripe) {
        if (stripe < STRIPES) {
            if (transaction.stripes[stripe]) {
                synchronized (stockLocks[stripe]) {
                    return resolve(transaction, commit, cancellation, stripe + 1);
                }
            }
            return resolve(transaction, commit, cancellation, stripe + 1);
        }

        synchronized (fundsLock) {
            Bucket bucket = bucketFor(transaction.id);
            synchronized (bucket) {
                if (transaction.status != TransactionStatus.PENDING) {
                    return false;
                }

                for (int i = 0; i < transaction.quantities.length; i++) {
                    int quantity = transaction.quantities[i];
                    if (quantity > 0) {
                        reservedStock[i] -= quantity;
                        if (!commit) {
                            stock[i] += quantity;
                        }
                    }
                }
                reservedFunds -= transaction.price;
                if (!commit) {
                    funds += transaction.price;
                }

                if (commit) {
                    transaction.status = TransactionStatus.COMMITTED;
                } else if (cancellation) {
                    transaction.status = TransactionStatus.CANCELLED;
                } else {
                    transaction.status = TransactionStatus.FAILED;
                }
                return true;
            }
        }
    }

    private Snapshot snapshotStockLocks(int stripe) {
        if (stripe < STRIPES) {
            synchronized (stockLocks[stripe]) {
                return snapshotStockLocks(stripe + 1);
            }
        }

        synchronized (fundsLock) {
            return snapshotBucketLocks(0);
        }
    }

    private Snapshot snapshotBucketLocks(int index) {
        if (index < BUCKETS) {
            synchronized (buckets[index]) {
                return snapshotBucketLocks(index + 1);
            }
        }

        int count = 0;
        for (int i = 0; i < BUCKETS; i++) {
            for (Transaction transaction = buckets[i].first;
                 transaction != null; transaction = transaction.next) {
                if (count == 0x7fffffff) {
                    throw new IllegalStateException("Too many transactions");
                }
                count++;
            }
        }

        long[] ids = new long[count];
        TransactionStatus[] statuses = new TransactionStatus[count];
        int position = 0;
        for (int i = 0; i < BUCKETS; i++) {
            for (Transaction transaction = buckets[i].first;
                 transaction != null; transaction = transaction.next) {
                ids[position] = transaction.id;
                statuses[position] = transaction.status;
                position++;
            }
        }

        return new Snapshot(stock.clone(), funds, ids, statuses);
    }
}

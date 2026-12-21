@TemporalForexCache.ThreadSafe
public final class TemporalForexCache {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public record Conversion(double value, long revision, long observationTime) {
    }

    public record RateEntry(String currency, double rate, long expiration) {
    }

    public record Snapshot(long revision, long observationTime, RateEntry[] entries) {
        public Snapshot {
            entries = entries.clone();
        }

        @Override
        public RateEntry[] entries() {
            return entries.clone();
        }
    }

    private static final int BUCKET_COUNT = 64;

    private static final class Node {
        final String currency;
        double rate;
        long expiration;
        Node next;

        Node(String currency, double rate, long expiration) {
            this.currency = currency;
            this.rate = rate;
            this.expiration = expiration;
        }
    }

    private static final class Bucket {
        Node head;
    }

    private static final class ConversionCapture {
        double fromRate;
        long fromExpiration;
        boolean fromFound;
        double toRate;
        long toExpiration;
        boolean toFound;
        long observationTime;
    }

    private static final class EntryBuffer {
        RateEntry[] entries = new RateEntry[16];
        int size;

        void add(RateEntry entry) {
            if (size == entries.length) {
                RateEntry[] grown = new RateEntry[entries.length * 2];
                System.arraycopy(entries, 0, grown, 0, size);
                entries = grown;
            }
            entries[size++] = entry;
        }

        RateEntry[] toArray() {
            RateEntry[] result = new RateEntry[size];
            System.arraycopy(entries, 0, result, 0, size);
            return result;
        }
    }

    private final Clock clock;
    private final Bucket[] buckets = new Bucket[BUCKET_COUNT];
    private final Object publicationMonitor = new Object();

    private long revision;
    private long activeWriters;

    public TemporalForexCache(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
        for (int i = 0; i < buckets.length; i++) {
            buckets[i] = new Bucket();
        }
    }

    public void updateRate(String currency, double rate, long ttl) {
        updateRatesBatch(new String[] { currency }, new double[] { rate }, ttl);
    }

    public void updateRatesBatch(String[] currencies, double[] rates, long ttl) {
        if (currencies == null || rates == null || currencies.length == 0
                || currencies.length != rates.length) {
            throw new IllegalArgumentException("batch arrays must be nonempty and have equal lengths");
        }
        if (ttl <= 0) {
            throw new IllegalArgumentException("ttl must be positive");
        }

        String[] currencyCopy = currencies.clone();
        double[] rateCopy = rates.clone();

        for (int i = 0; i < currencyCopy.length; i++) {
            validateCurrency(currencyCopy[i]);
            validateRate(rateCopy[i]);
            for (int j = 0; j < i; j++) {
                if (currencyCopy[i].equals(currencyCopy[j])) {
                    throw new IllegalArgumentException("duplicate currency in batch");
                }
            }
        }

        long observationTime = clock.now();
        if (observationTime > Long.MAX_VALUE - ttl) {
            throw new IllegalArgumentException("expiration overflow");
        }
        long expiration = observationTime + ttl;

        int[] bucketIds = new int[currencyCopy.length];
        Node[] preparedNodes = new Node[currencyCopy.length];
        for (int i = 0; i < currencyCopy.length; i++) {
            bucketIds[i] = bucketIndex(currencyCopy[i]);
            preparedNodes[i] = new Node(currencyCopy[i], rateCopy[i], expiration);
        }
        int[] lockIds = sortedUnique(bucketIds);

        lockBuckets(lockIds, 0, new Runnable() {
            @Override
            public void run() {
                beginCommit(true);
                for (int i = 0; i < currencyCopy.length; i++) {
                    Bucket bucket = buckets[bucketIds[i]];
                    Node node = bucket.head;
                    while (node != null && !node.currency.equals(currencyCopy[i])) {
                        node = node.next;
                    }
                    if (node == null) {
                        Node added = preparedNodes[i];
                        added.next = bucket.head;
                        bucket.head = added;
                    } else {
                        node.rate = rateCopy[i];
                        node.expiration = expiration;
                    }
                }
                finishCommit(true);
            }
        });
    }

    public Conversion convert(String from, String to, double amount) {
        validateCurrency(from);
        validateCurrency(to);
        if (!isFinite(amount) || amount < 0.0) {
            throw new IllegalArgumentException("amount must be finite and nonnegative");
        }

        int fromBucket = bucketIndex(from);
        int toBucket = bucketIndex(to);
        int[] lockIds = fromBucket == toBucket
                ? new int[] { fromBucket }
                : (fromBucket < toBucket
                        ? new int[] { fromBucket, toBucket }
                        : new int[] { toBucket, fromBucket });

        while (true) {
            long capturedRevision = beginRead();
            ConversionCapture capture = new ConversionCapture();

            lockBuckets(lockIds, 0, new Runnable() {
                @Override
                public void run() {
                    Node fromNode = findNode(buckets[fromBucket], from);
                    Node toNode = findNode(buckets[toBucket], to);

                    if (fromNode != null) {
                        capture.fromFound = true;
                        capture.fromRate = fromNode.rate;
                        capture.fromExpiration = fromNode.expiration;
                    }
                    if (toNode != null) {
                        capture.toFound = true;
                        capture.toRate = toNode.rate;
                        capture.toExpiration = toNode.expiration;
                    }
                    capture.observationTime = clock.now();
                }
            });

            if (!endRead(capturedRevision)) {
                continue;
            }

            if (!capture.fromFound || !capture.toFound
                    || capture.fromExpiration <= capture.observationTime
                    || capture.toExpiration <= capture.observationTime) {
                throw new IllegalStateException("missing or expired exchange rate");
            }

            double value = amount / capture.fromRate * capture.toRate;
            return new Conversion(value, capturedRevision, capture.observationTime);
        }
    }

    public int prune() {
        int[] allBuckets = new int[BUCKET_COUNT];
        for (int i = 0; i < allBuckets.length; i++) {
            allBuckets[i] = i;
        }

        final int[] removed = new int[1];
        lockBuckets(allBuckets, 0, new Runnable() {
            @Override
            public void run() {
                beginCommit(false);
                long observationTime = clock.now();

                for (Bucket bucket : buckets) {
                    Node previous = null;
                    Node node = bucket.head;
                    while (node != null) {
                        if (node.expiration <= observationTime) {
                            removed[0]++;
                            if (previous == null) {
                                bucket.head = node.next;
                            } else {
                                previous.next = node.next;
                            }
                            node = node.next;
                        } else {
                            previous = node;
                            node = node.next;
                        }
                    }
                }

                if (removed[0] > 0 && revisionAtLimit()) {
                    finishCommit(false);
                    throw new IllegalStateException("cache revision overflow");
                }
                finishCommit(removed[0] > 0);
            }
        });
        return removed[0];
    }

    public Snapshot snapshot() {
        while (true) {
            long capturedRevision = beginRead();
            EntryBuffer buffer = new EntryBuffer();

            for (Bucket bucket : buckets) {
                synchronized (bucket) {
                    for (Node node = bucket.head; node != null; node = node.next) {
                        buffer.add(new RateEntry(node.currency, node.rate, node.expiration));
                    }
                }
            }

            long observationTime = clock.now();
            if (endRead(capturedRevision)) {
                return new Snapshot(capturedRevision, observationTime, buffer.toArray());
            }
        }
    }

    private void beginCommit(boolean incrementsRevision) {
        synchronized (publicationMonitor) {
            if (activeWriters == Long.MAX_VALUE) {
                throw new IllegalStateException("too many active writers");
            }
            if (incrementsRevision
                    && revision > Long.MAX_VALUE - activeWriters - 1) {
                throw new IllegalStateException("cache revision overflow");
            }
            activeWriters++;
        }
    }

    private void finishCommit(boolean incrementsRevision) {
        synchronized (publicationMonitor) {
            if (incrementsRevision) {
                revision++;
            }
            activeWriters--;
            publicationMonitor.notifyAll();
        }
    }

    private long beginRead() {
        synchronized (publicationMonitor) {
            while (activeWriters != 0) {
                waitForPublication();
            }
            return revision;
        }
    }

    private boolean endRead(long capturedRevision) {
        synchronized (publicationMonitor) {
            while (activeWriters != 0) {
                waitForPublication();
            }
            return revision == capturedRevision;
        }
    }

    private boolean revisionAtLimit() {
        synchronized (publicationMonitor) {
            return revision == Long.MAX_VALUE;
        }
    }

    private void waitForPublication() {
        try {
            publicationMonitor.wait();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for cache operation", exception);
        }
    }

    private void lockBuckets(int[] bucketIds, int index, Runnable operation) {
        if (index == bucketIds.length) {
            operation.run();
            return;
        }
        synchronized (buckets[bucketIds[index]]) {
            lockBuckets(bucketIds, index + 1, operation);
        }
    }

    private static Node findNode(Bucket bucket, String currency) {
        for (Node node = bucket.head; node != null; node = node.next) {
            if (node.currency.equals(currency)) {
                return node;
            }
        }
        return null;
    }

    private static int bucketIndex(String currency) {
        return (currency.hashCode() & 0x7fffffff) % BUCKET_COUNT;
    }

    private static int[] sortedUnique(int[] values) {
        int[] sorted = values.clone();
        for (int i = 1; i < sorted.length; i++) {
            int value = sorted[i];
            int j = i - 1;
            while (j >= 0 && sorted[j] > value) {
                sorted[j + 1] = sorted[j];
                j--;
            }
            sorted[j + 1] = value;
        }

        int uniqueCount = 0;
        for (int value : sorted) {
            if (uniqueCount == 0 || sorted[uniqueCount - 1] != value) {
                sorted[uniqueCount++] = value;
            }
        }

        int[] result = new int[uniqueCount];
        System.arraycopy(sorted, 0, result, 0, uniqueCount);
        return result;
    }

    private static void validateCurrency(String currency) {
        if (currency == null || currency.length() == 0) {
            throw new IllegalArgumentException("currency must not be null or empty");
        }
    }

    private static void validateRate(double rate) {
        if (!isFinite(rate) || rate <= 0.0) {
            throw new IllegalArgumentException("rate must be positive and finite");
        }
    }

    private static boolean isFinite(double value) {
        return !Double.isNaN(value) && !Double.isInfinite(value);
    }
}

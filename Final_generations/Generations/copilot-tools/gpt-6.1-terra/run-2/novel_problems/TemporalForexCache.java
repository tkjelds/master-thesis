@TemporalForexCache.ThreadSafe
public final class TemporalForexCache {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public static final class Conversion {
        public final double value;
        public final long revision;
        public final long observationTime;

        private Conversion(double value, long revision, long observationTime) {
            this.value = value;
            this.revision = revision;
            this.observationTime = observationTime;
        }
    }

    public static final class Entry {
        public final String currency;
        public final double rate;
        public final long expiration;

        private Entry(String currency, double rate, long expiration) {
            this.currency = currency;
            this.rate = rate;
            this.expiration = expiration;
        }
    }

    public static final class Snapshot {
        public final Entry[] entries;
        public final long revision;
        public final long observationTime;

        private Snapshot(Entry[] entries, long revision, long observationTime) {
            this.entries = entries;
            this.revision = revision;
            this.observationTime = observationTime;
        }
    }

    private static final class Node {
        Entry entry;
        Node next;

        Node(Entry entry) {
            this.entry = entry;
        }
    }

    private static final class NameNode {
        final String name;
        final NameNode next;

        NameNode(String name, NameNode next) {
            this.name = name;
            this.next = next;
        }
    }

    private static final class Waiter {
        Waiter next;
    }

    private final Clock clock;
    private final Object gate = new Object();
    private Waiter firstWaiter;
    private Waiter lastWaiter;
    private long activeReaders;
    private boolean activeWriter;

    private Node[] buckets = new Node[16];
    private int size;
    private long revision;

    public TemporalForexCache(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
    }

    public void updateRate(String currency, double rate, long ttl) {
        updateRatesBatch(new String[] { currency }, new double[] { rate }, ttl);
    }

    public void updateRatesBatch(String[] currencies, double[] rates, long ttl) {
        if (currencies == null || rates == null ||
                currencies.length == 0 || currencies.length != rates.length) {
            throw new IllegalArgumentException("invalid batch arrays");
        }
        if (ttl <= 0) {
            throw new IllegalArgumentException("ttl must be positive");
        }

        String[] names = currencies.clone();
        double[] values = rates.clone();
        NameNode[] seen = new NameNode[names.length];

        for (int i = 0; i < names.length; i++) {
            validateCurrency(names[i]);
            if (Double.isNaN(values[i]) || Double.isInfinite(values[i]) ||
                    values[i] <= 0.0) {
                throw new IllegalArgumentException("rate must be positive and finite");
            }
            int index = indexFor(names[i], seen.length);
            for (NameNode node = seen[index]; node != null; node = node.next) {
                if (node.name.equals(names[i])) {
                    throw new IllegalArgumentException("duplicate currency");
                }
            }
            seen[index] = new NameNode(names[i], seen[index]);
        }

        acquire(true);
        try {
            long now = clock.now();
            if (now > Long.MAX_VALUE - ttl) {
                throw new IllegalStateException("expiration overflow");
            }
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            long expiration = now + ttl;

            Node[] existing = new Node[names.length];
            Node[] additions = new Node[names.length];
            Entry[] replacements = new Entry[names.length];
            int added = 0;

            for (int i = 0; i < names.length; i++) {
                existing[i] = find(names[i]);
                replacements[i] = new Entry(names[i], values[i], expiration);
                if (existing[i] == null) {
                    additions[i] = new Node(replacements[i]);
                    added++;
                }
            }

            long newSize = (long) size + added;
            if (newSize > Integer.MAX_VALUE) {
                throw new IllegalStateException("cache capacity exceeded");
            }

            Node[] expanded = null;
            if (newSize * 4 > (long) buckets.length * 3) {
                long capacity = (long) buckets.length * 2 + 1;
                if (capacity <= Integer.MAX_VALUE - 8) {
                    expanded = new Node[(int) capacity];
                }
            }

            if (expanded != null) {
                for (int i = 0; i < buckets.length; i++) {
                    Node node = buckets[i];
                    while (node != null) {
                        Node next = node.next;
                        int index = indexFor(node.entry.currency, expanded.length);
                        node.next = expanded[index];
                        expanded[index] = node;
                        node = next;
                    }
                }
                buckets = expanded;
            }

            for (int i = 0; i < names.length; i++) {
                if (existing[i] != null) {
                    existing[i].entry = replacements[i];
                } else {
                    int index = indexFor(names[i], buckets.length);
                    additions[i].next = buckets[index];
                    buckets[index] = additions[i];
                }
            }
            size = (int) newSize;
            revision++;
        } finally {
            release(true);
        }
    }

    public Conversion convert(String from, String to, double amount) {
        validateCurrency(from);
        validateCurrency(to);
        if (Double.isNaN(amount) || Double.isInfinite(amount) || amount < 0.0) {
            throw new IllegalArgumentException("amount must be nonnegative and finite");
        }

        double fromRate;
        double toRate;
        long observedRevision;
        long observationTime;

        acquire(false);
        try {
            Node fromNode = find(from);
            Node toNode = find(to);
            observationTime = clock.now();
            if (fromNode == null || toNode == null ||
                    fromNode.entry.expiration <= observationTime ||
                    toNode.entry.expiration <= observationTime) {
                throw new IllegalStateException("missing or expired rate");
            }
            fromRate = fromNode.entry.rate;
            toRate = toNode.entry.rate;
            observedRevision = revision;
        } finally {
            release(false);
        }

        return new Conversion(amount / fromRate * toRate,
                observedRevision, observationTime);
    }

    public int prune() {
        acquire(true);
        try {
            long now = clock.now();
            int removed = 0;
            for (int i = 0; i < buckets.length; i++) {
                for (Node node = buckets[i]; node != null; node = node.next) {
                    if (node.entry.expiration <= now) {
                        removed++;
                    }
                }
            }
            if (removed == 0) {
                return 0;
            }
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }

            for (int i = 0; i < buckets.length; i++) {
                Node previous = null;
                Node node = buckets[i];
                while (node != null) {
                    Node next = node.next;
                    if (node.entry.expiration <= now) {
                        if (previous == null) {
                            buckets[i] = next;
                        } else {
                            previous.next = next;
                        }
                    } else {
                        previous = node;
                    }
                    node = next;
                }
            }
            size -= removed;
            revision++;
            return removed;
        } finally {
            release(true);
        }
    }

    public Snapshot snapshot() {
        acquire(false);
        try {
            long now = clock.now();
            Entry[] entries = new Entry[size];
            int index = 0;
            for (int i = 0; i < buckets.length; i++) {
                for (Node node = buckets[i]; node != null; node = node.next) {
                    Entry entry = node.entry;
                    entries[index++] = new Entry(
                            entry.currency, entry.rate, entry.expiration);
                }
            }
            return new Snapshot(entries, revision, now);
        } finally {
            release(false);
        }
    }

    private static void validateCurrency(String currency) {
        if (currency == null || currency.length() == 0) {
            throw new IllegalArgumentException("currency must not be null or empty");
        }
    }

    private static int indexFor(String currency, int length) {
        return (currency.hashCode() & 0x7fffffff) % length;
    }

    private Node find(String currency) {
        int index = indexFor(currency, buckets.length);
        for (Node node = buckets[index]; node != null; node = node.next) {
            if (node.entry.currency.equals(currency)) {
                return node;
            }
        }
        return null;
    }

    // FIFO admission permits concurrent readers while preventing writer starvation.
    private void acquire(boolean write) {
        Waiter waiter = new Waiter();
        boolean interrupted = false;
        synchronized (gate) {
            if (lastWaiter == null) {
                firstWaiter = waiter;
            } else {
                lastWaiter.next = waiter;
            }
            lastWaiter = waiter;

            while (firstWaiter != waiter || activeWriter ||
                    (write && activeReaders != 0)) {
                try {
                    gate.wait();
                } catch (InterruptedException exception) {
                    interrupted = true;
                }
            }

            firstWaiter = waiter.next;
            if (firstWaiter == null) {
                lastWaiter = null;
            }
            if (write) {
                activeWriter = true;
            } else {
                activeReaders++;
            }
            gate.notifyAll();
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void release(boolean write) {
        synchronized (gate) {
            if (write) {
                activeWriter = false;
            } else {
                activeReaders--;
            }
            gate.notifyAll();
        }
    }
}

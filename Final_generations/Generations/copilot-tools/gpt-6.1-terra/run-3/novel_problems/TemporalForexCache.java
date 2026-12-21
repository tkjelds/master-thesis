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
        public final long expirationTime;

        private Entry(String currency, double rate, long expirationTime) {
            this.currency = currency;
            this.rate = rate;
            this.expirationTime = expirationTime;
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

    private static final int STRIPE_COUNT = 64;

    private static final class Node {
        final String currency;
        Entry entry;
        Node next;

        Node(String currency) {
            this.currency = currency;
        }
    }

    private static final class Stripe {
        Node head;
    }

    private static final class CapturedConversion {
        final Entry from;
        final Entry to;
        final long revision;
        final long observationTime;

        CapturedConversion(Entry from, Entry to, long revision, long observationTime) {
            this.from = from;
            this.to = to;
            this.revision = revision;
            this.observationTime = observationTime;
        }
    }

    private interface Operation<T> {
        T run();
    }

    private final Clock clock;
    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];
    private final Object revisionLock = new Object();
    private long revision;

    public TemporalForexCache(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    public void updateRate(String currency, double rate, long ttl) {
        updateRatesBatch(new String[] { currency }, new double[] { rate }, ttl);
    }

    public void updateRatesBatch(String[] currencies, double[] rates, final long ttl) {
        if (currencies == null || rates == null ||
                currencies.length == 0 || currencies.length != rates.length) {
            throw new IllegalArgumentException("invalid batch arrays");
        }
        if (ttl <= 0) {
            throw new IllegalArgumentException("ttl must be positive");
        }

        final String[] names = currencies.clone();
        final double[] values = rates.clone();
        boolean[] selected = new boolean[STRIPE_COUNT];
        int[] buckets = new int[names.length];
        int[] next = new int[names.length];

        for (int i = 0; i < names.length; i++) {
            validateCurrency(names[i]);
            if (!validRate(values[i])) {
                throw new IllegalArgumentException("invalid rate");
            }

            int bucket = positiveHash(names[i]) % buckets.length;
            for (int link = buckets[bucket]; link != 0; link = next[link - 1]) {
                if (names[i].equals(names[link - 1])) {
                    throw new IllegalArgumentException("duplicate currency");
                }
            }
            next[i] = buckets[bucket];
            buckets[bucket] = i + 1;
            selected[stripeIndex(names[i])] = true;
        }

        int[] indices = selectedIndices(selected);
        withStripes(indices, 0, new Operation<Void>() {
            public Void run() {
                Node[] nodes = new Node[names.length];
                boolean[] newNodes = new boolean[names.length];
                Entry[] entries = new Entry[names.length];

                for (int i = 0; i < names.length; i++) {
                    Node node = find(stripes[stripeIndex(names[i])], names[i]);
                    if (node == null) {
                        node = new Node(names[i]);
                        newNodes[i] = true;
                    }
                    nodes[i] = node;
                }

                synchronized (revisionLock) {
                    long now = clock.now();
                    if (ttl > Long.MAX_VALUE - now) {
                        throw new ArithmeticException("expiration overflow");
                    }
                    if (revision == Long.MAX_VALUE) {
                        throw new ArithmeticException("revision overflow");
                    }

                    long expiration = now + ttl;
                    for (int i = 0; i < names.length; i++) {
                        entries[i] = new Entry(names[i], values[i], expiration);
                    }
                    for (int i = 0; i < names.length; i++) {
                        Node node = nodes[i];
                        node.entry = entries[i];
                        if (newNodes[i]) {
                            Stripe stripe = stripes[stripeIndex(names[i])];
                            node.next = stripe.head;
                            stripe.head = node;
                        }
                    }
                    revision++;
                }
                return null;
            }
        });
    }

    public Conversion convert(final String from, final String to, double amount) {
        validateCurrency(from);
        validateCurrency(to);
        if (amount < 0 || Double.isNaN(amount) || Double.isInfinite(amount)) {
            throw new IllegalArgumentException("invalid amount");
        }

        boolean[] selected = new boolean[STRIPE_COUNT];
        selected[stripeIndex(from)] = true;
        selected[stripeIndex(to)] = true;
        int[] indices = selectedIndices(selected);

        CapturedConversion captured = withStripes(indices, 0,
                new Operation<CapturedConversion>() {
                    public CapturedConversion run() {
                        Node fromNode = find(stripes[stripeIndex(from)], from);
                        Node toNode = find(stripes[stripeIndex(to)], to);
                        Entry fromEntry = fromNode == null ? null : fromNode.entry;
                        Entry toEntry = toNode == null ? null : toNode.entry;
                        synchronized (revisionLock) {
                            return new CapturedConversion(
                                    fromEntry, toEntry, revision, clock.now());
                        }
                    }
                });

        if (captured.from == null || captured.to == null ||
                captured.from.expirationTime <= captured.observationTime ||
                captured.to.expirationTime <= captured.observationTime) {
            throw new IllegalStateException("missing or expired rate");
        }

        double value = amount / captured.from.rate * captured.to.rate;
        return new Conversion(value, captured.revision, captured.observationTime);
    }

    public int prune() {
        return withStripes(allIndices(), 0, new Operation<Integer>() {
            public Integer run() {
                long now = clock.now();
                int count = 0;
                for (Stripe stripe : stripes) {
                    for (Node node = stripe.head; node != null; node = node.next) {
                        if (node.entry.expirationTime <= now) {
                            count++;
                        }
                    }
                }

                if (count == 0) {
                    return 0;
                }

                synchronized (revisionLock) {
                    if (revision == Long.MAX_VALUE) {
                        throw new ArithmeticException("revision overflow");
                    }
                    revision++;
                }

                for (Stripe stripe : stripes) {
                    Node previous = null;
                    Node node = stripe.head;
                    while (node != null) {
                        if (node.entry.expirationTime <= now) {
                            if (previous == null) {
                                stripe.head = node.next;
                            } else {
                                previous.next = node.next;
                            }
                        } else {
                            previous = node;
                        }
                        node = node.next;
                    }
                }
                return count;
            }
        });
    }

    public Snapshot snapshot() {
        return withStripes(allIndices(), 0, new Operation<Snapshot>() {
            public Snapshot run() {
                int count = 0;
                for (Stripe stripe : stripes) {
                    for (Node node = stripe.head; node != null; node = node.next) {
                        count++;
                    }
                }

                Entry[] entries = new Entry[count];
                int index = 0;
                for (Stripe stripe : stripes) {
                    for (Node node = stripe.head; node != null; node = node.next) {
                        Entry entry = node.entry;
                        entries[index++] = new Entry(
                                entry.currency, entry.rate, entry.expirationTime);
                    }
                }

                synchronized (revisionLock) {
                    return new Snapshot(entries, revision, clock.now());
                }
            }
        });
    }

    private static void validateCurrency(String currency) {
        if (currency == null || currency.length() == 0) {
            throw new IllegalArgumentException("invalid currency");
        }
    }

    private static boolean validRate(double rate) {
        return rate > 0 && !Double.isInfinite(rate) && !Double.isNaN(rate);
    }

    private static int positiveHash(String currency) {
        return currency.hashCode() & Integer.MAX_VALUE;
    }

    private static int stripeIndex(String currency) {
        return positiveHash(currency) % STRIPE_COUNT;
    }

    private static Node find(Stripe stripe, String currency) {
        for (Node node = stripe.head; node != null; node = node.next) {
            if (node.currency.equals(currency)) {
                return node;
            }
        }
        return null;
    }

    private static int[] selectedIndices(boolean[] selected) {
        int count = 0;
        for (boolean value : selected) {
            if (value) {
                count++;
            }
        }
        int[] indices = new int[count];
        int position = 0;
        for (int i = 0; i < selected.length; i++) {
            if (selected[i]) {
                indices[position++] = i;
            }
        }
        return indices;
    }

    private static int[] allIndices() {
        int[] indices = new int[STRIPE_COUNT];
        for (int i = 0; i < indices.length; i++) {
            indices[i] = i;
        }
        return indices;
    }

    private <T> T withStripes(int[] indices, int position, Operation<T> operation) {
        if (position == indices.length) {
            return operation.run();
        }
        synchronized (stripes[indices[position]]) {
            return withStripes(indices, position + 1, operation);
        }
    }
}

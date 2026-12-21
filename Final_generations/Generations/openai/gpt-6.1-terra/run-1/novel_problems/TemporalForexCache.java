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

        public double value() {
            return value;
        }

        public long revision() {
            return revision;
        }

        public long observationTime() {
            return observationTime;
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

        public String currency() {
            return currency;
        }

        public double rate() {
            return rate;
        }

        public long expiration() {
            return expiration;
        }
    }

    public static final class Snapshot {
        public final long revision;
        public final long observationTime;
        private final Entry[] entries;

        private Snapshot(Entry[] entries, long revision, long observationTime) {
            this.entries = entries;
            this.revision = revision;
            this.observationTime = observationTime;
        }

        public Entry[] entries() {
            return entries.clone();
        }

        public long revision() {
            return revision;
        }

        public long observationTime() {
            return observationTime;
        }
    }

    private static final class State {
        final Entry[] entries;
        final long revision;

        State(Entry[] entries, long revision) {
            this.entries = entries;
            this.revision = revision;
        }
    }

    private static final class Capture {
        final State state;
        final long time;

        Capture(State state, long time) {
            this.state = state;
            this.time = time;
        }
    }

    /*
     * Readers share access to the state/time capture. Writers have exclusive
     * access while publishing a new immutable state. A waiting writer prevents
     * new readers from entering, so writers cannot be starved by readers.
     */
    private final Object gate = new Object();
    private int activeReaders;
    private int waitingWriters;
    private boolean activeWriter;

    private final Clock clock;
    private State state;

    public TemporalForexCache(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
        this.state = new State(new Entry[0], 0L);
    }

    public void updateRate(String currency, double rate, long ttl) {
        updateRatesBatch(new String[] { currency }, new double[] { rate }, ttl);
    }

    public void updateRatesBatch(String[] currencies, double[] rates, long ttl) {
        if (currencies == null || rates == null) {
            throw new IllegalArgumentException("arrays must not be null");
        }
        if (currencies.length == 0 || currencies.length != rates.length) {
            throw new IllegalArgumentException("arrays must be nonempty and have equal lengths");
        }
        if (ttl <= 0) {
            throw new IllegalArgumentException("ttl must be positive");
        }

        String[] names = currencies.clone();
        double[] values = rates.clone();

        for (int i = 0; i < names.length; i++) {
            validateCurrency(names[i]);
            if (!(values[i] > 0.0) || !Double.isFinite(values[i])) {
                throw new IllegalArgumentException("rate must be positive and finite");
            }
        }

        sortPairs(names, values);
        for (int i = 1; i < names.length; i++) {
            if (names[i - 1].equals(names[i])) {
                throw new IllegalArgumentException("duplicate currency");
            }
        }

        acquireWrite();
        try {
            long now = clock.now();
            if (now > Long.MAX_VALUE - ttl) {
                throw new ArithmeticException("expiration overflow");
            }
            if (state.revision == Long.MAX_VALUE) {
                throw new ArithmeticException("revision overflow");
            }

            long expiration = now + ttl;
            Entry[] oldEntries = state.entries;

            int oldIndex = 0;
            int batchIndex = 0;
            long resultSize = oldEntries.length;
            while (batchIndex < names.length) {
                while (oldIndex < oldEntries.length
                        && oldEntries[oldIndex].currency.compareTo(names[batchIndex]) < 0) {
                    oldIndex++;
                }
                if (oldIndex == oldEntries.length
                        || !oldEntries[oldIndex].currency.equals(names[batchIndex])) {
                    resultSize++;
                }
                batchIndex++;
            }
            if (resultSize > Integer.MAX_VALUE) {
                throw new IllegalStateException("too many currencies");
            }

            Entry[] replacement = new Entry[(int) resultSize];
            oldIndex = 0;
            batchIndex = 0;
            int out = 0;
            while (oldIndex < oldEntries.length && batchIndex < names.length) {
                int comparison = oldEntries[oldIndex].currency.compareTo(names[batchIndex]);
                if (comparison < 0) {
                    replacement[out++] = oldEntries[oldIndex++];
                } else {
                    if (comparison == 0) {
                        oldIndex++;
                    }
                    replacement[out++] = new Entry(
                            names[batchIndex], values[batchIndex], expiration);
                    batchIndex++;
                }
            }
            while (oldIndex < oldEntries.length) {
                replacement[out++] = oldEntries[oldIndex++];
            }
            while (batchIndex < names.length) {
                replacement[out++] = new Entry(
                        names[batchIndex], values[batchIndex], expiration);
                batchIndex++;
            }

            state = new State(replacement, state.revision + 1);
        } finally {
            releaseWrite();
        }
    }

    public Conversion convert(String from, String to, double amount) {
        validateCurrency(from);
        validateCurrency(to);
        if (amount < 0.0 || !Double.isFinite(amount)) {
            throw new IllegalArgumentException("amount must be nonnegative and finite");
        }

        Capture capture = capture();
        Entry fromEntry = find(capture.state.entries, from);
        Entry toEntry = find(capture.state.entries, to);
        if (fromEntry == null || toEntry == null
                || fromEntry.expiration <= capture.time
                || toEntry.expiration <= capture.time) {
            throw new IllegalStateException("missing or expired rate");
        }

        double value = amount / fromEntry.rate * toEntry.rate;
        return new Conversion(value, capture.state.revision, capture.time);
    }

    public int prune() {
        acquireWrite();
        try {
            long now = clock.now();
            Entry[] oldEntries = state.entries;
            int removed = 0;
            for (int i = 0; i < oldEntries.length; i++) {
                if (oldEntries[i].expiration <= now) {
                    removed++;
                }
            }

            if (removed == 0) {
                return 0;
            }
            if (state.revision == Long.MAX_VALUE) {
                throw new ArithmeticException("revision overflow");
            }

            Entry[] replacement = new Entry[oldEntries.length - removed];
            int out = 0;
            for (int i = 0; i < oldEntries.length; i++) {
                if (oldEntries[i].expiration > now) {
                    replacement[out++] = oldEntries[i];
                }
            }
            state = new State(replacement, state.revision + 1);
            return removed;
        } finally {
            releaseWrite();
        }
    }

    public Snapshot snapshot() {
        Capture capture = capture();
        Entry[] source = capture.state.entries;
        Entry[] copy = new Entry[source.length];
        for (int i = 0; i < source.length; i++) {
            Entry entry = source[i];
            copy[i] = new Entry(entry.currency, entry.rate, entry.expiration);
        }
        return new Snapshot(copy, capture.state.revision, capture.time);
    }

    private Capture capture() {
        acquireRead();
        try {
            State capturedState = state;
            long now = clock.now();
            return new Capture(capturedState, now);
        } finally {
            releaseRead();
        }
    }

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (gate) {
            while (activeWriter || waitingWriters > 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            activeReaders++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseRead() {
        synchronized (gate) {
            activeReaders--;
            if (activeReaders == 0) {
                gate.notifyAll();
            }
        }
    }

    private void acquireWrite() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            try {
                while (activeWriter || activeReaders > 0) {
                    try {
                        gate.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                activeWriter = true;
            } finally {
                waitingWriters--;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void releaseWrite() {
        synchronized (gate) {
            activeWriter = false;
            gate.notifyAll();
        }
    }

    private static void validateCurrency(String currency) {
        if (currency == null || currency.length() == 0) {
            throw new IllegalArgumentException("currency must not be null or empty");
        }
    }

    private static Entry find(Entry[] entries, String currency) {
        int low = 0;
        int high = entries.length - 1;
        while (low <= high) {
            int middle = low + (high - low) / 2;
            int comparison = entries[middle].currency.compareTo(currency);
            if (comparison < 0) {
                low = middle + 1;
            } else if (comparison > 0) {
                high = middle - 1;
            } else {
                return entries[middle];
            }
        }
        return null;
    }

    private static void sortPairs(String[] names, double[] values) {
        int length = names.length;
        for (int i = length / 2 - 1; i >= 0; i--) {
            siftDown(names, values, i, length);
        }
        for (int end = length - 1; end > 0; end--) {
            swap(names, values, 0, end);
            siftDown(names, values, 0, end);
        }
    }

    private static void siftDown(String[] names, double[] values, int root, int size) {
        while (root < size / 2) {
            int child = root * 2 + 1;
            if (child + 1 < size && names[child].compareTo(names[child + 1]) < 0) {
                child++;
            }
            if (names[root].compareTo(names[child]) >= 0) {
                return;
            }
            swap(names, values, root, child);
            root = child;
        }
    }

    private static void swap(String[] names, double[] values, int a, int b) {
        String name = names[a];
        names[a] = names[b];
        names[b] = name;

        double value = values[a];
        values[a] = values[b];
        values[b] = value;
    }
}

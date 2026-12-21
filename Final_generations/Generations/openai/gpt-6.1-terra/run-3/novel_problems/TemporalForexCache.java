@TemporalForexCache.ThreadSafe
public final class TemporalForexCache {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public record Conversion(double value, long revision, long observationTime) {}

    public record Entry(String currency, double rate, long expiration) {}

    public static final class Snapshot {
        private final Entry[] entries;
        private final long revision;
        private final long observationTime;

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

    private static final class Observation {
        final State state;
        final long time;

        Observation(State state, long time) {
            this.state = state;
            this.time = time;
        }
    }

    private final Clock clock;
    private final Object gate = new Object();

    // Access to these lock fields is protected by gate.
    private int readers;
    private int waitingWriters;
    private boolean writerActive;

    // Access to state is protected by the shared/exclusive lock.
    // Each published State and its entries are immutable.
    private State state = new State(new Entry[0], 0);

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
        if (currencies == null || rates == null
                || currencies.length == 0 || currencies.length != rates.length) {
            throw new IllegalArgumentException("invalid batch arrays");
        }
        if (ttl <= 0) {
            throw new IllegalArgumentException("ttl must be positive");
        }

        String[] names = currencies.clone();
        double[] values = rates.clone();

        for (int i = 0; i < names.length; i++) {
            validateCurrency(names[i]);
            if (!(values[i] > 0.0) || values[i] > Double.MAX_VALUE) {
                throw new IllegalArgumentException("rate must be positive and finite");
            }
            for (int j = 0; j < i; j++) {
                if (names[i].equals(names[j])) {
                    throw new IllegalArgumentException("duplicate currency");
                }
            }
        }

        enterWrite();
        try {
            long now = clock.now();
            if (ttl > Long.MAX_VALUE - now) {
                throw new IllegalArgumentException("expiration overflow");
            }
            State old = state;
            if (old.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            long expiration = now + ttl;

            int additions = 0;
            for (int i = 0; i < names.length; i++) {
                if (find(old.entries, names[i]) < 0) {
                    additions++;
                }
            }
            if (additions > Integer.MAX_VALUE - old.entries.length) {
                throw new IllegalStateException("too many currencies");
            }

            Entry[] next = new Entry[old.entries.length + additions];
            for (int i = 0; i < old.entries.length; i++) {
                Entry existing = old.entries[i];
                int batchIndex = findName(names, existing.currency());
                next[i] = batchIndex < 0
                        ? existing
                        : new Entry(names[batchIndex], values[batchIndex], expiration);
            }

            int position = old.entries.length;
            for (int i = 0; i < names.length; i++) {
                if (find(old.entries, names[i]) < 0) {
                    next[position++] = new Entry(names[i], values[i], expiration);
                }
            }

            state = new State(next, old.revision + 1);
        } finally {
            exitWrite();
        }
    }

    public Conversion convert(String from, String to, double amount) {
        validateCurrency(from);
        validateCurrency(to);
        if (!(amount >= 0.0) || amount > Double.MAX_VALUE) {
            throw new IllegalArgumentException("amount must be nonnegative and finite");
        }

        Observation observation = observe();
        Entry[] entries = observation.state.entries;
        int fromIndex = find(entries, from);
        int toIndex = find(entries, to);

        if (fromIndex < 0 || toIndex < 0) {
            throw new IllegalStateException("missing rate");
        }
        Entry fromEntry = entries[fromIndex];
        Entry toEntry = entries[toIndex];
        if (fromEntry.expiration() <= observation.time
                || toEntry.expiration() <= observation.time) {
            throw new IllegalStateException("expired rate");
        }

        double value = amount / fromEntry.rate() * toEntry.rate();
        return new Conversion(value, observation.state.revision, observation.time);
    }

    public int prune() {
        enterWrite();
        try {
            long now = clock.now();
            State old = state;
            int removed = 0;
            for (int i = 0; i < old.entries.length; i++) {
                if (old.entries[i].expiration() <= now) {
                    removed++;
                }
            }
            if (removed == 0) {
                return 0;
            }
            if (old.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }

            Entry[] next = new Entry[old.entries.length - removed];
            int position = 0;
            for (int i = 0; i < old.entries.length; i++) {
                if (old.entries[i].expiration() > now) {
                    next[position++] = old.entries[i];
                }
            }
            state = new State(next, old.revision + 1);
            return removed;
        } finally {
            exitWrite();
        }
    }

    public Snapshot snapshot() {
        Observation observation = observe();
        Entry[] source = observation.state.entries;
        Entry[] copy = new Entry[source.length];
        for (int i = 0; i < source.length; i++) {
            Entry entry = source[i];
            copy[i] = new Entry(entry.currency(), entry.rate(), entry.expiration());
        }
        return new Snapshot(copy, observation.state.revision, observation.time);
    }

    private Observation observe() {
        enterRead();
        try {
            return new Observation(state, clock.now());
        } finally {
            exitRead();
        }
    }

    private static void validateCurrency(String currency) {
        if (currency == null || currency.length() == 0) {
            throw new IllegalArgumentException("currency must not be null or empty");
        }
    }

    private static int find(Entry[] entries, String currency) {
        for (int i = 0; i < entries.length; i++) {
            if (entries[i].currency().equals(currency)) {
                return i;
            }
        }
        return -1;
    }

    private static int findName(String[] names, String currency) {
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(currency)) {
                return i;
            }
        }
        return -1;
    }

    // Readers may proceed together. Waiting writers have priority over new
    // readers. Lock acquisition is uninterruptible; interruption is restored.
    private void enterRead() {
        boolean interrupted = false;
        synchronized (gate) {
            while (writerActive || waitingWriters > 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            readers++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void exitRead() {
        synchronized (gate) {
            readers--;
            if (readers == 0) {
                gate.notifyAll();
            }
        }
    }

    private void enterWrite() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            try {
                while (writerActive || readers > 0) {
                    try {
                        gate.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                writerActive = true;
            } finally {
                waitingWriters--;
                if (!writerActive) {
                    gate.notifyAll();
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void exitWrite() {
        synchronized (gate) {
            writerActive = false;
            gate.notifyAll();
        }
    }
}

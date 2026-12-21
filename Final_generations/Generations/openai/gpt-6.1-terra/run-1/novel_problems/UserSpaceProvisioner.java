@UserSpaceProvisioner.ThreadSafe
public final class UserSpaceProvisioner {
    @interface ThreadSafe {}

    public interface Installer {
        String[] install(String user, String[] configuration);
    }

    public enum State {
        PENDING, INSTALLING, ACTIVE, FAILED
    }

    public static final class Snapshot {
        public final State state;
        public final long generation;
        private final String[] manifest;

        private Snapshot(State state, long generation, String[] manifest) {
            this.state = state;
            this.generation = generation;
            this.manifest = copyArray(manifest);
        }

        public State getState() {
            return state;
        }

        public long getGeneration() {
            return generation;
        }

        public String[] getManifest() {
            return copyArray(manifest);
        }
    }

    public static final class Metrics {
        public final long pending;
        public final long installing;
        public final long active;
        public final long failed;
        public final long total;

        private Metrics(long pending, long installing, long active, long failed) {
            this.pending = pending;
            this.installing = installing;
            this.active = active;
            this.failed = failed;
            this.total = pending + installing + active + failed;
        }

        public long getPending() {
            return pending;
        }

        public long getInstalling() {
            return installing;
        }

        public long getActive() {
            return active;
        }

        public long getFailed() {
            return failed;
        }

        public long getTotal() {
            return total;
        }
    }

    private static final int STRIPE_COUNT = 32;
    private static final int WAITING = 0;
    private static final int SUCCEEDED = 1;
    private static final int ATTEMPT_FAILED = 2;
    private static final int SUPERSEDED = 3;

    private static final class Attempt {
        int outcome = WAITING;
        String[] manifest;
        Throwable failure;
    }

    private static final class Entry {
        final String user;
        final int hash;
        Entry next;

        State state = State.PENDING;
        long generation = 1;
        String[] configuration;
        String[] manifest;
        Throwable failure;
        Attempt attempt;

        Entry(String user, int hash, String[] configuration) {
            this.user = user;
            this.hash = hash;
            this.configuration = configuration;
        }
    }

    private static final class Stripe {
        Entry[] buckets = new Entry[16];
        int size;
        final long[] counts = new long[State.values().length];
    }

    private final Installer installer;
    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    public UserSpaceProvisioner(Installer installer) {
        if (installer == null) {
            throw new IllegalArgumentException("Installer must not be null");
        }
        this.installer = installer;
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    public void register(String user, String[] configuration) {
        validateUser(user);
        String[] copiedConfiguration = copyConfiguration(configuration);
        int hash = hash(user);
        Stripe stripe = stripeFor(hash);

        synchronized (stripe) {
            if (find(stripe, user, hash) != null) {
                throw new IllegalArgumentException("User already exists: " + user);
            }
            if (stripe.size >= stripe.buckets.length - stripe.buckets.length / 4
                    && stripe.buckets.length < (1 << 25)) {
                resize(stripe);
            }
            Entry entry = new Entry(user, hash, copiedConfiguration);
            int index = bucketIndex(hash, stripe.buckets.length);
            entry.next = stripe.buckets[index];
            stripe.buckets[index] = entry;
            stripe.size++;
            stripe.counts[State.PENDING.ordinal()]++;
        }
    }

    public String[] activate(String user) throws InterruptedException {
        validateUser(user);
        int hash = hash(user);
        Stripe stripe = stripeFor(hash);
        Entry entry;
        Attempt attempt;
        String[] configuration;

        synchronized (stripe) {
            entry = requireEntry(stripe, user, hash);

            if (entry.state == State.ACTIVE) {
                return copyArray(entry.manifest);
            }
            if (entry.state == State.FAILED) {
                throw propagate(entry.failure);
            }
            if (entry.state == State.INSTALLING) {
                attempt = entry.attempt;
                while (attempt.outcome == WAITING) {
                    stripe.wait();
                }
                return attemptResult(attempt);
            }

            attempt = new Attempt();
            configuration = entry.configuration;
            entry.attempt = attempt;
            changeState(stripe, entry, State.INSTALLING);
        }

        return runAttempt(stripe, entry, attempt, configuration);
    }

    public String[] reinstall(String user, String[] configuration)
            throws InterruptedException {
        validateUser(user);
        String[] copiedConfiguration = copyConfiguration(configuration);
        int hash = hash(user);
        Stripe stripe = stripeFor(hash);
        Attempt newAttempt = new Attempt();
        Entry entry;

        synchronized (stripe) {
            entry = requireEntry(stripe, user, hash);
            if (entry.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("Generation overflow for user: " + user);
            }

            if (entry.state == State.INSTALLING) {
                Attempt oldAttempt = entry.attempt;
                oldAttempt.failure =
                        new IllegalStateException("Installation superseded for user: " + user);
                oldAttempt.outcome = SUPERSEDED;
            }

            entry.generation++;
            entry.configuration = copiedConfiguration;
            entry.manifest = null;
            entry.failure = null;
            entry.attempt = newAttempt;
            changeState(stripe, entry, State.INSTALLING);
            stripe.notifyAll();
        }

        return runAttempt(stripe, entry, newAttempt, copiedConfiguration);
    }

    public Snapshot verify(String user) {
        validateUser(user);
        int hash = hash(user);
        Stripe stripe = stripeFor(hash);

        synchronized (stripe) {
            Entry entry = requireEntry(stripe, user, hash);
            return new Snapshot(entry.state, entry.generation, entry.manifest);
        }
    }

    public Metrics snapshotMetrics() {
        return snapshotMetricsLocked(0);
    }

    private Metrics snapshotMetricsLocked(int index) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return snapshotMetricsLocked(index + 1);
            }
        }

        long pending = 0;
        long installing = 0;
        long active = 0;
        long failed = 0;
        for (int i = 0; i < stripes.length; i++) {
            long[] counts = stripes[i].counts;
            pending += counts[State.PENDING.ordinal()];
            installing += counts[State.INSTALLING.ordinal()];
            active += counts[State.ACTIVE.ordinal()];
            failed += counts[State.FAILED.ordinal()];
        }
        return new Metrics(pending, installing, active, failed);
    }

    private String[] runAttempt(
            Stripe stripe, Entry entry, Attempt attempt, String[] configuration) {
        String[] manifest = null;
        Throwable failure = null;

        try {
            String[] installed = installer.install(entry.user, copyArray(configuration));
            manifest = copyManifest(installed);
        } catch (Throwable problem) {
            if (problem instanceof RuntimeException || problem instanceof Error) {
                failure = problem;
            } else {
                failure = new IllegalStateException("Installer failed", problem);
            }
        }

        synchronized (stripe) {
            if (attempt.outcome == WAITING) {
                if (failure == null) {
                    attempt.manifest = manifest;
                    entry.manifest = manifest;
                    entry.failure = null;
                    changeState(stripe, entry, State.ACTIVE);
                    attempt.outcome = SUCCEEDED;
                } else {
                    attempt.failure = failure;
                    entry.manifest = null;
                    entry.failure = failure;
                    changeState(stripe, entry, State.FAILED);
                    attempt.outcome = ATTEMPT_FAILED;
                }
                stripe.notifyAll();
            }
            return attemptResult(attempt);
        }
    }

    private static String[] attemptResult(Attempt attempt) {
        if (attempt.outcome == SUCCEEDED) {
            return copyArray(attempt.manifest);
        }
        if (attempt.outcome == ATTEMPT_FAILED || attempt.outcome == SUPERSEDED) {
            throw propagate(attempt.failure);
        }
        throw new IllegalStateException("Installation has not completed");
    }

    private static RuntimeException propagate(Throwable failure) {
        if (failure instanceof RuntimeException) {
            return (RuntimeException) failure;
        }
        if (failure instanceof Error) {
            throw (Error) failure;
        }
        return new IllegalStateException("Installation failed", failure);
    }

    private static void changeState(Stripe stripe, Entry entry, State newState) {
        if (entry.state != newState) {
            stripe.counts[entry.state.ordinal()]--;
            stripe.counts[newState.ordinal()]++;
            entry.state = newState;
        }
    }

    private static void validateUser(String user) {
        if (user == null || user.length() == 0) {
            throw new IllegalArgumentException("User must not be null or empty");
        }
    }

    private static String[] copyConfiguration(String[] configuration) {
        if (configuration == null) {
            throw new IllegalArgumentException("Configuration must not be null");
        }
        String[] copy = new String[configuration.length];
        for (int i = 0; i < configuration.length; i++) {
            String value = configuration[i];
            if (value == null) {
                throw new IllegalArgumentException("Configuration entries must not be null");
            }
            copy[i] = value;
        }
        return copy;
    }

    private static String[] copyManifest(String[] manifest) {
        if (manifest == null) {
            throw new IllegalStateException("Installer returned a null manifest");
        }
        String[] copy = new String[manifest.length];
        for (int i = 0; i < manifest.length; i++) {
            String value = manifest[i];
            if (value == null) {
                throw new IllegalStateException("Installer returned a null manifest entry");
            }
            copy[i] = value;
        }
        return copy;
    }

    private static String[] copyArray(String[] array) {
        if (array == null) {
            return null;
        }
        String[] copy = new String[array.length];
        for (int i = 0; i < array.length; i++) {
            copy[i] = array[i];
        }
        return copy;
    }

    private static int hash(String user) {
        int hash = user.hashCode();
        return hash ^ (hash >>> 16);
    }

    private Stripe stripeFor(int hash) {
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static int bucketIndex(int hash, int length) {
        return (hash >>> 5) & (length - 1);
    }

    private static Entry find(Stripe stripe, String user, int hash) {
        int index = bucketIndex(hash, stripe.buckets.length);
        Entry entry = stripe.buckets[index];
        while (entry != null) {
            if (entry.hash == hash && entry.user.equals(user)) {
                return entry;
            }
            entry = entry.next;
        }
        return null;
    }

    private static Entry requireEntry(Stripe stripe, String user, int hash) {
        Entry entry = find(stripe, user, hash);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown user: " + user);
        }
        return entry;
    }

    private static void resize(Stripe stripe) {
        Entry[] oldBuckets = stripe.buckets;
        Entry[] newBuckets = new Entry[oldBuckets.length * 2];
        for (int i = 0; i < oldBuckets.length; i++) {
            Entry entry = oldBuckets[i];
            while (entry != null) {
                Entry next = entry.next;
                int index = bucketIndex(entry.hash, newBuckets.length);
                entry.next = newBuckets[index];
                newBuckets[index] = entry;
                entry = next;
            }
        }
        stripe.buckets = newBuckets;
    }
}

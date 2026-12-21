@UserSpaceProvisioner.ThreadSafe
public final class UserSpaceProvisioner {
    @interface ThreadSafe {}

    public interface Installer {
        String[] install(String user, String[] configuration);
    }

    public enum UserState {
        PENDING,
        INSTALLING,
        ACTIVE,
        FAILED
    }

    public static final class UserSnapshot {
        public final UserState status;
        public final long generation;
        public final String[] manifest;

        private UserSnapshot(UserState status, long generation, String[] manifest) {
            this.status = status;
            this.generation = generation;
            this.manifest = copy(manifest);
        }
    }

    public static final class Metrics {
        public final int pending;
        public final int installing;
        public final int active;
        public final int failed;
        public final int totalUsers;

        private Metrics(int pending, int installing, int active, int failed, int totalUsers) {
            this.pending = pending;
            this.installing = installing;
            this.active = active;
            this.failed = failed;
            this.totalUsers = totalUsers;
        }
    }

    private static final class UserRecord {
        final String user;
        UserRecord next;
        UserState state = UserState.PENDING;
        long generation = 1;
        String[] configuration;
        String[] manifest;
        Attempt currentAttempt;

        UserRecord(String user, String[] configuration) {
            this.user = user;
            this.configuration = configuration;
        }
    }

    private static final class Attempt {
        final long generation;
        final String[] configuration;
        final Thread installerThread;
        boolean complete;
        boolean superseded;
        Throwable failure;
        String[] manifest;

        Attempt(long generation, String[] configuration) {
            this.generation = generation;
            this.configuration = configuration;
            this.installerThread = Thread.currentThread();
        }
    }

    private static final class MetricCounter {
        int pending;
        int installing;
        int active;
        int failed;
    }

    private final Object registryMonitor = new Object();
    private final Installer installer;
    private UserRecord[] buckets = new UserRecord[16];
    private int userCount;

    public UserSpaceProvisioner(Installer installer) {
        if (installer == null) {
            throw new IllegalArgumentException("installer must not be null");
        }
        this.installer = installer;
    }

    public void register(String user, String[] configuration) {
        validateUser(user);
        String[] copiedConfiguration = copyConfiguration(configuration);

        synchronized (registryMonitor) {
            int index = bucketIndex(user, buckets.length);
            for (UserRecord record = buckets[index]; record != null; record = record.next) {
                if (record.user.equals(user)) {
                    throw new IllegalArgumentException("user is already registered");
                }
            }

            if (userCount + 1 > (buckets.length * 3) / 4) {
                resizeBuckets();
                index = bucketIndex(user, buckets.length);
            }

            UserRecord record = new UserRecord(user, copiedConfiguration);
            record.next = buckets[index];
            buckets[index] = record;
            userCount++;
        }
    }

    public String[] activate(String user) throws InterruptedException {
        UserRecord record = requireUser(user);
        Attempt attempt;
        boolean runInstaller = false;

        synchronized (record) {
            if (record.state == UserState.ACTIVE) {
                return copy(record.manifest);
            }
            if (record.state == UserState.FAILED) {
                throwFailure(record.currentAttempt.failure);
            }
            if (record.state == UserState.INSTALLING) {
                attempt = record.currentAttempt;
                if (attempt.installerThread == Thread.currentThread()) {
                    throw new IllegalStateException("installer callback cannot activate its own user");
                }
            } else {
                attempt = new Attempt(record.generation, copy(record.configuration));
                record.currentAttempt = attempt;
                record.state = UserState.INSTALLING;
                runInstaller = true;
            }
        }

        if (runInstaller) {
            executeInstallation(record, attempt);
        }
        return awaitAttempt(record, attempt);
    }

    public String[] reinstall(String user, String[] configuration) {
        UserRecord record = requireUser(user);
        String[] copiedConfiguration = copyConfiguration(configuration);
        Attempt attempt;

        synchronized (record) {
            if (record.state == UserState.INSTALLING
                    && record.currentAttempt.installerThread == Thread.currentThread()) {
                throw new IllegalStateException("installer callback cannot reinstall its own user");
            }
            if (record.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("user generation overflow");
            }

            long nextGeneration = record.generation + 1;
            attempt = new Attempt(nextGeneration, copiedConfiguration);

            if (record.state == UserState.INSTALLING) {
                Attempt supersededAttempt = record.currentAttempt;
                supersededAttempt.superseded = true;
                supersededAttempt.complete = true;
                record.notifyAll();
            }

            record.generation = nextGeneration;
            record.configuration = copiedConfiguration;
            record.manifest = null;
            record.currentAttempt = attempt;
            record.state = UserState.INSTALLING;
        }

        executeInstallation(record, attempt);
        return completedAttemptResult(attempt);
    }

    public UserSnapshot verify(String user) {
        UserRecord record = requireUser(user);
        synchronized (record) {
            return new UserSnapshot(record.state, record.generation, record.manifest);
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (registryMonitor) {
            UserRecord[] records = new UserRecord[userCount];
            int position = 0;
            for (int i = 0; i < buckets.length; i++) {
                for (UserRecord record = buckets[i]; record != null; record = record.next) {
                    records[position++] = record;
                }
            }
            return countWithLocks(records, 0, new MetricCounter());
        }
    }

    private void executeInstallation(UserRecord record, Attempt attempt) {
        String[] installedManifest;
        try {
            String[] supplied = installer.install(record.user, copy(attempt.configuration));
            installedManifest = copyManifest(supplied);
        } catch (RuntimeException exception) {
            completeFailure(record, attempt, exception);
            return;
        } catch (Error error) {
            completeFailure(record, attempt, error);
            return;
        }

        synchronized (record) {
            if (record.currentAttempt != attempt || record.generation != attempt.generation) {
                return;
            }

            record.manifest = copy(installedManifest);
            record.state = UserState.ACTIVE;
            attempt.manifest = copy(installedManifest);
            attempt.complete = true;
            record.notifyAll();
        }
    }

    private void completeFailure(UserRecord record, Attempt attempt, Throwable failure) {
        synchronized (record) {
            if (record.currentAttempt != attempt || record.generation != attempt.generation) {
                return;
            }

            record.manifest = null;
            record.state = UserState.FAILED;
            attempt.failure = failure;
            attempt.complete = true;
            record.notifyAll();
        }
    }

    private String[] awaitAttempt(UserRecord record, Attempt attempt) throws InterruptedException {
        synchronized (record) {
            while (!attempt.complete) {
                record.wait();
            }
            return attemptResult(attempt);
        }
    }

    private String[] completedAttemptResult(Attempt attempt) {
        synchronized (attempt) {
            return attemptResult(attempt);
        }
    }

    private static String[] attemptResult(Attempt attempt) {
        if (attempt.superseded) {
            throw new IllegalStateException("installation attempt was superseded");
        }
        if (attempt.failure != null) {
            throwFailure(attempt.failure);
        }
        return copy(attempt.manifest);
    }

    private static void throwFailure(Throwable failure) {
        if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        }
        if (failure instanceof Error) {
            throw (Error) failure;
        }
        throw new IllegalStateException("installation failed");
    }

    private UserRecord requireUser(String user) {
        validateUser(user);
        synchronized (registryMonitor) {
            int index = bucketIndex(user, buckets.length);
            for (UserRecord record = buckets[index]; record != null; record = record.next) {
                if (record.user.equals(user)) {
                    return record;
                }
            }
        }
        throw new IllegalArgumentException("unknown user");
    }

    private void resizeBuckets() {
        if (buckets.length > Integer.MAX_VALUE / 2) {
            throw new IllegalStateException("too many users");
        }

        UserRecord[] resized = new UserRecord[buckets.length * 2];
        for (int i = 0; i < buckets.length; i++) {
            UserRecord record = buckets[i];
            while (record != null) {
                UserRecord next = record.next;
                int index = bucketIndex(record.user, resized.length);
                record.next = resized[index];
                resized[index] = record;
                record = next;
            }
        }
        buckets = resized;
    }

    private Metrics countWithLocks(UserRecord[] records, int index, MetricCounter counter) {
        if (index == records.length) {
            return new Metrics(counter.pending, counter.installing, counter.active,
                    counter.failed, records.length);
        }

        synchronized (records[index]) {
            switch (records[index].state) {
                case PENDING:
                    counter.pending++;
                    break;
                case INSTALLING:
                    counter.installing++;
                    break;
                case ACTIVE:
                    counter.active++;
                    break;
                case FAILED:
                    counter.failed++;
                    break;
                default:
                    throw new IllegalStateException("unknown user state");
            }
            return countWithLocks(records, index + 1, counter);
        }
    }

    private static int bucketIndex(String user, int length) {
        return (user.hashCode() & 0x7fffffff) % length;
    }

    private static void validateUser(String user) {
        if (user == null || user.length() == 0) {
            throw new IllegalArgumentException("user must not be null or empty");
        }
    }

    private static String[] copyConfiguration(String[] configuration) {
        if (configuration == null) {
            throw new IllegalArgumentException("configuration must not be null");
        }
        for (int i = 0; i < configuration.length; i++) {
            if (configuration[i] == null) {
                throw new IllegalArgumentException("configuration entries must not be null");
            }
        }
        return copy(configuration);
    }

    private static String[] copyManifest(String[] manifest) {
        if (manifest == null) {
            throw new IllegalStateException("installer returned a null manifest");
        }
        for (int i = 0; i < manifest.length; i++) {
            if (manifest[i] == null) {
                throw new IllegalStateException("installer returned a manifest with a null entry");
            }
        }
        return copy(manifest);
    }

    private static String[] copy(String[] values) {
        if (values == null) {
            return null;
        }
        String[] result = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = values[i];
        }
        return result;
    }
}

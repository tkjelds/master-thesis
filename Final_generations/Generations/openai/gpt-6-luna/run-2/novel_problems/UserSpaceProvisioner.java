@UserSpaceProvisioner.ThreadSafe
public class UserSpaceProvisioner {
    @interface ThreadSafe {}

    public interface Installer {
        String[] install(String user, String[] configuration);
    }

    public enum State {
        PENDING,
        INSTALLING,
        ACTIVE,
        FAILED
    }

    public static final class StatusSnapshot {
        public final State state;
        public final long generation;
        public final String[] manifest;

        private StatusSnapshot(State state, long generation, String[] manifest) {
            this.state = state;
            this.generation = generation;
            this.manifest = manifest;
        }
    }

    public static final class MetricsSnapshot {
        public final long pending;
        public final long installing;
        public final long active;
        public final long failed;
        public final long totalUsers;

        private MetricsSnapshot(long pending, long installing, long active,
                                long failed, long totalUsers) {
            this.pending = pending;
            this.installing = installing;
            this.active = active;
            this.failed = failed;
            this.totalUsers = totalUsers;
        }
    }

    private static final class RegistryEntry {
        final String user;
        final UserRecord record;
        RegistryEntry next;

        RegistryEntry(String user, UserRecord record, RegistryEntry next) {
            this.user = user;
            this.record = record;
            this.next = next;
        }
    }

    private static final class CallbackEntry {
        final Thread thread;
        CallbackEntry next;

        CallbackEntry(Thread thread, CallbackEntry next) {
            this.thread = thread;
            this.next = next;
        }
    }

    private static final class UserRecord {
        final String user;
        State state = State.PENDING;
        long generation;
        String[] configuration;
        String[] manifest;
        Throwable failure;
        CallbackEntry callbacks;

        UserRecord(String user, String[] configuration) {
            this.user = user;
            this.configuration = configuration;
        }
    }

    private final Installer installer;
    private final Object registryLock = new Object();
    private final Object metricsLock = new Object();
    private RegistryEntry[] buckets = new RegistryEntry[16];
    private int registrySize;
    private final long[] stateCounts = new long[State.values().length];
    private long totalUsers;

    public UserSpaceProvisioner(Installer installer) {
        if (installer == null) {
            throw new IllegalArgumentException("installer must not be null");
        }
        this.installer = installer;
    }

    public void register(String user, String[] configuration) {
        validateUser(user);
        String[] copiedConfiguration = copyConfiguration(configuration);

        synchronized (registryLock) {
            if (findEntry(user) != null) {
                throw new IllegalArgumentException("user is already registered");
            }

            UserRecord record = new UserRecord(user, copiedConfiguration);
            int index = bucketIndex(user, buckets.length);
            buckets[index] = new RegistryEntry(user, record, buckets[index]);
            registrySize++;

            synchronized (metricsLock) {
                stateCounts[State.PENDING.ordinal()]++;
                totalUsers++;
            }

            if (registrySize > buckets.length * 3 / 4) {
                resizeRegistry();
            }
        }
    }

    public String[] activate(String user) throws InterruptedException {
        UserRecord record = findUser(user);

        for (;;) {
            boolean claim = false;
            long joinedGeneration = -1;

            synchronized (record) {
                rejectRecursiveCallback(record);

                if (record.state == State.ACTIVE) {
                    return copyArray(record.manifest);
                }
                if (record.state == State.FAILED) {
                    throwFailure(record.failure);
                }
                if (record.state == State.PENDING) {
                    claim = true;
                } else {
                    joinedGeneration = record.generation;
                    while (record.generation == joinedGeneration
                            && record.state == State.INSTALLING) {
                        record.wait();
                    }
                    if (record.generation != joinedGeneration) {
                        throw superseded();
                    }
                    if (record.state == State.ACTIVE) {
                        return copyArray(record.manifest);
                    }
                    if (record.state == State.FAILED) {
                        throwFailure(record.failure);
                    }
                }
            }

            if (claim) {
                CallbackEntry callbackEntry = claimPending(record);
                if (callbackEntry != null) {
                    return runAttempt(record, callbackEntry);
                }
            }
        }
    }

    public void reinstall(String user, String[] configuration) {
        validateUser(user);
        String[] copiedConfiguration = copyConfiguration(configuration);
        UserRecord record = findUser(user);
        CallbackEntry callbackEntry;

        synchronized (metricsLock) {
            synchronized (record) {
                rejectRecursiveCallback(record);
                if (record.generation == Long.MAX_VALUE) {
                    throw new IllegalStateException("generation overflow");
                }

                State oldState = record.state;
                record.generation++;
                record.configuration = copiedConfiguration;
                record.manifest = null;
                record.failure = null;
                record.state = State.INSTALLING;
                stateCounts[oldState.ordinal()]--;
                stateCounts[State.INSTALLING.ordinal()]++;

                callbackEntry = new CallbackEntry(Thread.currentThread(), record.callbacks);
                record.callbacks = callbackEntry;
                record.notifyAll();
            }
        }

        runAttempt(record, callbackEntry);
    }

    public StatusSnapshot verify(String user) {
        UserRecord record = findUser(user);
        synchronized (record) {
            String[] manifest = record.state == State.ACTIVE
                    ? copyArray(record.manifest) : null;
            return new StatusSnapshot(record.state, record.generation, manifest);
        }
    }

    public MetricsSnapshot snapshotMetrics() {
        synchronized (metricsLock) {
            return new MetricsSnapshot(
                    stateCounts[State.PENDING.ordinal()],
                    stateCounts[State.INSTALLING.ordinal()],
                    stateCounts[State.ACTIVE.ordinal()],
                    stateCounts[State.FAILED.ordinal()],
                    totalUsers);
        }
    }

    private CallbackEntry claimPending(UserRecord record) {
        synchronized (metricsLock) {
            synchronized (record) {
                if (record.state != State.PENDING) {
                    return null;
                }

                record.state = State.INSTALLING;
                stateCounts[State.PENDING.ordinal()]--;
                stateCounts[State.INSTALLING.ordinal()]++;

                CallbackEntry callbackEntry =
                        new CallbackEntry(Thread.currentThread(), record.callbacks);
                record.callbacks = callbackEntry;
                return callbackEntry;
            }
        }
    }

    private String[] runAttempt(UserRecord record, CallbackEntry callbackEntry) {
        String[] callbackConfiguration;
        long attemptGeneration;

        synchronized (record) {
            attemptGeneration = record.generation;
            callbackConfiguration = copyArray(record.configuration);
        }

        String[] installedManifest = null;
        Throwable problem = null;
        try {
            installedManifest = validateAndCopyManifest(
                    installer.install(record.user, callbackConfiguration));
        } catch (RuntimeException exception) {
            problem = exception;
        } catch (Error error) {
            problem = error;
        }

        boolean currentAttempt;
        synchronized (metricsLock) {
            synchronized (record) {
                currentAttempt = record.generation == attemptGeneration
                        && record.state == State.INSTALLING;

                if (currentAttempt) {
                    stateCounts[State.INSTALLING.ordinal()]--;
                    if (problem == null) {
                        record.manifest = installedManifest;
                        record.failure = null;
                        record.state = State.ACTIVE;
                        stateCounts[State.ACTIVE.ordinal()]++;
                    } else {
                        record.manifest = null;
                        record.failure = problem;
                        record.state = State.FAILED;
                        stateCounts[State.FAILED.ordinal()]++;
                    }
                }

                removeCallback(record, callbackEntry);
                record.notifyAll();
            }
        }

        if (!currentAttempt) {
            throw superseded();
        }
        if (problem != null) {
            throwFailure(problem);
        }
        return copyArray(installedManifest);
    }

    private static void removeCallback(UserRecord record, CallbackEntry target) {
        CallbackEntry previous = null;
        CallbackEntry current = record.callbacks;
        while (current != null) {
            if (current == target) {
                if (previous == null) {
                    record.callbacks = current.next;
                } else {
                    previous.next = current.next;
                }
                return;
            }
            previous = current;
            current = current.next;
        }
    }

    private static void rejectRecursiveCallback(UserRecord record) {
        Thread currentThread = Thread.currentThread();
        CallbackEntry callback = record.callbacks;
        while (callback != null) {
            if (callback.thread == currentThread) {
                throw new IllegalStateException(
                        "installer callbacks must not activate or reinstall their own user");
            }
            callback = callback.next;
        }
    }

    private UserRecord findUser(String user) {
        validateUser(user);
        synchronized (registryLock) {
            RegistryEntry entry = findEntry(user);
            if (entry == null) {
                throw new IllegalArgumentException("unknown user");
            }
            return entry.record;
        }
    }

    private RegistryEntry findEntry(String user) {
        int index = bucketIndex(user, buckets.length);
        RegistryEntry entry = buckets[index];
        while (entry != null) {
            if (entry.user.equals(user)) {
                return entry;
            }
            entry = entry.next;
        }
        return null;
    }

    private void resizeRegistry() {
        RegistryEntry[] newBuckets = new RegistryEntry[buckets.length * 2];
        for (int i = 0; i < buckets.length; i++) {
            RegistryEntry entry = buckets[i];
            while (entry != null) {
                RegistryEntry next = entry.next;
                int index = bucketIndex(entry.user, newBuckets.length);
                entry.next = newBuckets[index];
                newBuckets[index] = entry;
                entry = next;
            }
        }
        buckets = newBuckets;
    }

    private static int bucketIndex(String user, int length) {
        int hash = user.hashCode();
        hash ^= hash >>> 16;
        return hash & (length - 1);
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
        String[] copy = new String[configuration.length];
        for (int i = 0; i < configuration.length; i++) {
            if (configuration[i] == null) {
                throw new IllegalArgumentException(
                        "configuration entries must not be null");
            }
            copy[i] = configuration[i];
        }
        return copy;
    }

    private static String[] validateAndCopyManifest(String[] manifest) {
        if (manifest == null) {
            throw new IllegalStateException("installer returned a null manifest");
        }
        String[] copy = new String[manifest.length];
        for (int i = 0; i < manifest.length; i++) {
            if (manifest[i] == null) {
                throw new IllegalStateException(
                        "installer returned a manifest with a null entry");
            }
            copy[i] = manifest[i];
        }
        return copy;
    }

    private static String[] copyArray(String[] source) {
        if (source == null) {
            return null;
        }
        String[] copy = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static IllegalStateException superseded() {
        return new IllegalStateException("installation attempt was superseded");
    }

    private static void throwFailure(Throwable failure) {
        if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        }
        if (failure instanceof Error) {
            throw (Error) failure;
        }
        throw new IllegalStateException("installation failed", failure);
    }
}

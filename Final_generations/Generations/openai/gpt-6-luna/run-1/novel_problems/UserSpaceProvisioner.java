@UserSpaceProvisioner.ThreadSafe
public class UserSpaceProvisioner {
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
        public final String user;
        public final UserState status;
        public final long generation;
        public final String[] manifest;

        private UserSnapshot(String user, UserState status, long generation,
                             String[] manifest) {
            this.user = user;
            this.status = status;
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

    private static final class Attempt {
        final long generation;
        final Thread runner;
        boolean done;
        boolean superseded;
        Throwable failure;
        String[] manifest;

        Attempt(long generation, Thread runner) {
            this.generation = generation;
            this.runner = runner;
        }
    }

    private static final class UserRecord {
        final String user;
        UserState state;
        long generation;
        String[] configuration;
        String[] manifest;
        Throwable failure;
        Attempt currentAttempt;
        UserRecord next;

        UserRecord(String user, String[] configuration) {
            this.user = user;
            this.configuration = configuration;
            this.state = UserState.PENDING;
            this.generation = 1L;
        }
    }

    private static final class CallbackScope {
        final Thread thread;
        final UserRecord record;
        CallbackScope next;

        CallbackScope(Thread thread, UserRecord record) {
            this.thread = thread;
            this.record = record;
        }
    }

    private final Installer installer;
    private final Object registryLock = new Object();
    private final Object callbackScopeLock = new Object();
    private UserRecord users;
    private CallbackScope callbackScopes;

    private long pendingCount;
    private long installingCount;
    private long activeCount;
    private long failedCount;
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
            if (findUserLocked(user) != null) {
                throw new IllegalStateException("User already registered: " + user);
            }

            UserRecord record = new UserRecord(user, copiedConfiguration);
            record.next = users;
            users = record;
            pendingCount++;
            totalUsers++;
        }
    }

    public String[] activate(String user) throws InterruptedException {
        validateUser(user);
        UserRecord record = findUser(user);
        rejectRecursiveCallback(record);

        Attempt attempt;
        boolean owner = false;
        String[] immediateManifest = null;

        synchronized (registryLock) {
            synchronized (record) {
                if (record.state == UserState.ACTIVE) {
                    immediateManifest = copyArray(record.manifest);
                    attempt = null;
                } else if (record.state == UserState.FAILED) {
                    throwFailure(record.failure);
                    return null; // Unreachable.
                } else if (record.state == UserState.INSTALLING) {
                    attempt = record.currentAttempt;
                } else {
                    attempt = new Attempt(record.generation, Thread.currentThread());
                    record.currentAttempt = attempt;
                    changeStateLocked(record, UserState.INSTALLING);
                    owner = true;
                }
            }
        }

        if (immediateManifest != null) {
            return immediateManifest;
        }
        if (owner) {
            runInstallation(record, attempt, record.configuration);
            return completedResult(record, attempt);
        }
        return awaitResult(record, attempt);
    }

    public String[] reinstall(String user, String[] configuration) {
        validateUser(user);
        String[] copiedConfiguration = copyConfiguration(configuration);
        UserRecord record = findUser(user);
        rejectRecursiveCallback(record);

        Attempt attempt;

        synchronized (registryLock) {
            synchronized (record) {
                if (record.generation == Long.MAX_VALUE) {
                    throw new IllegalStateException("Generation overflow for user: " + user);
                }

                if (record.state == UserState.INSTALLING) {
                    Attempt previous = record.currentAttempt;
                    if (previous != null && !previous.done) {
                        previous.done = true;
                        previous.superseded = true;
                        record.notifyAll();
                    }
                }

                record.generation++;
                record.configuration = copiedConfiguration;
                record.manifest = null;
                record.failure = null;
                attempt = new Attempt(record.generation, Thread.currentThread());
                record.currentAttempt = attempt;
                changeStateLocked(record, UserState.INSTALLING);
            }
        }

        runInstallation(record, attempt, copiedConfiguration);
        return completedResult(record, attempt);
    }

    public UserSnapshot verify(String user) {
        validateUser(user);
        UserRecord record = findUser(user);

        synchronized (record) {
            String[] manifest = record.state == UserState.ACTIVE
                    ? copyArray(record.manifest) : null;
            return new UserSnapshot(record.user, record.state, record.generation, manifest);
        }
    }

    public MetricsSnapshot snapshotMetrics() {
        synchronized (registryLock) {
            return new MetricsSnapshot(
                    pendingCount,
                    installingCount,
                    activeCount,
                    failedCount,
                    totalUsers);
        }
    }

    private void runInstallation(UserRecord record, Attempt attempt,
                                 String[] configuration) {
        String[] manifest = null;
        Throwable failure = null;

        pushCallbackScope(record);
        try {
            manifest = copyManifest(installer.install(
                    record.user, copyArray(configuration)));
        } catch (RuntimeException ex) {
            failure = ex;
        } catch (Error ex) {
            failure = ex;
        } finally {
            popCallbackScope(record);
        }

        synchronized (registryLock) {
            synchronized (record) {
                if (record.currentAttempt == attempt
                        && record.generation == attempt.generation
                        && record.state == UserState.INSTALLING) {
                    if (failure == null) {
                        attempt.manifest = copyArray(manifest);
                        record.manifest = copyArray(manifest);
                        record.failure = null;
                        changeStateLocked(record, UserState.ACTIVE);
                    } else {
                        attempt.failure = failure;
                        record.manifest = null;
                        record.failure = failure;
                        changeStateLocked(record, UserState.FAILED);
                    }
                    attempt.done = true;
                    record.notifyAll();
                } else if (!attempt.done) {
                    attempt.done = true;
                    attempt.superseded = true;
                    record.notifyAll();
                }
            }
        }
    }

    private String[] completedResult(UserRecord record, Attempt attempt) {
        synchronized (record) {
            if (!attempt.done) {
                throw new IllegalStateException("Installation attempt did not complete");
            }
            return resultForAttempt(attempt);
        }
    }

    private String[] awaitResult(UserRecord record, Attempt attempt)
            throws InterruptedException {
        synchronized (record) {
            while (!attempt.done) {
                record.wait();
            }
            return resultForAttempt(attempt);
        }
    }

    private String[] resultForAttempt(Attempt attempt) {
        if (attempt.superseded) {
            throw new IllegalStateException("Installation attempt was superseded");
        }
        if (attempt.failure != null) {
            throwFailure(attempt.failure);
        }
        return copyArray(attempt.manifest);
    }

    private void changeStateLocked(UserRecord record, UserState newState) {
        if (record.state == newState) {
            return;
        }

        decrementStateCount(record.state);
        record.state = newState;
        incrementStateCount(newState);
    }

    private void decrementStateCount(UserState state) {
        switch (state) {
            case PENDING:
                pendingCount--;
                break;
            case INSTALLING:
                installingCount--;
                break;
            case ACTIVE:
                activeCount--;
                break;
            case FAILED:
                failedCount--;
                break;
        }
    }

    private void incrementStateCount(UserState state) {
        switch (state) {
            case PENDING:
                pendingCount++;
                break;
            case INSTALLING:
                installingCount++;
                break;
            case ACTIVE:
                activeCount++;
                break;
            case FAILED:
                failedCount++;
                break;
        }
    }

    private UserRecord findUser(String user) {
        synchronized (registryLock) {
            UserRecord record = findUserLocked(user);
            if (record == null) {
                throw new IllegalArgumentException("Unknown user: " + user);
            }
            return record;
        }
    }

    private UserRecord findUserLocked(String user) {
        for (UserRecord record = users; record != null; record = record.next) {
            if (record.user.equals(user)) {
                return record;
            }
        }
        return null;
    }

    private void rejectRecursiveCallback(UserRecord record) {
        Thread current = Thread.currentThread();
        synchronized (callbackScopeLock) {
            for (CallbackScope scope = callbackScopes;
                 scope != null; scope = scope.next) {
                if (scope.thread == current && scope.record == record) {
                    throw new IllegalStateException(
                            "An installer callback cannot activate or reinstall its own user");
                }
            }
        }
    }

    private void pushCallbackScope(UserRecord record) {
        synchronized (callbackScopeLock) {
            CallbackScope scope = new CallbackScope(Thread.currentThread(), record);
            scope.next = callbackScopes;
            callbackScopes = scope;
        }
    }

    private void popCallbackScope(UserRecord record) {
        Thread current = Thread.currentThread();
        synchronized (callbackScopeLock) {
            CallbackScope previous = null;
            CallbackScope scope = callbackScopes;
            while (scope != null) {
                if (scope.thread == current && scope.record == record) {
                    if (previous == null) {
                        callbackScopes = scope.next;
                    } else {
                        previous.next = scope.next;
                    }
                    return;
                }
                previous = scope;
                scope = scope.next;
            }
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
            if (configuration[i] == null) {
                throw new IllegalArgumentException(
                        "Configuration entries must not be null");
            }
            copy[i] = configuration[i];
        }
        return copy;
    }

    private static String[] copyManifest(String[] manifest) {
        if (manifest == null) {
            throw new IllegalStateException("Installer returned a null manifest");
        }
        String[] copy = new String[manifest.length];
        for (int i = 0; i < manifest.length; i++) {
            if (manifest[i] == null) {
                throw new IllegalStateException(
                        "Installer returned a manifest containing a null entry");
            }
            copy[i] = manifest[i];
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

    private static void throwFailure(Throwable failure) {
        if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        }
        if (failure instanceof Error) {
            throw (Error) failure;
        }
        throw new IllegalStateException("Installation failed", failure);
    }
}

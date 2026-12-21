@UserSpaceProvisioner.ThreadSafe
public class UserSpaceProvisioner {
    @interface ThreadSafe {}

    public interface Installer {
        String[] install(String user, String[] configuration);
    }

    public enum Status {
        PENDING,
        INSTALLING,
        ACTIVE,
        FAILED
    }

    public static final class UserSnapshot {
        public final Status status;
        public final long generation;
        public final String[] manifest;

        private UserSnapshot(Status status, long generation, String[] manifest) {
            this.status = status;
            this.generation = generation;
            this.manifest = copyArray(manifest);
        }

        public Status getStatus() {
            return status;
        }

        public long getGeneration() {
            return generation;
        }

        public String[] getManifest() {
            return copyArray(manifest);
        }
    }

    public static final class Metrics {
        public final long pendingCount;
        public final long installingCount;
        public final long activeCount;
        public final long failedCount;
        public final long totalUsers;

        private Metrics(long pendingCount, long installingCount,
                        long activeCount, long failedCount, long totalUsers) {
            this.pendingCount = pendingCount;
            this.installingCount = installingCount;
            this.activeCount = activeCount;
            this.failedCount = failedCount;
            this.totalUsers = totalUsers;
        }

        public long getPendingCount() {
            return pendingCount;
        }

        public long getInstallingCount() {
            return installingCount;
        }

        public long getActiveCount() {
            return activeCount;
        }

        public long getFailedCount() {
            return failedCount;
        }

        public long getTotalUsers() {
            return totalUsers;
        }
    }

    private static final class Attempt {
        final long generation;
        boolean done;
        boolean superseded;
        String[] manifest;
        RuntimeException failure;

        Attempt(long generation) {
            this.generation = generation;
        }
    }

    private static final class CallbackThread {
        final Thread thread;
        CallbackThread next;

        CallbackThread(Thread thread, CallbackThread next) {
            this.thread = thread;
            this.next = next;
        }
    }

    private static final class User {
        final String name;
        User next;

        Status status = Status.PENDING;
        long generation;
        String[] configuration;
        String[] manifest;
        RuntimeException failure;
        Attempt attempt;
        CallbackThread callbackThreads;

        User(String name, String[] configuration) {
            this.name = name;
            this.configuration = configuration;
        }
    }

    private final Installer installer;
    private final Object registryMonitor = new Object();
    private final Object metricsMonitor = new Object();
    private User users;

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
        validateUserName(user);
        validateConfiguration(configuration);
        String[] storedConfiguration = copyArray(configuration);

        synchronized (registryMonitor) {
            if (findUserLocked(user) != null) {
                throw new IllegalArgumentException("user is already registered");
            }

            User added = new User(user, storedConfiguration);
            synchronized (metricsMonitor) {
                added.next = users;
                users = added;
                pendingCount++;
                totalUsers++;
            }
        }
    }

    public String[] activate(String user) throws InterruptedException {
        User entry = findUser(user);

        for (;;) {
            boolean shouldClaim = false;

            synchronized (entry) {
                rejectRecursiveOperation(entry);

                if (entry.status == Status.ACTIVE) {
                    return copyArray(entry.manifest);
                }
                if (entry.status == Status.FAILED) {
                    throw entry.failure;
                }
                if (entry.status == Status.INSTALLING) {
                    Attempt joined = entry.attempt;
                    while (!joined.done) {
                        entry.wait();
                    }
                    return completedAttemptResult(joined);
                }

                shouldClaim = true;
            }

            if (shouldClaim) {
                Attempt claimed = null;
                synchronized (metricsMonitor) {
                    synchronized (entry) {
                        rejectRecursiveOperation(entry);
                        if (entry.status == Status.PENDING) {
                            entry.status = Status.INSTALLING;
                            pendingCount--;
                            installingCount++;
                            entry.manifest = null;
                            entry.failure = null;
                            claimed = new Attempt(entry.generation);
                            entry.attempt = claimed;
                        }
                    }
                }

                if (claimed != null) {
                    return runAttempt(entry, claimed);
                }
            }
        }
    }

    public String[] reinstall(String user, String[] configuration) {
        validateUserName(user);
        validateConfiguration(configuration);
        String[] replacementConfiguration = copyArray(configuration);
        User entry = findUser(user);
        Attempt replacementAttempt;

        synchronized (metricsMonitor) {
            synchronized (entry) {
                rejectRecursiveOperation(entry);

                if (entry.generation == Long.MAX_VALUE) {
                    throw new IllegalStateException("user generation overflow");
                }

                if (entry.status == Status.INSTALLING && entry.attempt != null) {
                    entry.attempt.done = true;
                    entry.attempt.superseded = true;
                    entry.attempt.manifest = null;
                    entry.attempt.failure = null;
                    entry.notifyAll();
                }

                if (entry.status == Status.PENDING) {
                    pendingCount--;
                } else if (entry.status == Status.INSTALLING) {
                    installingCount--;
                } else if (entry.status == Status.ACTIVE) {
                    activeCount--;
                } else {
                    failedCount--;
                }

                entry.generation++;
                entry.configuration = replacementConfiguration;
                entry.manifest = null;
                entry.failure = null;
                entry.status = Status.INSTALLING;
                installingCount++;

                replacementAttempt = new Attempt(entry.generation);
                entry.attempt = replacementAttempt;
            }
        }

        return runAttempt(entry, replacementAttempt);
    }

    public UserSnapshot verify(String user) {
        User entry = findUser(user);
        synchronized (entry) {
            return new UserSnapshot(entry.status, entry.generation, entry.manifest);
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsMonitor) {
            return new Metrics(pendingCount, installingCount, activeCount,
                               failedCount, totalUsers);
        }
    }

    private String[] runAttempt(User entry, Attempt attempt) {
        CallbackThread callbackThread;

        synchronized (entry) {
            if (attempt.done && attempt.superseded) {
                throw supersededException();
            }

            callbackThread = new CallbackThread(Thread.currentThread(),
                                                entry.callbackThreads);
            entry.callbackThreads = callbackThread;
        }

        String[] installedManifest = null;
        RuntimeException installFailure = null;

        try {
            String[] callbackConfiguration;
            synchronized (entry) {
                callbackConfiguration = copyArray(entry.configuration);
            }

            installedManifest = validateAndCopyManifest(
                    installer.install(entry.name, callbackConfiguration));
        } catch (RuntimeException exception) {
            installFailure = exception;
        } finally {
            synchronized (entry) {
                removeCallbackThread(entry, callbackThread);
            }
        }

        synchronized (metricsMonitor) {
            synchronized (entry) {
                if (entry.attempt == attempt
                        && entry.generation == attempt.generation
                        && !attempt.done) {
                    installingCount--;

                    if (installFailure == null) {
                        entry.status = Status.ACTIVE;
                        entry.manifest = copyArray(installedManifest);
                        entry.failure = null;
                        activeCount++;

                        attempt.manifest = copyArray(installedManifest);
                    } else {
                        entry.status = Status.FAILED;
                        entry.manifest = null;
                        entry.failure = installFailure;
                        failedCount++;

                        attempt.failure = installFailure;
                    }

                    attempt.done = true;
                    entry.notifyAll();
                }
            }
        }

        synchronized (entry) {
            return completedAttemptResult(attempt);
        }
    }

    private static String[] completedAttemptResult(Attempt attempt) {
        if (attempt.superseded) {
            throw supersededException();
        }
        if (attempt.failure != null) {
            throw attempt.failure;
        }
        return copyArray(attempt.manifest);
    }

    private static void removeCallbackThread(User entry, CallbackThread target) {
        CallbackThread previous = null;
        CallbackThread current = entry.callbackThreads;

        while (current != null) {
            if (current == target) {
                if (previous == null) {
                    entry.callbackThreads = current.next;
                } else {
                    previous.next = current.next;
                }
                return;
            }
            previous = current;
            current = current.next;
        }
    }

    private static void rejectRecursiveOperation(User entry) {
        Thread currentThread = Thread.currentThread();
        CallbackThread callback = entry.callbackThreads;
        while (callback != null) {
            if (callback.thread == currentThread) {
                throw new IllegalStateException(
                        "installer callback cannot activate or reinstall its own user");
            }
            callback = callback.next;
        }
    }

    private User findUser(String user) {
        validateUserName(user);
        synchronized (registryMonitor) {
            User entry = findUserLocked(user);
            if (entry == null) {
                throw new IllegalArgumentException("unknown user");
            }
            return entry;
        }
    }

    private User findUserLocked(String name) {
        User current = users;
        while (current != null) {
            if (current.name.equals(name)) {
                return current;
            }
            current = current.next;
        }
        return null;
    }

    private static void validateUserName(String user) {
        if (user == null || user.length() == 0) {
            throw new IllegalArgumentException("username must not be null or empty");
        }
    }

    private static void validateConfiguration(String[] configuration) {
        if (configuration == null) {
            throw new IllegalArgumentException("configuration must not be null");
        }
        for (int i = 0; i < configuration.length; i++) {
            if (configuration[i] == null) {
                throw new IllegalArgumentException(
                        "configuration entries must not be null");
            }
        }
    }

    private static String[] validateAndCopyManifest(String[] manifest) {
        if (manifest == null) {
            throw new IllegalStateException("installer returned a null manifest");
        }
        for (int i = 0; i < manifest.length; i++) {
            if (manifest[i] == null) {
                throw new IllegalStateException(
                        "installer returned a manifest with a null entry");
            }
        }
        return copyArray(manifest);
    }

    private static String[] copyArray(String[] source) {
        if (source == null) {
            return null;
        }
        String[] result = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static IllegalStateException supersededException() {
        return new IllegalStateException("installation attempt was superseded");
    }
}

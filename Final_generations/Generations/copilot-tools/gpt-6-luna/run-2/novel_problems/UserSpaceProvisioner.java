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
        public final UserState status;
        public final long generation;
        public final String[] manifest;

        private UserSnapshot(UserState status, long generation, String[] manifest) {
            this.status = status;
            this.generation = generation;
            this.manifest = copy(manifest);
        }
    }

    public static final class MetricsSnapshot {
        public final long pending;
        public final long installing;
        public final long active;
        public final long failed;
        public final long totalUsers;

        private MetricsSnapshot(long pending, long installing, long active, long failed) {
            this.pending = pending;
            this.installing = installing;
            this.active = active;
            this.failed = failed;
            this.totalUsers = pending + installing + active + failed;
        }
    }

    private static final class Attempt {
        final long generation;
        final Thread owner;
        boolean done;
        boolean superseded;
        String[] manifest;
        RuntimeException failure;

        Attempt(long generation, Thread owner) {
            this.generation = generation;
            this.owner = owner;
        }
    }

    private static final class User {
        final String name;
        User next;
        UserState state = UserState.PENDING;
        long generation;
        String[] configuration;
        String[] manifest;
        RuntimeException failure;
        Attempt attempt;

        User(String name, String[] configuration) {
            this.name = name;
            this.configuration = configuration;
        }
    }

    private final Installer installer;
    private final Object usersLock = new Object();
    private final Object metricsLock = new Object();
    private User users;
    private long pendingCount;
    private long installingCount;
    private long activeCount;
    private long failedCount;

    public UserSpaceProvisioner(Installer installer) {
        if (installer == null) {
            throw new IllegalArgumentException("Installer must not be null");
        }
        this.installer = installer;
    }

    public void register(String user, String[] configuration) {
        validateUserName(user);
        String[] copiedConfiguration = copyAndValidateConfiguration(configuration);
        synchronized (usersLock) {
            if (findUserLocked(user) != null) {
                throw new IllegalArgumentException("User already registered: " + user);
            }
            User created = new User(user, copiedConfiguration);
            created.next = users;
            users = created;
            synchronized (metricsLock) {
                pendingCount++;
            }
        }
    }

    public String[] activate(String user) throws InterruptedException {
        User entry = requireUser(user);
        Attempt attempt;
        boolean startInstallation = false;

        synchronized (entry) {
            if (entry.attempt != null && !entry.attempt.done
                    && entry.attempt.owner == Thread.currentThread()) {
                throw new IllegalStateException("Installer callback cannot activate its own user");
            }

            if (entry.state == UserState.ACTIVE) {
                return copy(entry.manifest);
            }
            if (entry.state == UserState.FAILED) {
                throw entry.failure;
            }
            if (entry.state == UserState.PENDING) {
                attempt = new Attempt(entry.generation, Thread.currentThread());
                entry.attempt = attempt;
                entry.failure = null;
                transitionState(entry, UserState.INSTALLING);
                startInstallation = true;
            } else {
                attempt = entry.attempt;
            }
        }

        if (startInstallation) {
            runInstallation(entry, attempt);
        }
        return awaitAttempt(entry, attempt);
    }

    public String[] reinstall(String user, String[] configuration) {
        validateUserName(user);
        String[] copiedConfiguration = copyAndValidateConfiguration(configuration);
        User entry = requireUser(user);
        Attempt attempt;

        synchronized (entry) {
            if (entry.attempt != null && !entry.attempt.done
                    && entry.attempt.owner == Thread.currentThread()) {
                throw new IllegalStateException("Installer callback cannot reinstall its own user");
            }
            if (entry.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("User generation overflow");
            }

            if (entry.attempt != null && !entry.attempt.done) {
                entry.attempt.superseded = true;
                entry.attempt.done = true;
                entry.notifyAll();
            }

            entry.generation++;
            entry.configuration = copiedConfiguration;
            entry.manifest = null;
            entry.failure = null;
            attempt = new Attempt(entry.generation, Thread.currentThread());
            entry.attempt = attempt;
            transitionState(entry, UserState.INSTALLING);
        }

        runInstallation(entry, attempt);
        return completedAttemptResult(entry, attempt);
    }

    public UserSnapshot verify(String user) {
        User entry = requireUser(user);
        synchronized (entry) {
            return new UserSnapshot(entry.state, entry.generation, entry.manifest);
        }
    }

    public MetricsSnapshot snapshotMetrics() {
        synchronized (metricsLock) {
            return new MetricsSnapshot(
                    pendingCount, installingCount, activeCount, failedCount);
        }
    }

    private void runInstallation(User entry, Attempt attempt) {
        String[] installedManifest = null;
        RuntimeException installationFailure = null;

        try {
            String[] suppliedConfiguration;
            synchronized (entry) {
                suppliedConfiguration = copy(entry.configuration);
            }
            installedManifest = installer.install(entry.name, suppliedConfiguration);
            if (installedManifest == null) {
                throw new IllegalStateException("Installer returned a null manifest");
            }
            installedManifest = copyAndValidateManifest(installedManifest);
        } catch (RuntimeException exception) {
            installationFailure = exception;
        }

        synchronized (entry) {
            if (entry.attempt != attempt
                    || entry.generation != attempt.generation
                    || attempt.superseded) {
                return;
            }

            if (installationFailure == null) {
                entry.manifest = installedManifest;
                entry.failure = null;
                attempt.manifest = installedManifest;
                transitionState(entry, UserState.ACTIVE);
            } else {
                entry.manifest = null;
                entry.failure = installationFailure;
                attempt.failure = installationFailure;
                transitionState(entry, UserState.FAILED);
            }
            attempt.done = true;
            entry.notifyAll();
        }
    }

    private String[] awaitAttempt(User entry, Attempt attempt) throws InterruptedException {
        synchronized (entry) {
            while (!attempt.done) {
                entry.wait();
            }
            return completedAttemptResultLocked(attempt);
        }
    }

    private String[] completedAttemptResult(User entry, Attempt attempt) {
        synchronized (entry) {
            return completedAttemptResultLocked(attempt);
        }
    }

    private String[] completedAttemptResultLocked(Attempt attempt) {
        if (attempt.superseded) {
            throw new IllegalStateException("Installation attempt was superseded");
        }
        if (attempt.failure != null) {
            throw attempt.failure;
        }
        return copy(attempt.manifest);
    }

    private void transitionState(User entry, UserState newState) {
        synchronized (metricsLock) {
            decrementStateCount(entry.state);
            entry.state = newState;
            incrementStateCount(newState);
        }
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

    private User requireUser(String user) {
        validateUserName(user);
        synchronized (usersLock) {
            User entry = findUserLocked(user);
            if (entry == null) {
                throw new IllegalArgumentException("Unknown user: " + user);
            }
            return entry;
        }
    }

    private User findUserLocked(String name) {
        for (User entry = users; entry != null; entry = entry.next) {
            if (entry.name.equals(name)) {
                return entry;
            }
        }
        return null;
    }

    private static void validateUserName(String user) {
        if (user == null || user.length() == 0) {
            throw new IllegalArgumentException("User name must not be null or empty");
        }
    }

    private static String[] copyAndValidateConfiguration(String[] configuration) {
        if (configuration == null) {
            throw new IllegalArgumentException("Configuration must not be null");
        }
        String[] result = copy(configuration);
        for (int i = 0; i < result.length; i++) {
            if (result[i] == null) {
                throw new IllegalArgumentException("Configuration entries must not be null");
            }
        }
        return result;
    }

    private static String[] copyAndValidateManifest(String[] manifest) {
        String[] result = copy(manifest);
        for (int i = 0; i < result.length; i++) {
            if (result[i] == null) {
                throw new IllegalStateException("Installer returned a manifest with a null entry");
            }
        }
        return result;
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

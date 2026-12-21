@UserSpaceProvisioner.ThreadSafe
public final class UserSpaceProvisioner {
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

    public static final class UserSnapshot {
        public final State status;
        public final long generation;
        public final String[] manifest;

        private UserSnapshot(State status, long generation, String[] manifest) {
            this.status = status;
            this.generation = generation;
            this.manifest = copyArray(manifest);
        }

        public State getStatus() {
            return status;
        }

        public long getGeneration() {
            return generation;
        }

        public String[] getManifest() {
            return copyArray(manifest);
        }
    }

    public static final class MetricsSnapshot {
        public final int pendingCount;
        public final int installingCount;
        public final int activeCount;
        public final int failedCount;
        public final int totalUsers;

        private MetricsSnapshot(int pendingCount, int installingCount,
                                int activeCount, int failedCount, int totalUsers) {
            this.pendingCount = pendingCount;
            this.installingCount = installingCount;
            this.activeCount = activeCount;
            this.failedCount = failedCount;
            this.totalUsers = totalUsers;
        }

        public int getPendingCount() {
            return pendingCount;
        }

        public int getInstallingCount() {
            return installingCount;
        }

        public int getActiveCount() {
            return activeCount;
        }

        public int getFailedCount() {
            return failedCount;
        }

        public int getTotalUsers() {
            return totalUsers;
        }
    }

    private static final class CallbackFrame {
        final Thread thread;
        CallbackFrame next;

        CallbackFrame(Thread thread, CallbackFrame next) {
            this.thread = thread;
            this.next = next;
        }
    }

    private static final class UserRecord {
        final Object monitor = new Object();
        final String username;
        String[] configuration;
        State state = State.PENDING;
        long generation = 1L;
        String[] manifest;
        RuntimeException failure;
        CallbackFrame callbacks;

        UserRecord(String username, String[] configuration) {
            this.username = username;
            this.configuration = configuration;
        }
    }

    private static final class UserNode {
        final UserRecord user;
        UserNode next;

        UserNode(UserRecord user, UserNode next) {
            this.user = user;
            this.next = next;
        }
    }

    private static final class Counts {
        int pending;
        int installing;
        int active;
        int failed;
        int total;
    }

    private final Installer installer;
    private final Object registryMonitor = new Object();
    private UserNode users;

    public UserSpaceProvisioner(Installer installer) {
        if (installer == null) {
            throw new IllegalArgumentException("installer must not be null");
        }
        this.installer = installer;
    }

    public void register(String user, String[] configuration) {
        validateUsername(user);
        String[] copiedConfiguration = copyConfiguration(configuration);

        synchronized (registryMonitor) {
            if (findUser(user) != null) {
                throw new IllegalStateException("User is already registered: " + user);
            }
            users = new UserNode(new UserRecord(user, copiedConfiguration), users);
        }
    }

    public String[] activate(String user) throws InterruptedException {
        UserRecord record = requireUser(user);
        long attemptGeneration;
        String[] attemptConfiguration;
        CallbackFrame frame;

        synchronized (record.monitor) {
            rejectCallbackRecursion(record);
            if (record.state == State.ACTIVE) {
                return copyArray(record.manifest);
            }
            if (record.state == State.FAILED) {
                throw record.failure;
            }
            if (record.state == State.INSTALLING) {
                long joinedGeneration = record.generation;
                while (record.generation == joinedGeneration
                        && record.state == State.INSTALLING) {
                    record.monitor.wait();
                }
                if (record.generation != joinedGeneration) {
                    throw supersededException(record.username);
                }
                if (record.state == State.ACTIVE) {
                    return copyArray(record.manifest);
                }
                if (record.state == State.FAILED) {
                    throw record.failure;
                }
                throw new IllegalStateException("Installation attempt ended unexpectedly");
            }

            attemptGeneration = record.generation;
            attemptConfiguration = copyArray(record.configuration);
            frame = addCallbackFrame(record);
            record.state = State.INSTALLING;
        }

        return performInstallation(record, attemptGeneration, attemptConfiguration, frame);
    }

    public String[] reinstall(String user, String[] configuration) {
        String[] copiedConfiguration = copyConfiguration(configuration);
        UserRecord record = requireUser(user);
        long attemptGeneration;
        CallbackFrame frame;

        synchronized (record.monitor) {
            rejectCallbackRecursion(record);
            if (record.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("User generation overflow: " + user);
            }

            attemptGeneration = record.generation + 1L;
            frame = addCallbackFrame(record);
            record.generation = attemptGeneration;
            record.configuration = copiedConfiguration;
            record.manifest = null;
            record.failure = null;
            record.state = State.INSTALLING;
            record.monitor.notifyAll();
        }

        return performInstallation(record, attemptGeneration,
                copyArray(copiedConfiguration), frame);
    }

    public UserSnapshot verify(String user) {
        UserRecord record = requireUser(user);
        synchronized (record.monitor) {
            return new UserSnapshot(record.state, record.generation, record.manifest);
        }
    }

    public MetricsSnapshot snapshotMetrics() {
        synchronized (registryMonitor) {
            Counts counts = new Counts();
            countWithAllUsersLocked(users, counts);
            return new MetricsSnapshot(counts.pending, counts.installing,
                    counts.active, counts.failed, counts.total);
        }
    }

    private String[] performInstallation(UserRecord record, long attemptGeneration,
                                         String[] configuration, CallbackFrame frame) {
        String[] installedManifest = null;
        RuntimeException attemptFailure = null;

        try {
            String[] result = installer.install(record.username, configuration);
            installedManifest = copyManifest(result);
        } catch (RuntimeException exception) {
            attemptFailure = exception;
        }

        boolean superseded;
        synchronized (record.monitor) {
            removeCallbackFrame(record, frame);
            superseded = record.generation != attemptGeneration;
            if (!superseded && record.state == State.INSTALLING) {
                if (attemptFailure == null) {
                    record.manifest = installedManifest;
                    record.failure = null;
                    record.state = State.ACTIVE;
                } else {
                    record.manifest = null;
                    record.failure = attemptFailure;
                    record.state = State.FAILED;
                }
            }
            record.monitor.notifyAll();
        }

        if (superseded) {
            throw supersededException(record.username);
        }
        if (attemptFailure != null) {
            throw attemptFailure;
        }
        return copyArray(installedManifest);
    }

    private UserRecord requireUser(String username) {
        synchronized (registryMonitor) {
            UserNode node = findUser(username);
            if (node == null) {
                throw new IllegalArgumentException("Unknown user: " + username);
            }
            return node.user;
        }
    }

    private UserNode findUser(String username) {
        UserNode node = users;
        while (node != null) {
            if (node.user.username.equals(username)) {
                return node;
            }
            node = node.next;
        }
        return null;
    }

    private static void validateUsername(String username) {
        if (username == null || username.length() == 0) {
            throw new IllegalArgumentException("Username must not be null or empty");
        }
    }

    private static String[] copyConfiguration(String[] configuration) {
        if (configuration == null) {
            throw new IllegalArgumentException("Configuration must not be null");
        }
        String[] copy = copyArray(configuration);
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] == null) {
                throw new IllegalArgumentException("Configuration entries must not be null");
            }
        }
        return copy;
    }

    private static String[] copyManifest(String[] manifest) {
        if (manifest == null) {
            throw new IllegalStateException("Installer returned a null manifest");
        }
        String[] copy = copyArray(manifest);
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] == null) {
                throw new IllegalStateException("Installer returned a manifest with a null entry");
            }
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

    private static CallbackFrame addCallbackFrame(UserRecord record) {
        CallbackFrame frame = new CallbackFrame(Thread.currentThread(), record.callbacks);
        record.callbacks = frame;
        return frame;
    }

    private static void removeCallbackFrame(UserRecord record, CallbackFrame target) {
        CallbackFrame previous = null;
        CallbackFrame current = record.callbacks;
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

    private static void rejectCallbackRecursion(UserRecord record) {
        Thread currentThread = Thread.currentThread();
        CallbackFrame frame = record.callbacks;
        while (frame != null) {
            if (frame.thread == currentThread) {
                throw new IllegalStateException(
                        "Installer callbacks cannot activate or reinstall their own user");
            }
            frame = frame.next;
        }
    }

    private static IllegalStateException supersededException(String username) {
        return new IllegalStateException("Installation attempt was superseded for user: "
                + username);
    }

    private static void countWithAllUsersLocked(UserNode node, Counts counts) {
        if (node == null) {
            return;
        }

        synchronized (node.user.monitor) {
            countWithAllUsersLocked(node.next, counts);
            counts.total++;
            switch (node.user.state) {
                case PENDING:
                    counts.pending++;
                    break;
                case INSTALLING:
                    counts.installing++;
                    break;
                case ACTIVE:
                    counts.active++;
                    break;
                case FAILED:
                    counts.failed++;
                    break;
                default:
                    throw new IllegalStateException("Unknown user state");
            }
        }
    }
}

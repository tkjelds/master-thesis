@UserSpaceProvisioner.ThreadSafe
public final class UserSpaceProvisioner {
    @interface ThreadSafe {}

    public interface Installer {
        String[] install(String user, String[] configuration);
    }

    public enum State {
        PENDING, INSTALLING, ACTIVE, FAILED
    }

    public static final class Status {
        public final State state;
        public final long generation;
        public final String[] manifest;

        private Status(State state, long generation, String[] manifest) {
            this.state = state;
            this.generation = generation;
            this.manifest = manifest;
        }
    }

    public static final class Metrics {
        public final long pending;
        public final long installing;
        public final long active;
        public final long failed;
        public final long total;

        private Metrics(long pending, long installing, long active,
                        long failed, long total) {
            this.pending = pending;
            this.installing = installing;
            this.active = active;
            this.failed = failed;
            this.total = total;
        }
    }

    private static final int BUCKET_COUNT = 256;

    private static final class Bucket {
        private User first;
    }

    private static final class Attempt {
        private final String[] configuration;
        private boolean done;
        private boolean superseded;
        private String[] manifest;
        private Throwable failure;

        private Attempt(String[] configuration) {
            this.configuration = configuration;
        }
    }

    private static final class User {
        private final String name;
        private User next;

        // Protected by this User's monitor.
        private State state = State.PENDING;
        private long generation = 1;
        private String[] configuration;
        private String[] manifest;
        private Throwable failure;
        private Attempt attempt;

        private User(String name, String[] configuration) {
            this.name = name;
            this.configuration = configuration;
        }
    }

    private final Installer installer;
    private final Bucket[] buckets = new Bucket[BUCKET_COUNT];

    // State transitions and registration update these counts under this monitor.
    private final Object metricsLock = new Object();
    private long pending;
    private long installing;
    private long active;
    private long failed;
    private long total;

    public UserSpaceProvisioner(Installer installer) {
        if (installer == null) {
            throw new IllegalArgumentException("installer must not be null");
        }
        this.installer = installer;
        for (int i = 0; i < buckets.length; i++) {
            buckets[i] = new Bucket();
        }
    }

    public void register(String user, String[] configuration) {
        checkUsername(user);
        String[] copy = copyConfiguration(configuration);
        User newUser = new User(user, copy);
        Bucket bucket = bucketFor(user);

        synchronized (bucket) {
            for (User current = bucket.first; current != null;
                 current = current.next) {
                if (current.name.equals(user)) {
                    throw new IllegalArgumentException("user already registered: " + user);
                }
            }

            synchronized (metricsLock) {
                newUser.next = bucket.first;
                bucket.first = newUser;
                pending++;
                total++;
            }
        }
    }

    public String[] activate(String user) throws InterruptedException {
        User entry = findUser(user);
        Attempt attempt;

        synchronized (entry) {
            if (entry.state == State.ACTIVE) {
                return entry.manifest.clone();
            }
            if (entry.state == State.FAILED) {
                throwFailure(entry.failure);
            }
            if (entry.state == State.INSTALLING) {
                return awaitAttempt(entry, entry.attempt);
            }

            attempt = new Attempt(entry.configuration);
            synchronized (metricsLock) {
                changeCount(entry.state, State.INSTALLING);
                entry.state = State.INSTALLING;
                entry.attempt = attempt;
            }
        }

        return runAttempt(entry, attempt);
    }

    public String[] reinstall(String user, String[] configuration) {
        User entry = findUser(user);
        String[] copy = copyConfiguration(configuration);
        Attempt newAttempt = new Attempt(copy);

        synchronized (entry) {
            if (entry.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("generation overflow");
            }

            synchronized (metricsLock) {
                if (entry.state == State.INSTALLING) {
                    entry.attempt.superseded = true;
                    entry.attempt.done = true;
                }

                changeCount(entry.state, State.INSTALLING);
                entry.generation++;
                entry.configuration = copy;
                entry.manifest = null;
                entry.failure = null;
                entry.attempt = newAttempt;
                entry.state = State.INSTALLING;
            }
            entry.notifyAll();
        }

        return runAttempt(entry, newAttempt);
    }

    public Status verify(String user) {
        User entry = findUser(user);
        synchronized (entry) {
            String[] manifest = entry.manifest == null
                    ? null : entry.manifest.clone();
            return new Status(entry.state, entry.generation, manifest);
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsLock) {
            return new Metrics(pending, installing, active, failed, total);
        }
    }

    private String[] runAttempt(User entry, Attempt attempt) {
        String[] result = null;
        Throwable failure = null;

        try {
            String[] suppliedConfiguration = attempt.configuration.clone();
            String[] installed = installer.install(entry.name, suppliedConfiguration);
            result = copyManifest(installed);
        } catch (RuntimeException exception) {
            failure = exception;
        } catch (Error error) {
            failure = error;
        }

        synchronized (entry) {
            if (attempt.superseded) {
                throw new IllegalStateException("installation was superseded");
            }

            synchronized (metricsLock) {
                if (failure == null) {
                    changeCount(State.INSTALLING, State.ACTIVE);
                    entry.manifest = result;
                    entry.failure = null;
                    entry.state = State.ACTIVE;
                    attempt.manifest = result;
                } else {
                    changeCount(State.INSTALLING, State.FAILED);
                    entry.manifest = null;
                    entry.failure = failure;
                    entry.state = State.FAILED;
                    attempt.failure = failure;
                }
                attempt.done = true;
            }
            entry.notifyAll();

            if (failure != null) {
                throwFailure(failure);
            }
            return result.clone();
        }
    }

    // Called with the user's monitor held. wait() releases that monitor.
    private static String[] awaitAttempt(User entry, Attempt attempt)
            throws InterruptedException {
        while (!attempt.done) {
            entry.wait();
        }
        if (attempt.superseded) {
            throw new IllegalStateException("installation was superseded");
        }
        if (attempt.failure != null) {
            throwFailure(attempt.failure);
        }
        return attempt.manifest.clone();
    }

    private static void throwFailure(Throwable failure) {
        if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        }
        throw (Error) failure;
    }

    private User findUser(String name) {
        checkUsername(name);
        Bucket bucket = bucketFor(name);
        synchronized (bucket) {
            for (User current = bucket.first; current != null;
                 current = current.next) {
                if (current.name.equals(name)) {
                    return current;
                }
            }
        }
        throw new IllegalArgumentException("unknown user: " + name);
    }

    private Bucket bucketFor(String name) {
        return buckets[name.hashCode() & (BUCKET_COUNT - 1)];
    }

    private static void checkUsername(String user) {
        if (user == null || user.length() == 0) {
            throw new IllegalArgumentException("username must not be null or empty");
        }
    }

    private static String[] copyConfiguration(String[] configuration) {
        if (configuration == null) {
            throw new IllegalArgumentException("configuration must not be null");
        }
        String[] copy = configuration.clone();
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] == null) {
                throw new IllegalArgumentException(
                        "configuration entries must not be null");
            }
        }
        return copy;
    }

    private static String[] copyManifest(String[] manifest) {
        if (manifest == null) {
            throw new IllegalStateException("installer returned a null manifest");
        }
        String[] copy = manifest.clone();
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] == null) {
                throw new IllegalStateException(
                        "installer returned a null manifest entry");
            }
        }
        return copy;
    }

    // Called only while holding metricsLock.
    private void changeCount(State oldState, State newState) {
        if (oldState == newState) {
            return;
        }
        switch (oldState) {
            case PENDING: pending--; break;
            case INSTALLING: installing--; break;
            case ACTIVE: active--; break;
            case FAILED: failed--; break;
        }
        switch (newState) {
            case PENDING: pending++; break;
            case INSTALLING: installing++; break;
            case ACTIVE: active++; break;
            case FAILED: failed++; break;
        }
    }
}

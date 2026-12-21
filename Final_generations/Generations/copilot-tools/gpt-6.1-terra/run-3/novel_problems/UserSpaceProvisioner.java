@UserSpaceProvisioner.ThreadSafe
public class UserSpaceProvisioner {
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
        public final String[] manifest;

        private Snapshot(State state, long generation, String[] manifest) {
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

    private static final class Attempt {
        final String[] configuration;
        boolean done;
        String[] manifest;
        Throwable failure;

        Attempt(String[] configuration) {
            this.configuration = configuration;
        }
    }

    private static final class User {
        final String name;
        User next;
        String[] configuration;
        State state = State.PENDING;
        long generation;
        String[] manifest;
        Attempt attempt;

        User(String name, String[] configuration) {
            this.name = name;
            this.configuration = configuration;
        }
    }

    private static final class Bucket {
        User head;
    }

    private final Installer installer;
    private final Bucket[] buckets = new Bucket[256];
    private final Object metricsLock = new Object();
    private long pending;
    private long installing;
    private long active;
    private long failed;
    private long total;

    public UserSpaceProvisioner(Installer installer) {
        if (installer == null) {
            throw new IllegalArgumentException("Installer must not be null");
        }
        this.installer = installer;
        for (int i = 0; i < buckets.length; i++) {
            buckets[i] = new Bucket();
        }
    }

    public void register(String user, String[] configuration) {
        checkUserName(user);
        String[] copy = copyConfiguration(configuration);
        Bucket bucket = bucketFor(user);

        synchronized (bucket) {
            for (User current = bucket.head; current != null; current = current.next) {
                if (current.name.equals(user)) {
                    throw new IllegalArgumentException("User already registered: " + user);
                }
            }

            User created = new User(user, copy);
            synchronized (metricsLock) {
                if (total == Long.MAX_VALUE) {
                    throw new IllegalStateException("User count overflow");
                }
                created.next = bucket.head;
                bucket.head = created;
                pending++;
                total++;
            }
        }
    }

    public String[] activate(String user) throws InterruptedException {
        User record = findUser(user);
        Attempt attempt;

        synchronized (record) {
            if (record.state == State.ACTIVE) {
                return record.manifest.clone();
            }
            if (record.state == State.FAILED) {
                return attemptResult(record.attempt);
            }
            if (record.state == State.INSTALLING) {
                attempt = record.attempt;
                while (!attempt.done) {
                    record.wait();
                }
                return attemptResult(attempt);
            }

            attempt = new Attempt(record.configuration);
            synchronized (metricsLock) {
                changeState(record, State.INSTALLING);
                record.attempt = attempt;
            }
        }

        return runInstallation(record, attempt);
    }

    public String[] reinstall(String user, String[] configuration) {
        String[] copy = copyConfiguration(configuration);
        User record = findUser(user);
        Attempt attempt = new Attempt(copy);

        synchronized (record) {
            if (record.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("Generation overflow");
            }

            Attempt previous = record.attempt;
            IllegalStateException superseded = null;
            if (previous != null && !previous.done) {
                superseded = new IllegalStateException("Installation superseded");
            }

            synchronized (metricsLock) {
                if (superseded != null) {
                    previous.failure = superseded;
                    previous.done = true;
                }
                record.configuration = copy;
                record.generation++;
                record.manifest = null;
                record.attempt = attempt;
                changeState(record, State.INSTALLING);
            }
            if (superseded != null) {
                record.notifyAll();
            }
        }

        return runInstallation(record, attempt);
    }

    public Snapshot verify(String user) {
        User record = findUser(user);
        synchronized (record) {
            String[] manifest = record.manifest == null ? null : record.manifest.clone();
            return new Snapshot(record.state, record.generation, manifest);
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsLock) {
            return new Metrics(pending, installing, active, failed, total);
        }
    }

    private String[] runInstallation(User record, Attempt attempt) {
        String[] manifest;
        try {
            String[] result = installer.install(record.name, attempt.configuration.clone());
            if (result == null) {
                throw new IllegalStateException("Installer returned a null manifest");
            }
            manifest = result.clone();
            for (int i = 0; i < manifest.length; i++) {
                if (manifest[i] == null) {
                    throw new IllegalStateException("Installer returned a null manifest entry");
                }
            }
        } catch (RuntimeException failure) {
            return completeFailure(record, attempt, failure);
        } catch (Error failure) {
            return completeFailure(record, attempt, failure);
        }

        synchronized (record) {
            if (!attempt.done) {
                synchronized (metricsLock) {
                    record.manifest = manifest;
                    attempt.manifest = manifest;
                    attempt.done = true;
                    changeState(record, State.ACTIVE);
                }
                record.notifyAll();
            }
            return attemptResult(attempt);
        }
    }

    private String[] completeFailure(User record, Attempt attempt, Throwable failure) {
        synchronized (record) {
            if (!attempt.done) {
                synchronized (metricsLock) {
                    attempt.failure = failure;
                    attempt.done = true;
                    changeState(record, State.FAILED);
                }
                record.notifyAll();
            }
            return attemptResult(attempt);
        }
    }

    private static String[] attemptResult(Attempt attempt) {
        if (attempt.failure != null) {
            if (attempt.failure instanceof RuntimeException) {
                throw (RuntimeException) attempt.failure;
            }
            throw (Error) attempt.failure;
        }
        return attempt.manifest.clone();
    }

    private void changeState(User record, State next) {
        switch (record.state) {
            case PENDING: pending--; break;
            case INSTALLING: installing--; break;
            case ACTIVE: active--; break;
            case FAILED: failed--; break;
        }
        switch (next) {
            case PENDING: pending++; break;
            case INSTALLING: installing++; break;
            case ACTIVE: active++; break;
            case FAILED: failed++; break;
        }
        record.state = next;
    }

    private User findUser(String name) {
        checkUserName(name);
        Bucket bucket = bucketFor(name);
        synchronized (bucket) {
            for (User current = bucket.head; current != null; current = current.next) {
                if (current.name.equals(name)) {
                    return current;
                }
            }
        }
        throw new IllegalArgumentException("Unknown user: " + name);
    }

    private Bucket bucketFor(String name) {
        return buckets[(name.hashCode() & 0x7fffffff) % buckets.length];
    }

    private static void checkUserName(String user) {
        if (user == null || user.length() == 0) {
            throw new IllegalArgumentException("User must not be null or empty");
        }
    }

    private static String[] copyConfiguration(String[] configuration) {
        if (configuration == null) {
            throw new IllegalArgumentException("Configuration must not be null");
        }
        String[] copy = configuration.clone();
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] == null) {
                throw new IllegalArgumentException("Configuration entry must not be null");
            }
        }
        return copy;
    }
}

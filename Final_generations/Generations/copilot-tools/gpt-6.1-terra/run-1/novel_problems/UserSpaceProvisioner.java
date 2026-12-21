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

        private Metrics(long pending, long installing, long active, long failed,
                        long total) {
            this.pending = pending;
            this.installing = installing;
            this.active = active;
            this.failed = failed;
            this.total = total;
        }
    }

    private static final class Attempt {
        final long generation;
        final String[] configuration;
        boolean done;
        String[] manifest;
        RuntimeException failure;

        Attempt(long generation, String[] configuration) {
            this.generation = generation;
            this.configuration = configuration;
        }
    }

    private static final class User {
        final String name;
        final User next;
        String[] configuration;
        long generation = 1;
        State state = State.PENDING;
        String[] manifest;
        RuntimeException failure;
        Attempt attempt;

        User(String name, String[] configuration, User next) {
            this.name = name;
            this.configuration = configuration;
            this.next = next;
        }
    }

    private static final class Bucket {
        User head;
    }

    private final Installer installer;
    private final Bucket[] buckets = new Bucket[64];
    private final Object metricsLock = new Object();
    private final long[] counts = new long[State.values().length];
    private long total;

    public UserSpaceProvisioner(Installer installer) {
        if (installer == null) {
            throw new IllegalArgumentException("installer is null");
        }
        this.installer = installer;
        for (int i = 0; i < buckets.length; i++) {
            buckets[i] = new Bucket();
        }
    }

    public void register(String user, String[] configuration) {
        checkName(user);
        String[] copy = copyConfiguration(configuration);
        Bucket bucket = bucketFor(user);
        synchronized (bucket) {
            for (User current = bucket.head; current != null; current = current.next) {
                if (current.name.equals(user)) {
                    throw new IllegalArgumentException("user already registered: " + user);
                }
            }
            User entry = new User(user, copy, bucket.head);
            synchronized (metricsLock) {
                bucket.head = entry;
                counts[State.PENDING.ordinal()]++;
                total++;
            }
        }
    }

    public String[] activate(String user) throws InterruptedException {
        User entry = findUser(user);
        Attempt attempt;
        synchronized (entry) {
            if (entry.state == State.ACTIVE) {
                return copyArray(entry.manifest);
            }
            if (entry.state == State.FAILED) {
                throw entry.failure;
            }
            if (entry.state == State.INSTALLING) {
                attempt = entry.attempt;
                while (!attempt.done) {
                    entry.wait();
                }
                return result(attempt);
            }
            attempt = new Attempt(entry.generation, copyArray(entry.configuration));
            synchronized (metricsLock) {
                changeState(entry, State.INSTALLING);
                entry.attempt = attempt;
            }
        }
        return install(entry, attempt);
    }

    public String[] reinstall(String user, String[] configuration) {
        String[] copy = copyConfiguration(configuration);
        User entry = findUser(user);
        Attempt attempt;
        synchronized (entry) {
            if (entry.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("generation overflow");
            }
            attempt = new Attempt(entry.generation + 1, copyArray(copy));
            RuntimeException superseded = entry.state == State.INSTALLING
                    ? new IllegalStateException("installation superseded") : null;
            synchronized (metricsLock) {
                if (superseded != null) {
                    entry.attempt.failure = superseded;
                    entry.attempt.done = true;
                }
                entry.configuration = copy;
                entry.generation = attempt.generation;
                entry.manifest = null;
                entry.failure = null;
                entry.attempt = attempt;
                changeState(entry, State.INSTALLING);
            }
            if (superseded != null) {
                entry.notifyAll();
            }
        }
        return install(entry, attempt);
    }

    public Status verify(String user) {
        User entry = findUser(user);
        synchronized (entry) {
            return new Status(entry.state, entry.generation,
                    entry.manifest == null ? null : copyArray(entry.manifest));
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsLock) {
            return new Metrics(counts[State.PENDING.ordinal()],
                    counts[State.INSTALLING.ordinal()], counts[State.ACTIVE.ordinal()],
                    counts[State.FAILED.ordinal()], total);
        }
    }

    private String[] install(User entry, Attempt attempt) {
        String[] manifest = null;
        RuntimeException failure = null;
        try {
            manifest = copyManifest(installer.install(entry.name, attempt.configuration));
        } catch (RuntimeException exception) {
            failure = exception;
        } catch (Error error) {
            failure = new IllegalStateException("installer failed", error);
        }
        synchronized (entry) {
            if (attempt.done) {
                return result(attempt);
            }
            synchronized (metricsLock) {
                entry.manifest = manifest;
                entry.failure = failure;
                entry.attempt = null;
                changeState(entry, failure == null ? State.ACTIVE : State.FAILED);
                attempt.manifest = manifest;
                attempt.failure = failure;
                attempt.done = true;
            }
            entry.notifyAll();
            return result(attempt);
        }
    }

    private static String[] result(Attempt attempt) {
        if (attempt.failure != null) {
            throw attempt.failure;
        }
        return copyArray(attempt.manifest);
    }

    private void changeState(User entry, State state) {
        counts[entry.state.ordinal()]--;
        counts[state.ordinal()]++;
        entry.state = state;
    }

    private User findUser(String name) {
        checkName(name);
        Bucket bucket = bucketFor(name);
        synchronized (bucket) {
            for (User entry = bucket.head; entry != null; entry = entry.next) {
                if (entry.name.equals(name)) {
                    return entry;
                }
            }
        }
        throw new IllegalArgumentException("unknown user: " + name);
    }

    private Bucket bucketFor(String name) {
        return buckets[(name.hashCode() & 0x7fffffff) % buckets.length];
    }

    private static void checkName(String name) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("user is null or empty");
        }
    }

    private static String[] copyConfiguration(String[] configuration) {
        if (configuration == null) {
            throw new IllegalArgumentException("configuration is null");
        }
        String[] copy = copyArray(configuration);
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] == null) {
                throw new IllegalArgumentException("configuration contains null");
            }
        }
        return copy;
    }

    private static String[] copyManifest(String[] manifest) {
        if (manifest == null) {
            throw new IllegalStateException("installer returned a null manifest");
        }
        String[] copy = copyArray(manifest);
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] == null) {
                throw new IllegalStateException("installer returned a null manifest entry");
            }
        }
        return copy;
    }

    private static String[] copyArray(String[] source) {
        String[] copy = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }
}

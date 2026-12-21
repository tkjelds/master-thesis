@UserSpaceProvisioner.ThreadSafe
public final class UserSpaceProvisioner {
    @interface ThreadSafe {}


    public interface Installer {
        String[] install(String user, String[] configuration);
    }

    public enum State { PENDING, INSTALLING, ACTIVE, FAILED }

    public static final class Status {
        private final String user;
        private final State state;
        private final long generation;
        private final String[] manifest;

        Status(String user, State state, long generation, String[] manifest) {
            this.user = user;
            this.state = state;
            this.generation = generation;
            this.manifest = manifest;
        }

        public String getUser() { return user; }
        public State getState() { return state; }
        public long getGeneration() { return generation; }
        public String[] getManifest() { return manifest == null ? null : manifest.clone(); }
    }

    public static final class Metrics {
        private final int pending;
        private final int installing;
        private final int active;
        private final int failed;
        private final int totalUsers;

        Metrics(int pending, int installing, int active, int failed) {
            this.pending = pending;
            this.installing = installing;
            this.active = active;
            this.failed = failed;
            this.totalUsers = pending + installing + active + failed;
        }

        public int getPending() { return pending; }
        public int getInstalling() { return installing; }
        public int getActive() { return active; }
        public int getFailed() { return failed; }
        public int getTotalUsers() { return totalUsers; }
    }

    private static final int BUCKET_COUNT = 64;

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

    private static final class UserRecord {
        final String name;
        long generation;
        String[] configuration;
        String[] manifest;
        RuntimeException failure;
        State state;
        Attempt attempt;
        UserRecord next;

        UserRecord(String name, String[] configuration) {
            this.name = name;
            this.configuration = configuration;
            this.generation = 1L;
            this.state = State.PENDING;
        }
    }

    private static final class Bucket {
        UserRecord head;
    }

    private final Installer installer;
    private final Bucket[] buckets = new Bucket[BUCKET_COUNT];
    private final Object statsLock = new Object();
    private final int[] counts = new int[State.values().length];

    public UserSpaceProvisioner(Installer installer) {
        if (installer == null) {
            throw new IllegalArgumentException("installer must not be null");
        }
        this.installer = installer;
        for (int i = 0; i < BUCKET_COUNT; i++) {
            buckets[i] = new Bucket();
        }
    }

    public void register(String user, String[] configuration) {
        checkUser(user);
        String[] cfg = copyConfiguration(configuration);
        Bucket b = bucketFor(user);
        synchronized (b) {
            for (UserRecord r = b.head; r != null; r = r.next) {
                if (r.name.equals(user)) {
                    throw new IllegalArgumentException("duplicate user: " + user);
                }
            }
            UserRecord rec = new UserRecord(user, cfg);
            rec.next = b.head;
            b.head = rec;
            synchronized (statsLock) {
                counts[State.PENDING.ordinal()]++;
            }
        }
    }

    public String[] activate(String user) throws InterruptedException {
        UserRecord r = requireRecord(user);
        Attempt claimed;
        String[] cfg;
        synchronized (r) {
            if (r.state == State.ACTIVE) {
                return r.manifest.clone();
            }
            if (r.state == State.FAILED) {
                throw r.failure;
            }
            if (r.state == State.INSTALLING) {
                Attempt joined = r.attempt;
                while (!joined.done) {
                    r.wait();
                }
                return outcome(joined);
            }
            // PENDING: claim the current generation
            claimed = new Attempt(r.generation);
            r.attempt = claimed;
            setState(r, State.INSTALLING);
            cfg = r.configuration.clone();
        }
        return runAttempt(r, claimed, cfg);
    }

    public void reinstall(String user, String[] configuration) {
        UserRecord r = requireRecord(user);
        String[] cfg = copyConfiguration(configuration);
        Attempt started;
        String[] installCfg;
        synchronized (r) {
            if (r.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow for user: " + user);
            }
            if (r.attempt != null) {
                Attempt old = r.attempt;
                old.superseded = true;
                old.done = true;
                r.attempt = null;
            }
            r.generation++;
            r.configuration = cfg;
            r.manifest = null;
            r.failure = null;
            started = new Attempt(r.generation);
            r.attempt = started;
            setState(r, State.INSTALLING);
            installCfg = r.configuration.clone();
            r.notifyAll();
        }
        runAttempt(r, started, installCfg);
    }

    public Status verify(String user) {
        UserRecord r = requireRecord(user);
        synchronized (r) {
            String[] m = (r.state == State.ACTIVE) ? r.manifest.clone() : null;
            return new Status(r.name, r.state, r.generation, m);
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (statsLock) {
            return new Metrics(
                    counts[State.PENDING.ordinal()],
                    counts[State.INSTALLING.ordinal()],
                    counts[State.ACTIVE.ordinal()],
                    counts[State.FAILED.ordinal()]);
        }
    }

    // Runs the installer outside all monitors, then publishes the outcome.
    private String[] runAttempt(UserRecord r, Attempt a, String[] cfg) {
        String[] manifest = null;
        RuntimeException failure = null;
        boolean completed = false;
        try {
            String[] result = installer.install(r.name, cfg);
            manifest = checkedManifest(result);
            completed = true;
        } catch (RuntimeException e) {
            failure = e;
            completed = true;
        } finally {
            if (!completed) {
                failure = new IllegalStateException("installer failed abnormally for user: " + r.name);
            }
            publish(r, a, manifest, failure);
        }
        if (failure != null) {
            throw failure;
        }
        return manifest.clone();
    }

    private void publish(UserRecord r, Attempt a, String[] manifest, RuntimeException failure) {
        synchronized (r) {
            if (r.attempt != a) {
                // Superseded: newer state must not be overwritten.
                return;
            }
            r.attempt = null;
            a.done = true;
            if (failure == null) {
                a.manifest = manifest;
                r.manifest = manifest;
                r.failure = null;
                setState(r, State.ACTIVE);
            } else {
                a.failure = failure;
                r.failure = failure;
                r.manifest = null;
                setState(r, State.FAILED);
            }
            r.notifyAll();
        }
    }

    // Called while holding the record monitor.
    private void setState(UserRecord r, State to) {
        synchronized (statsLock) {
            counts[r.state.ordinal()]--;
            counts[to.ordinal()]++;
        }
        r.state = to;
    }

    private String[] outcome(Attempt a) {
        if (a.superseded) {
            throw new IllegalStateException("installation attempt was superseded by reinstall");
        }
        if (a.failure != null) {
            throw a.failure;
        }
        return a.manifest.clone();
    }

    private Bucket bucketFor(String user) {
        int idx = (user.hashCode() & 0x7fffffff) % BUCKET_COUNT;
        return buckets[idx];
    }

    private UserRecord requireRecord(String user) {
        checkUser(user);
        Bucket b = bucketFor(user);
        synchronized (b) {
            for (UserRecord r = b.head; r != null; r = r.next) {
                if (r.name.equals(user)) {
                    return r;
                }
            }
        }
        throw new IllegalArgumentException("unknown user: " + user);
    }

    private static void checkUser(String user) {
        if (user == null || user.length() == 0) {
            throw new IllegalArgumentException("username must be non-null and non-empty");
        }
    }

    private static String[] copyConfiguration(String[] configuration) {
        if (configuration == null) {
            throw new IllegalArgumentException("configuration must not be null");
        }
        for (String entry : configuration) {
            if (entry == null) {
                throw new IllegalArgumentException("configuration entries must not be null");
            }
        }
        return configuration.clone();
    }

    private static String[] checkedManifest(String[] manifest) {
        if (manifest == null) {
            throw new IllegalStateException("installer returned null manifest");
        }
        for (String entry : manifest) {
            if (entry == null) {
                throw new IllegalStateException("installer returned manifest with null entry");
            }
        }
        return manifest.clone();
    }
}

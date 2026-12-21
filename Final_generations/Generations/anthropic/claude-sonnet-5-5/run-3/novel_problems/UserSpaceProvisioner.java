import java.lang.*;

@UserSpaceProvisioner.ThreadSafe
public class UserSpaceProvisioner {
    @interface ThreadSafe {}


    public interface Installer {
        String[] install(String user, String[] configuration);
    }

    public enum Status {
        PENDING, INSTALLING, ACTIVE, FAILED
    }

    public static final class Snapshot {
        private final Status status;
        private final long generation;
        private final String[] manifest;

        Snapshot(Status status, long generation, String[] manifest) {
            this.status = status;
            this.generation = generation;
            this.manifest = manifest;
        }

        public Status getStatus() {
            return status;
        }

        public long getGeneration() {
            return generation;
        }

        public String[] getManifest() {
            return manifest == null ? null : manifest.clone();
        }
    }

    public static final class Metrics {
        private final int pending, installing, active, failed, total;

        Metrics(int pending, int installing, int active, int failed, int total) {
            this.pending = pending;
            this.installing = installing;
            this.active = active;
            this.failed = failed;
            this.total = total;
        }

        public int getPending() { return pending; }
        public int getInstalling() { return installing; }
        public int getActive() { return active; }
        public int getFailed() { return failed; }
        public int getTotal() { return total; }
    }

    private static final class Entry {
        final String user;
        final Entry next;
        // all below guarded by this entry's monitor
        Status state = Status.PENDING;
        long generation = 1;
        String[] config;
        String[] manifest;
        RuntimeException failure;

        Entry(String user, String[] config, Entry next) {
            this.user = user;
            this.config = config;
            this.next = next;
        }
    }

    private static final int BUCKETS = 256;
    private final Entry[] heads = new Entry[BUCKETS];
    private final Object[] locks = new Object[BUCKETS];

    private final Object metricsLock = new Object();
    private final int[] counts = new int[4]; // guarded by metricsLock
    private int totalUsers; // guarded by metricsLock

    private final Installer installer;

    public UserSpaceProvisioner(Installer installer) {
        if (installer == null) {
            throw new IllegalArgumentException("installer is null");
        }
        this.installer = installer;
        for (int i = 0; i < BUCKETS; i++) {
            locks[i] = new Object();
        }
    }

    private static int bucketOf(String user) {
        return (user.hashCode() & 0x7fffffff) % BUCKETS;
    }

    private Entry find(String user) {
        if (user == null || user.isEmpty()) {
            throw new IllegalArgumentException("invalid user");
        }
        int b = bucketOf(user);
        Entry found = null;
        synchronized (locks[b]) {
            for (Entry e = heads[b]; e != null; e = e.next) {
                if (e.user.equals(user)) {
                    found = e;
                    break;
                }
            }
        }
        if (found == null) {
            throw new IllegalArgumentException("unknown user: " + user);
        }
        return found;
    }

    private static String[] copyConfig(String[] configuration) {
        if (configuration == null) {
            throw new IllegalArgumentException("configuration is null");
        }
        String[] c = configuration.clone();
        for (String s : c) {
            if (s == null) {
                throw new IllegalArgumentException("null configuration entry");
            }
        }
        return c;
    }

    // Must be called holding e's monitor.
    private void setState(Entry e, Status ns) {
        Status old = e.state;
        synchronized (metricsLock) {
            counts[old.ordinal()]--;
            counts[ns.ordinal()]++;
        }
        e.state = ns;
    }

    public void register(String user, String[] configuration) {
        if (user == null || user.isEmpty()) {
            throw new IllegalArgumentException("invalid user");
        }
        String[] cfg = copyConfig(configuration);
        int b = bucketOf(user);
        synchronized (locks[b]) {
            for (Entry e = heads[b]; e != null; e = e.next) {
                if (e.user.equals(user)) {
                    throw new IllegalArgumentException("duplicate user: " + user);
                }
            }
            heads[b] = new Entry(user, cfg, heads[b]);
            synchronized (metricsLock) {
                counts[Status.PENDING.ordinal()]++;
                totalUsers++;
            }
        }
    }

    public String[] activate(String user) throws InterruptedException {
        Entry e = find(user);
        long gen;
        String[] cfg;
        synchronized (e) {
            switch (e.state) {
                case ACTIVE:
                    return e.manifest.clone();
                case FAILED:
                    throw e.failure;
                case INSTALLING: {
                    long g = e.generation;
                    while (e.generation == g && e.state == Status.INSTALLING) {
                        e.wait();
                    }
                    if (e.generation != g) {
                        throw new IllegalStateException(
                                "installation superseded for user " + user);
                    }
                    if (e.state == Status.ACTIVE) {
                        return e.manifest.clone();
                    }
                    throw e.failure;
                }
                default: // PENDING
                    setState(e, Status.INSTALLING);
                    gen = e.generation;
                    cfg = e.config.clone();
                    break;
            }
        }
        return runAttempt(e, gen, cfg);
    }

    public String[] reinstall(String user, String[] configuration) {
        Entry e = find(user);
        String[] newCfg = copyConfig(configuration);
        long gen;
        String[] cfg;
        synchronized (e) {
            if (e.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("generation overflow");
            }
            e.generation++;
            e.config = newCfg;
            e.manifest = null;
            e.failure = null;
            setState(e, Status.INSTALLING);
            gen = e.generation;
            cfg = newCfg.clone();
            e.notifyAll(); // wake joiners of superseded attempt
        }
        return runAttempt(e, gen, cfg);
    }

    private String[] runAttempt(Entry e, long gen, String[] cfg) {
        String[] result = null;
        Throwable thrown = null;
        try {
            result = installer.install(e.user, cfg);
        } catch (Throwable t) {
            thrown = t;
        }
        RuntimeException toThrow = null;
        Error errToThrow = null;
        String[] ret = null;
        synchronized (e) {
            boolean current = e.generation == gen && e.state == Status.INSTALLING;
            if (!current) {
                if (thrown instanceof Error) {
                    errToThrow = (Error) thrown;
                } else {
                    toThrow = new IllegalStateException(
                            "installation superseded for user " + e.user);
                }
            } else {
                RuntimeException failure = null;
                if (thrown != null) {
                    failure = (thrown instanceof RuntimeException)
                            ? (RuntimeException) thrown
                            : new IllegalStateException("installer failed", thrown);
                } else if (result == null) {
                    failure = new IllegalStateException("installer returned null manifest");
                } else {
                    for (String s : result) {
                        if (s == null) {
                            failure = new IllegalStateException(
                                    "installer returned manifest with null entry");
                            break;
                        }
                    }
                }
                if (failure == null) {
                    e.manifest = result.clone();
                    e.failure = null;
                    setState(e, Status.ACTIVE);
                    ret = result.clone();
                } else {
                    e.manifest = null;
                    e.failure = failure;
                    setState(e, Status.FAILED);
                    if (thrown instanceof Error) {
                        errToThrow = (Error) thrown;
                    } else {
                        toThrow = failure;
                    }
                }
                e.notifyAll();
            }
        }
        if (errToThrow != null) {
            throw errToThrow;
        }
        if (toThrow != null) {
            throw toThrow;
        }
        return ret;
    }

    public Snapshot verify(String user) {
        Entry e = find(user);
        synchronized (e) {
            return new Snapshot(e.state, e.generation,
                    e.state == Status.ACTIVE && e.manifest != null ? e.manifest.clone() : null);
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsLock) {
            return new Metrics(counts[Status.PENDING.ordinal()],
                    counts[Status.INSTALLING.ordinal()],
                    counts[Status.ACTIVE.ordinal()],
                    counts[Status.FAILED.ordinal()],
                    totalUsers);
        }
    }
}

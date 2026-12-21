@UserSpaceProvisioner.ThreadSafe
public class UserSpaceProvisioner {
    @interface ThreadSafe {}


    public interface Installer {
        String[] install(String user, String[] configuration);
    }

    public enum State {
        PENDING, INSTALLING, ACTIVE, FAILED
    }

    public static final class Status {
        private final State state;
        private final int generation;
        private final String[] manifest;

        private Status(State state, int generation, String[] manifest) {
            this.state = state;
            this.generation = generation;
            this.manifest = manifest;
        }

        public State getState() {
            return state;
        }

        public int getGeneration() {
            return generation;
        }

        public String[] getManifest() {
            return copyArray(manifest);
        }
    }

    public static final class Metrics {
        private final int pending;
        private final int installing;
        private final int active;
        private final int failed;
        private final int total;

        private Metrics(int pending, int installing, int active, int failed, int total) {
            this.pending = pending;
            this.installing = installing;
            this.active = active;
            this.failed = failed;
            this.total = total;
        }

        public int getPending() {
            return pending;
        }

        public int getInstalling() {
            return installing;
        }

        public int getActive() {
            return active;
        }

        public int getFailed() {
            return failed;
        }

        public int getTotal() {
            return total;
        }
    }

    // One installation attempt. Fields guarded by the owning UserRecord's monitor.
    private static final class Attempt {
        final int generation;
        boolean finished;
        boolean superseded;
        String[] manifest;
        RuntimeException failure;

        Attempt(int generation) {
            this.generation = generation;
        }
    }

    // Per-user state. All fields guarded by the record's own monitor.
    private static final class UserRecord {
        final String name;
        String[] configuration;
        int generation;
        State state;
        String[] manifest;
        RuntimeException failure;
        Attempt current;

        UserRecord(String name, String[] configuration) {
            this.name = name;
            this.configuration = configuration;
            this.generation = 1;
            this.state = State.PENDING;
        }
    }

    // Simple chained hash table entry, guarded by registryLock.
    private static final class Entry {
        final String key;
        final UserRecord value;
        Entry next;

        Entry(String key, UserRecord value, Entry next) {
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    private final Installer installer;

    // Lock order: registryLock -> metricsLock, and recordMonitor -> metricsLock.
    // metricsLock is a leaf; no other lock is acquired while holding it.
    private final Object registryLock = new Object();
    private final Object metricsLock = new Object();

    private Entry[] buckets = new Entry[16];
    private int size;

    private final int[] stateCounts = new int[4];
    private int totalUsers;

    public UserSpaceProvisioner(Installer installer) {
        if (installer == null) {
            throw new IllegalArgumentException("installer must not be null");
        }
        this.installer = installer;
    }

    public void register(String user, String[] configuration) {
        validateUser(user);
        String[] cfg = copyConfiguration(configuration);
        UserRecord record = new UserRecord(user, cfg);
        synchronized (registryLock) {
            if (findLocked(user) != null) {
                throw new IllegalArgumentException("duplicate user: " + user);
            }
            insertLocked(user, record);
            synchronized (metricsLock) {
                stateCounts[State.PENDING.ordinal()]++;
                totalUsers++;
            }
        }
    }

    public String[] activate(String user) throws InterruptedException {
        UserRecord u = lookupExisting(user);
        Attempt joinTarget = null;
        Attempt claimed = null;
        String[] cfg = null;

        synchronized (u) {
            if (u.state == State.ACTIVE) {
                return copyArray(u.manifest);
            }
            if (u.state == State.FAILED) {
                throw u.failure;
            }
            if (u.state == State.INSTALLING) {
                joinTarget = u.current;
            } else {
                cfg = copyArray(u.configuration);
                claimed = new Attempt(u.generation);
                u.current = claimed;
                setState(u, State.INSTALLING);
            }
        }

        if (joinTarget != null) {
            return awaitAttempt(u, joinTarget);
        }

        if (!runAttempt(u, claimed, cfg)) {
            throw new IllegalStateException("installation of generation "
                    + claimed.generation + " was superseded");
        }
        return awaitAttempt(u, claimed);
    }

    public void reinstall(String user, String[] configuration) {
        UserRecord u = lookupExisting(user);
        String[] cfg = copyConfiguration(configuration);
        Attempt att;
        String[] runCfg;

        synchronized (u) {
            if (u.generation == Integer.MAX_VALUE) {
                throw new IllegalStateException("generation overflow for user: " + user);
            }
            if (u.current != null) {
                u.current.superseded = true;
                u.current = null;
            }
            u.generation++;
            u.configuration = cfg;
            u.manifest = null;
            u.failure = null;
            att = new Attempt(u.generation);
            u.current = att;
            runCfg = copyArray(cfg);
            setState(u, State.INSTALLING);
            u.notifyAll();
        }

        runAttempt(u, att, runCfg);
    }

    public Status verify(String user) {
        UserRecord u = lookupExisting(user);
        synchronized (u) {
            String[] manifest = (u.state == State.ACTIVE) ? copyArray(u.manifest) : null;
            return new Status(u.state, u.generation, manifest);
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsLock) {
            return new Metrics(
                    stateCounts[State.PENDING.ordinal()],
                    stateCounts[State.INSTALLING.ordinal()],
                    stateCounts[State.ACTIVE.ordinal()],
                    stateCounts[State.FAILED.ordinal()],
                    totalUsers);
        }
    }

    // ---- internal helpers ----

    // Runs the installer outside all monitors, then publishes the result if still current.
    // Returns false if the attempt was superseded (result discarded).
    private boolean runAttempt(UserRecord u, Attempt att, String[] cfg) {
        String[] result = null;
        RuntimeException failure = null;
        try {
            result = installer.install(u.name, cfg);
        } catch (RuntimeException e) {
            failure = e;
        } catch (Error e) {
            failure = new IllegalStateException("installer error", e);
        }

        if (failure == null && !isValidManifest(result)) {
            failure = new IllegalStateException("invalid manifest for user: " + u.name);
        }
        String[] manifest = (failure == null) ? copyArray(result) : null;

        synchronized (u) {
            if (att.superseded) {
                return false;
            }
            att.finished = true;
            u.current = null;
            if (failure == null) {
                att.manifest = manifest;
                u.manifest = copyArray(manifest);
                u.failure = null;
                setState(u, State.ACTIVE);
            } else {
                att.failure = failure;
                u.failure = failure;
                u.manifest = null;
                setState(u, State.FAILED);
            }
            u.notifyAll();
        }
        return true;
    }

    // Joins an attempt: waits interruptibly until it finishes or is superseded.
    private String[] awaitAttempt(UserRecord u, Attempt att) throws InterruptedException {
        synchronized (u) {
            while (true) {
                if (att.finished) {
                    if (att.failure != null) {
                        throw att.failure;
                    }
                    return copyArray(att.manifest);
                }
                if (att.superseded) {
                    throw new IllegalStateException("installation of generation "
                            + att.generation + " was superseded");
                }
                u.wait();
            }
        }
    }

    // Must be called while holding u's monitor.
    private void setState(UserRecord u, State to) {
        synchronized (metricsLock) {
            stateCounts[u.state.ordinal()]--;
            stateCounts[to.ordinal()]++;
        }
        u.state = to;
    }

    private UserRecord lookupExisting(String user) {
        validateUser(user);
        UserRecord u;
        synchronized (registryLock) {
            u = findLocked(user);
        }
        if (u == null) {
            throw new IllegalArgumentException("unknown user: " + user);
        }
        return u;
    }

    // Caller must hold registryLock.
    private UserRecord findLocked(String key) {
        int idx = indexFor(key, buckets.length);
        for (Entry e = buckets[idx]; e != null; e = e.next) {
            if (e.key.equals(key)) {
                return e.value;
            }
        }
        return null;
    }

    // Caller must hold registryLock.
    private void insertLocked(String key, UserRecord value) {
        if (size + 1 > buckets.length * 3 / 4) {
            resizeLocked();
        }
        int idx = indexFor(key, buckets.length);
        buckets[idx] = new Entry(key, value, buckets[idx]);
        size++;
    }

    // Caller must hold registryLock.
    private void resizeLocked() {
        Entry[] old = buckets;
        Entry[] fresh = new Entry[old.length * 2];
        for (int i = 0; i < old.length; i++) {
            Entry e = old[i];
            while (e != null) {
                Entry next = e.next;
                int idx = indexFor(e.key, fresh.length);
                e.next = fresh[idx];
                fresh[idx] = e;
                e = next;
            }
        }
        buckets = fresh;
    }

    private static int indexFor(String key, int n) {
        return (key.hashCode() & 0x7fffffff) % n;
    }

    private static void validateUser(String user) {
        if (user == null || user.isEmpty()) {
            throw new IllegalArgumentException("username must be non-null and non-empty");
        }
    }

    private static String[] copyConfiguration(String[] configuration) {
        if (configuration == null) {
            throw new IllegalArgumentException("configuration must not be null");
        }
        String[] copy = new String[configuration.length];
        for (int i = 0; i < configuration.length; i++) {
            if (configuration[i] == null) {
                throw new IllegalArgumentException("configuration entries must not be null");
            }
            copy[i] = configuration[i];
        }
        return copy;
    }

    private static boolean isValidManifest(String[] manifest) {
        if (manifest == null) {
            return false;
        }
        for (int i = 0; i < manifest.length; i++) {
            if (manifest[i] == null) {
                return false;
            }
        }
        return true;
    }

    private static String[] copyArray(String[] src) {
        if (src == null) {
            return null;
        }
        String[] copy = new String[src.length];
        for (int i = 0; i < src.length; i++) {
            copy[i] = src[i];
        }
        return copy;
    }
}

@UserSpaceProvisioner.ThreadSafe
public final class UserSpaceProvisioner {
    @interface ThreadSafe {}


    public interface Installer {
        String[] install(String user, String[] configuration);
    }

    public enum State {
        PENDING, INSTALLING, ACTIVE, FAILED
    }

    public static final class Snapshot {
        private final String user;
        private final State state;
        private final long generation;
        private final String[] manifest;

        private Snapshot(String user, State state, long generation, String[] manifest) {
            this.user = user;
            this.state = state;
            this.generation = generation;
            this.manifest = manifest;
        }

        public String user() {
            return user;
        }

        public State state() {
            return state;
        }

        public long generation() {
            return generation;
        }

        public String[] manifest() {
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

        public int pending() {
            return pending;
        }

        public int installing() {
            return installing;
        }

        public int active() {
            return active;
        }

        public int failed() {
            return failed;
        }

        public int total() {
            return total;
        }
    }

    private enum Outcome {
        NONE, SUCCESS, FAILURE, SUPERSEDED
    }

    private static final class Attempt {
        final long generation;
        boolean done;
        Outcome outcome = Outcome.NONE;
        String[] manifest;
        RuntimeException failure;

        Attempt(long generation) {
            this.generation = generation;
        }
    }

    private static final class UserRecord {
        final String name;
        String[] configuration;
        long generation;
        State state = State.PENDING;
        String[] manifest;
        RuntimeException failure;
        Attempt current;

        UserRecord(String name, String[] configuration) {
            this.name = name;
            this.configuration = configuration;
        }
    }

    private static final class Node {
        final String key;
        final UserRecord value;
        Node next;

        Node(String key, UserRecord value, Node next) {
            this.key = key;
            this.value = value;
            this.next = next;
        }
    }

    private final Installer installer;

    // Registry lock: guards only the hash table of users (brief critical sections).
    private final Object registryLock = new Object();
    private Node[] buckets = new Node[16];
    private int size;

    // Metrics lock: guards per-state counters and total (brief, never calls out).
    private final Object countLock = new Object();
    private final int[] counts = new int[State.values().length];
    private int total;

    public UserSpaceProvisioner(Installer installer) {
        if (installer == null) {
            throw new IllegalArgumentException("installer must not be null");
        }
        this.installer = installer;
    }

    public void register(String user, String[] configuration) {
        checkUser(user);
        checkConfiguration(configuration);
        UserRecord rec = new UserRecord(user, copyArray(configuration));
        synchronized (registryLock) {
            if (findLocked(user) != null) {
                throw new IllegalArgumentException("duplicate user: " + user);
            }
            insertLocked(user, rec);
            synchronized (countLock) {
                counts[State.PENDING.ordinal()]++;
                total++;
            }
        }
    }

    public String[] activate(String user) throws InterruptedException {
        UserRecord rec = requireUser(user);
        Attempt attempt;
        String[] cfg;
        synchronized (rec) {
            if (rec.state == State.ACTIVE) {
                return copyArray(rec.manifest);
            }
            if (rec.state == State.FAILED) {
                throw rec.failure;
            }
            if (rec.state == State.INSTALLING) {
                return awaitLocked(rec, rec.current);
            }
            // PENDING: claim a new attempt.
            attempt = claimLocked(rec);
            cfg = copyArray(rec.configuration);
        }
        return runAttempt(rec, attempt, cfg);
    }

    public String[] reinstall(String user, String[] configuration) {
        UserRecord rec = requireUser(user);
        checkConfiguration(configuration);
        String[] newCfg = copyArray(configuration);
        Attempt attempt;
        String[] cfg;
        synchronized (rec) {
            if (rec.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("generation overflow for user: " + user);
            }
            rec.generation++;
            if (rec.current != null && !rec.current.done) {
                rec.current.outcome = Outcome.SUPERSEDED;
                rec.current.done = true;
            }
            rec.current = null;
            rec.configuration = newCfg;
            rec.manifest = null;
            rec.failure = null;
            attempt = new Attempt(rec.generation);
            rec.current = attempt;
            moveLocked(rec, State.INSTALLING);
            cfg = copyArray(newCfg);
            rec.notifyAll(); // wake joiners of superseded attempt
        }
        return runAttempt(rec, attempt, cfg);
    }

    public Snapshot verify(String user) {
        UserRecord rec = requireUser(user);
        synchronized (rec) {
            String[] m = rec.state == State.ACTIVE ? copyArray(rec.manifest) : null;
            return new Snapshot(rec.name, rec.state, rec.generation, m);
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (countLock) {
            return new Metrics(
                    counts[State.PENDING.ordinal()],
                    counts[State.INSTALLING.ordinal()],
                    counts[State.ACTIVE.ordinal()],
                    counts[State.FAILED.ordinal()],
                    total);
        }
    }

    // ---------- internal helpers ----------

    // Must be called while holding rec's monitor.
    private Attempt claimLocked(UserRecord rec) {
        Attempt a = new Attempt(rec.generation);
        rec.current = a;
        moveLocked(rec, State.INSTALLING);
        return a;
    }

    // Must be called while holding rec's monitor.
    private void moveLocked(UserRecord rec, State to) {
        State from = rec.state;
        rec.state = to;
        synchronized (countLock) {
            counts[from.ordinal()]--;
            counts[to.ordinal()]++;
        }
    }

    // Must be called while holding rec's monitor. Waits interruptibly for attempt completion.
    private String[] awaitLocked(UserRecord rec, Attempt attempt) throws InterruptedException {
        while (!attempt.done) {
            rec.wait();
        }
        switch (attempt.outcome) {
            case SUCCESS:
                return copyArray(attempt.manifest);
            case FAILURE:
                throw attempt.failure;
            case SUPERSEDED:
                throw new IllegalStateException("installation attempt superseded by reinstall for user: " + rec.name);
            default:
                throw new IllegalStateException("installation attempt has no outcome");
        }
    }

    // Runs the installer outside all monitors, then publishes the outcome.
    private String[] runAttempt(UserRecord rec, Attempt attempt, String[] cfg) {
        String[] manifest = null;
        RuntimeException failure = null;
        try {
            String[] result = installer.install(rec.name, cfg);
            if (result == null || containsNull(result)) {
                failure = new IllegalStateException("invalid manifest for user: " + rec.name);
            } else {
                manifest = copyArray(result);
            }
        } catch (RuntimeException e) {
            failure = e;
        } finally {
            if (manifest == null && failure == null) {
                failure = new IllegalStateException("installer error for user: " + rec.name);
            }
            complete(rec, attempt, manifest, failure);
        }
        synchronized (rec) {
            try {
                return awaitLocked(rec, attempt); // already done; returns without waiting
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("unexpected interruption after completion", e);
            }
        }
    }

    private void complete(UserRecord rec, Attempt attempt, String[] manifest, RuntimeException failure) {
        synchronized (rec) {
            if (attempt.done || rec.current != attempt) {
                // Superseded: newer state must not be overwritten.
                return;
            }
            if (failure == null) {
                attempt.manifest = manifest;
                attempt.outcome = Outcome.SUCCESS;
                rec.manifest = manifest;
                rec.failure = null;
                moveLocked(rec, State.ACTIVE);
            } else {
                attempt.failure = failure;
                attempt.outcome = Outcome.FAILURE;
                rec.manifest = null;
                rec.failure = failure;
                moveLocked(rec, State.FAILED);
            }
            attempt.done = true;
            rec.current = null;
            rec.notifyAll();
        }
    }

    private UserRecord requireUser(String user) {
        checkUser(user);
        UserRecord rec;
        synchronized (registryLock) {
            rec = findLocked(user);
        }
        if (rec == null) {
            throw new IllegalArgumentException("unknown user: " + user);
        }
        return rec;
    }

    private static void checkUser(String user) {
        if (user == null || user.isEmpty()) {
            throw new IllegalArgumentException("username must be non-null and non-empty");
        }
    }

    private static void checkConfiguration(String[] configuration) {
        if (configuration == null) {
            throw new IllegalArgumentException("configuration must not be null");
        }
        if (containsNull(configuration)) {
            throw new IllegalArgumentException("configuration entries must not be null");
        }
    }

    private static boolean containsNull(String[] arr) {
        for (String s : arr) {
            if (s == null) {
                return true;
            }
        }
        return false;
    }

    private static String[] copyArray(String[] src) {
        if (src == null) {
            return null;
        }
        String[] dst = new String[src.length];
        for (int i = 0; i < src.length; i++) {
            dst[i] = src[i];
        }
        return dst;
    }

    // ---------- hash table (guarded by registryLock) ----------

    private static int indexFor(String key, int length) {
        return (key.hashCode() & 0x7fffffff) % length;
    }

    private UserRecord findLocked(String key) {
        for (Node n = buckets[indexFor(key, buckets.length)]; n != null; n = n.next) {
            if (n.key.equals(key)) {
                return n.value;
            }
        }
        return null;
    }

    private void insertLocked(String key, UserRecord value) {
        if (size + 1 > buckets.length * 3 / 4) {
            resizeLocked();
        }
        int i = indexFor(key, buckets.length);
        buckets[i] = new Node(key, value, buckets[i]);
        size++;
    }

    private void resizeLocked() {
        Node[] nb = new Node[buckets.length * 2];
        for (Node head : buckets) {
            Node n = head;
            while (n != null) {
                Node next = n.next;
                int i = indexFor(n.key, nb.length);
                n.next = nb[i];
                nb[i] = n;
                n = next;
            }
        }
        buckets = nb;
    }
}

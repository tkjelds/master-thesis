import java.lang.*;

@UserSpaceProvisioner.ThreadSafe
public class UserSpaceProvisioner {
    @interface ThreadSafe {}


    public interface Installer {
        String[] install(String user, String[] configuration);
    }

    public enum State { PENDING, INSTALLING, ACTIVE, FAILED }

    public static final class Snapshot {
        private final State state;
        private final long generation;
        private final String[] manifest;

        Snapshot(State state, long generation, String[] manifest) {
            this.state = state;
            this.generation = generation;
            this.manifest = manifest;
        }

        public State state() { return state; }
        public long generation() { return generation; }
        public String[] manifest() { return manifest == null ? null : manifest.clone(); }
    }

    public static final class Metrics {
        public final int pending;
        public final int installing;
        public final int active;
        public final int failed;
        public final int total;

        Metrics(int pending, int installing, int active, int failed) {
            this.pending = pending;
            this.installing = installing;
            this.active = active;
            this.failed = failed;
            this.total = pending + installing + active + failed;
        }
    }

    private static final int RUNNING = 0;
    private static final int SUCCESS = 1;
    private static final int FAILURE = 2;
    private static final int SUPERSEDED = 3;

    private static final class Attempt {
        final long generation;
        final Thread runner;
        int outcome = RUNNING;
        String[] manifest;
        RuntimeException failure;

        Attempt(long generation, Thread runner) {
            this.generation = generation;
            this.runner = runner;
        }
    }

    private static final class User {
        final String name;
        State state = State.PENDING;
        long generation = 1;
        String[] config;
        String[] manifest;
        RuntimeException failure;
        Attempt attempt;

        User(String name, String[] config) {
            this.name = name;
            this.config = config;
        }
    }

    private static final class Node {
        final User user;
        Node next;

        Node(User user, Node next) {
            this.user = user;
            this.next = next;
        }
    }

    private static final int BUCKETS = 64;

    private final Installer installer;
    private final Node[] buckets = new Node[BUCKETS];
    private final Object[] bucketLocks = new Object[BUCKETS];
    private final Object countLock = new Object();
    private final int[] counts = new int[4];

    public UserSpaceProvisioner(Installer installer) {
        if (installer == null) {
            throw new IllegalArgumentException("installer is null");
        }
        this.installer = installer;
        for (int i = 0; i < BUCKETS; i++) {
            bucketLocks[i] = new Object();
        }
    }

    private static int bucketOf(String name) {
        return (name.hashCode() & 0x7fffffff) % BUCKETS;
    }

    private static String[] copyConfig(String[] cfg) {
        if (cfg == null) {
            throw new IllegalArgumentException("configuration is null");
        }
        String[] c = new String[cfg.length];
        for (int i = 0; i < cfg.length; i++) {
            if (cfg[i] == null) {
                throw new IllegalArgumentException("configuration entry is null");
            }
            c[i] = cfg[i];
        }
        return c;
    }

    private User find(String name) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("invalid user name");
        }
        int b = bucketOf(name);
        synchronized (bucketLocks[b]) {
            for (Node n = buckets[b]; n != null; n = n.next) {
                if (n.user.name.equals(name)) {
                    return n.user;
                }
            }
        }
        throw new IllegalArgumentException("unknown user: " + name);
    }

    // Caller must hold user's monitor.
    private void setState(User u, State ns) {
        synchronized (countLock) {
            counts[u.state.ordinal()]--;
            counts[ns.ordinal()]++;
        }
        u.state = ns;
    }

    public void register(String user, String[] configuration) {
        if (user == null || user.isEmpty()) {
            throw new IllegalArgumentException("invalid user name");
        }
        String[] cfg = copyConfig(configuration);
        int b = bucketOf(user);
        synchronized (bucketLocks[b]) {
            for (Node n = buckets[b]; n != null; n = n.next) {
                if (n.user.name.equals(user)) {
                    throw new IllegalArgumentException("duplicate user: " + user);
                }
            }
            User u = new User(user, cfg);
            synchronized (countLock) {
                counts[State.PENDING.ordinal()]++;
            }
            buckets[b] = new Node(u, buckets[b]);
        }
    }

    public String[] activate(String user) throws InterruptedException {
        User u = find(user);
        Attempt mine;
        String[] cfg;
        synchronized (u) {
            if (u.state == State.PENDING) {
                mine = new Attempt(u.generation, Thread.currentThread());
                u.attempt = mine;
                setState(u, State.INSTALLING);
                cfg = u.config.clone();
                u.notifyAll();
            } else if (u.state == State.ACTIVE) {
                return u.manifest.clone();
            } else if (u.state == State.FAILED) {
                throw u.failure;
            } else {
                Attempt a = u.attempt;
                if (a.runner == Thread.currentThread()) {
                    throw new IllegalStateException("recursive activation from installer callback");
                }
                while (a.outcome == RUNNING) {
                    u.wait();
                }
                if (a.outcome == SUCCESS) {
                    return a.manifest.clone();
                } else if (a.outcome == FAILURE) {
                    throw a.failure;
                } else {
                    throw new IllegalStateException("installation attempt superseded by reinstall");
                }
            }
        }
        return run(u, mine, cfg);
    }

    public String[] reinstall(String user, String[] configuration) {
        User u = find(user);
        String[] newCfg = copyConfig(configuration);
        Attempt mine;
        String[] cfg;
        synchronized (u) {
            if (u.attempt != null && u.attempt.runner == Thread.currentThread()
                    && u.attempt.outcome == RUNNING) {
                throw new IllegalStateException("recursive reinstall from installer callback");
            }
            if (u.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("generation overflow");
            }
            if (u.attempt != null && u.attempt.outcome == RUNNING) {
                u.attempt.outcome = SUPERSEDED;
            }
            u.generation++;
            u.config = newCfg;
            u.manifest = null;
            u.failure = null;
            mine = new Attempt(u.generation, Thread.currentThread());
            u.attempt = mine;
            setState(u, State.INSTALLING);
            cfg = newCfg.clone();
            u.notifyAll();
        }
        return run(u, mine, cfg);
    }

    private String[] run(User u, Attempt mine, String[] cfg) {
        String[] manifest = null;
        RuntimeException failure = null;
        Throwable fatal = null;
        try {
            String[] raw = installer.install(u.name, cfg);
            if (raw == null) {
                failure = new IllegalStateException("installer returned null manifest");
            } else {
                String[] m = raw.clone();
                boolean ok = true;
                for (int i = 0; i < m.length; i++) {
                    if (m[i] == null) {
                        ok = false;
                        break;
                    }
                }
                if (ok) {
                    manifest = m;
                } else {
                    failure = new IllegalStateException("installer returned manifest with null entry");
                }
            }
        } catch (RuntimeException e) {
            failure = e;
        } catch (Throwable t) {
            fatal = t;
            failure = new IllegalStateException("installer failed: " + t);
        }

        synchronized (u) {
            boolean current = (u.attempt == mine && mine.outcome == RUNNING);
            if (current) {
                if (failure == null) {
                    mine.outcome = SUCCESS;
                    mine.manifest = manifest;
                    u.manifest = manifest.clone();
                    u.failure = null;
                    setState(u, State.ACTIVE);
                } else {
                    mine.outcome = FAILURE;
                    mine.failure = failure;
                    u.manifest = null;
                    u.failure = failure;
                    setState(u, State.FAILED);
                }
                u.notifyAll();
            }
            if (!current) {
                if (fatal instanceof Error) {
                    throw (Error) fatal;
                }
                throw new IllegalStateException("installation attempt superseded by reinstall");
            }
        }
        if (fatal instanceof Error) {
            throw (Error) fatal;
        }
        if (failure != null) {
            throw failure;
        }
        return manifest.clone();
    }

    public Snapshot verify(String user) {
        User u = find(user);
        synchronized (u) {
            return new Snapshot(u.state, u.generation,
                    u.manifest == null ? null : u.manifest.clone());
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (countLock) {
            return new Metrics(counts[State.PENDING.ordinal()],
                    counts[State.INSTALLING.ordinal()],
                    counts[State.ACTIVE.ordinal()],
                    counts[State.FAILED.ordinal()]);
        }
    }
}

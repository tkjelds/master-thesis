import java.lang.*;

@UserSpaceProvisioner.ThreadSafe
public class UserSpaceProvisioner {
    @interface ThreadSafe {}


    public interface Installer {
        String[] install(String user, String[] configuration);
    }

    public enum State { PENDING, INSTALLING, ACTIVE, FAILED }

    public static final class Snapshot {
        private final State status;
        private final long generation;
        private final String[] manifest;

        Snapshot(State status, long generation, String[] manifest) {
            this.status = status;
            this.generation = generation;
            this.manifest = manifest;
        }

        public State getStatus() { return status; }
        public long getGeneration() { return generation; }
        public String[] getManifest() { return manifest == null ? null : manifest.clone(); }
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

    // One installation attempt; fields guarded by the owning User's monitor.
    private static final class Attempt {
        final long generation;
        boolean done;
        boolean superseded;
        String[] manifest;
        RuntimeException failure;

        Attempt(long generation) { this.generation = generation; }
    }

    private static final class User {
        final String name;
        State status = State.PENDING;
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
        final String key;
        final User user;
        Node next;

        Node(String key, User user, Node next) {
            this.key = key;
            this.user = user;
            this.next = next;
        }
    }

    private final Installer installer;

    // Registry (short critical sections only).
    private final Object registryLock = new Object();
    private Node[] buckets = new Node[16];
    private int size = 0;

    // Metrics; lock order: registryLock/user monitor -> statsLock.
    private final Object statsLock = new Object();
    private final int[] counts = new int[4];

    public UserSpaceProvisioner(Installer installer) {
        if (installer == null) throw new IllegalArgumentException("installer is null");
        this.installer = installer;
    }

    private static String[] copyChecked(String[] arr, String what) {
        if (arr == null) throw new IllegalArgumentException(what + " is null");
        String[] c = new String[arr.length];
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] == null) throw new IllegalArgumentException(what + " contains null entry");
            c[i] = arr[i];
        }
        return c;
    }

    private void transition(User u, State to) {
        // caller holds u's monitor
        State from = u.status;
        if (from == to) return;
        synchronized (statsLock) {
            counts[from.ordinal()]--;
            counts[to.ordinal()]++;
            u.status = to;
        }
    }

    private User find(String name) {
        if (name == null) throw new IllegalArgumentException("unknown user");
        synchronized (registryLock) {
            int idx = name.hashCode() & (buckets.length - 1);
            for (Node n = buckets[idx]; n != null; n = n.next) {
                if (n.key.equals(name)) return n.user;
            }
        }
        throw new IllegalArgumentException("unknown user: " + name);
    }

    public void register(String user, String[] configuration) {
        if (user == null || user.isEmpty()) throw new IllegalArgumentException("invalid user name");
        String[] copy = copyChecked(configuration, "configuration");
        synchronized (registryLock) {
            int idx = user.hashCode() & (buckets.length - 1);
            for (Node n = buckets[idx]; n != null; n = n.next) {
                if (n.key.equals(user)) throw new IllegalArgumentException("duplicate user: " + user);
            }
            if (size + 1 > buckets.length - (buckets.length >> 2)) {
                Node[] nb = new Node[buckets.length * 2];
                for (int i = 0; i < buckets.length; i++) {
                    Node n = buckets[i];
                    while (n != null) {
                        Node nx = n.next;
                        int j = n.key.hashCode() & (nb.length - 1);
                        n.next = nb[j];
                        nb[j] = n;
                        n = nx;
                    }
                }
                buckets = nb;
                idx = user.hashCode() & (buckets.length - 1);
            }
            User u = new User(user, copy);
            buckets[idx] = new Node(user, u, buckets[idx]);
            size++;
            synchronized (statsLock) {
                counts[State.PENDING.ordinal()]++;
            }
        }
    }

    public String[] activate(String user) throws InterruptedException {
        User u = find(user);
        Attempt a;
        String[] cfg = null;
        boolean owner = false;
        synchronized (u) {
            switch (u.status) {
                case ACTIVE:
                    return u.manifest.clone();
                case FAILED:
                    throw u.failure;
                case INSTALLING:
                    a = u.attempt;
                    break;
                default: // PENDING
                    a = new Attempt(u.generation);
                    u.attempt = a;
                    transition(u, State.INSTALLING);
                    cfg = u.config.clone();
                    owner = true;
                    break;
            }
        }
        if (owner) {
            runAttempt(u, a, cfg);
        }
        return await(u, a);
    }

    public String[] reinstall(String user, String[] configuration) {
        User u = find(user);
        String[] copy = copyChecked(configuration, "configuration");
        Attempt a;
        String[] cfg;
        synchronized (u) {
            if (u.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("generation overflow");
            }
            if (u.attempt != null && !u.attempt.done) {
                u.attempt.done = true;
                u.attempt.superseded = true;
            }
            u.generation++;
            u.config = copy;
            u.manifest = null;
            u.failure = null;
            a = new Attempt(u.generation);
            u.attempt = a;
            transition(u, State.INSTALLING);
            cfg = copy.clone();
            u.notifyAll();
        }
        runAttempt(u, a, cfg);
        try {
            return await(u, a);
        } catch (InterruptedException e) {
            // attempt is already complete for the owner; cannot actually happen
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private void runAttempt(User u, Attempt a, String[] cfg) {
        String[] result = null;
        RuntimeException failure = null;
        Error error = null;
        try {
            result = installer.install(u.name, cfg);
            if (result == null) {
                failure = new IllegalStateException("installer returned null manifest");
            } else {
                String[] c = new String[result.length];
                for (int i = 0; i < result.length; i++) {
                    if (result[i] == null) {
                        failure = new IllegalStateException("installer returned manifest with null entry");
                        break;
                    }
                    c[i] = result[i];
                }
                result = failure == null ? c : null;
            }
        } catch (RuntimeException e) {
            failure = e;
            result = null;
        } catch (Error e) {
            failure = new IllegalStateException("installer failed with error", e);
            result = null;
            error = e;
        }
        synchronized (u) {
            if (!a.done) {
                a.done = true;
                if (failure != null) {
                    a.failure = failure;
                    u.failure = failure;
                    u.manifest = null;
                    transition(u, State.FAILED);
                } else {
                    a.manifest = result;
                    u.manifest = result;
                    u.failure = null;
                    transition(u, State.ACTIVE);
                }
            }
            u.notifyAll();
        }
        if (error != null) throw error;
    }

    private String[] await(User u, Attempt a) throws InterruptedException {
        synchronized (u) {
            while (!a.done) {
                u.wait();
            }
            if (a.superseded) {
                throw new IllegalStateException("installation of user " + u.name
                        + " generation " + a.generation + " was superseded");
            }
            if (a.failure != null) throw a.failure;
            return a.manifest.clone();
        }
    }

    public Snapshot verify(String user) {
        User u = find(user);
        synchronized (u) {
            return new Snapshot(u.status, u.generation,
                    u.manifest == null ? null : u.manifest.clone());
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (statsLock) {
            return new Metrics(counts[0], counts[1], counts[2], counts[3]);
        }
    }
}

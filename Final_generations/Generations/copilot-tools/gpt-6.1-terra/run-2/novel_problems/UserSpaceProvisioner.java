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

        private Metrics(long pending, long installing, long active, long failed, long total) {
            this.pending = pending;
            this.installing = installing;
            this.active = active;
            this.failed = failed;
            this.total = total;
        }
    }

    private static final class Attempt {
        final Thread owner;
        Attempt nextRunning;
        boolean done;
        String[] manifest;
        RuntimeException failure;

        Attempt(Thread owner) {
            this.owner = owner;
        }
    }

    private static final class User {
        final String name;
        final int hash;
        User next;
        State state = State.PENDING;
        long generation;
        String[] configuration;
        String[] manifest;
        RuntimeException failure;
        Attempt current;
        Attempt running;

        User(String name, int hash, String[] configuration) {
            this.name = name;
            this.hash = hash;
            this.configuration = configuration;
        }
    }

    private static final class Stripe {
        User[] table = new User[8];
        int size;
    }

    private final Installer installer;
    private final Stripe[] stripes = new Stripe[32];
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
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    public void register(String user, String[] configuration) {
        checkName(user);
        String[] copy = copyChecked(configuration, "configuration");
        int hash = hash(user);
        Stripe stripe = stripes[hash & (stripes.length - 1)];
        User entry = new User(user, hash, copy);
        synchronized (stripe) {
            if (findInStripe(stripe, user, hash) != null) {
                throw new IllegalArgumentException("duplicate user: " + user);
            }
            if (stripe.size >= stripe.table.length - stripe.table.length / 4
                    && stripe.table.length < (1 << 30)) {
                grow(stripe);
            }
            int index = bucket(hash, stripe.table.length);
            synchronized (metricsLock) {
                entry.next = stripe.table[index];
                stripe.table[index] = entry;
                stripe.size++;
                pending++;
                total++;
            }
        }
    }

    public String[] activate(String user) throws InterruptedException {
        User entry = findUser(user);
        Attempt attempt;
        String[] configuration;
        synchronized (entry) {
            checkNotRecursive(entry);
            if (entry.state == State.ACTIVE) {
                return copy(entry.manifest);
            }
            if (entry.state == State.FAILED) {
                throw entry.failure;
            }
            if (entry.state == State.INSTALLING) {
                attempt = entry.current;
                while (!attempt.done) {
                    entry.wait();
                }
                return result(attempt);
            }
            configuration = copy(entry.configuration);
            attempt = new Attempt(Thread.currentThread());
            attempt.nextRunning = entry.running;
            entry.running = attempt;
            entry.current = attempt;
            changeState(entry, State.INSTALLING);
        }
        return install(entry, attempt, configuration);
    }

    public String[] reinstall(String user, String[] configuration) {
        checkName(user);
        String[] newConfiguration = copyChecked(configuration, "configuration");
        User entry = findUser(user);
        Attempt attempt;
        String[] callbackConfiguration;
        synchronized (entry) {
            checkNotRecursive(entry);
            if (entry.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("generation overflow");
            }
            callbackConfiguration = copy(newConfiguration);
            attempt = new Attempt(Thread.currentThread());
            Attempt old = entry.current;
            RuntimeException superseded = old == null ? null
                    : new IllegalStateException("installation superseded");
            synchronized (metricsLock) {
                adjust(entry.state, -1);
                entry.state = State.INSTALLING;
                adjust(entry.state, 1);
                entry.generation++;
                entry.configuration = newConfiguration;
                entry.manifest = null;
                entry.failure = null;
                entry.current = attempt;
                attempt.nextRunning = entry.running;
                entry.running = attempt;
                if (old != null) {
                    old.failure = superseded;
                    old.done = true;
                }
            }
            if (old != null) {
                entry.notifyAll();
            }
        }
        return install(entry, attempt, callbackConfiguration);
    }

    public Snapshot verify(String user) {
        User entry = findUser(user);
        synchronized (entry) {
            return new Snapshot(entry.state, entry.generation,
                    entry.manifest == null ? null : copy(entry.manifest));
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsLock) {
            return new Metrics(pending, installing, active, failed, total);
        }
    }

    private String[] install(User entry, Attempt attempt, String[] configuration) {
        String[] manifest = null;
        RuntimeException failure = null;
        try {
            manifest = copyChecked(installer.install(entry.name, configuration), "manifest");
        } catch (RuntimeException ex) {
            failure = ex;
        } catch (Error error) {
            failure = new IllegalStateException("installer failed", error);
        }
        synchronized (entry) {
            removeRunning(entry, attempt);
            if (!attempt.done) {
                synchronized (metricsLock) {
                    adjust(entry.state, -1);
                    entry.state = failure == null ? State.ACTIVE : State.FAILED;
                    entry.manifest = manifest;
                    entry.failure = failure;
                    entry.current = null;
                    adjust(entry.state, 1);
                    attempt.manifest = manifest;
                    attempt.failure = failure;
                    attempt.done = true;
                }
                entry.notifyAll();
            }
            return result(attempt);
        }
    }

    private void changeState(User entry, State state) {
        synchronized (metricsLock) {
            adjust(entry.state, -1);
            entry.state = state;
            adjust(state, 1);
        }
    }

    private void adjust(State state, int delta) {
        switch (state) {
            case PENDING: pending += delta; break;
            case INSTALLING: installing += delta; break;
            case ACTIVE: active += delta; break;
            case FAILED: failed += delta; break;
        }
    }

    private static String[] result(Attempt attempt) {
        if (attempt.failure != null) {
            throw attempt.failure;
        }
        return copy(attempt.manifest);
    }

    private static void checkNotRecursive(User entry) {
        Thread thread = Thread.currentThread();
        for (Attempt attempt = entry.running; attempt != null; attempt = attempt.nextRunning) {
            if (attempt.owner == thread) {
                throw new IllegalStateException("recursive installation of user: " + entry.name);
            }
        }
    }

    private static void removeRunning(User entry, Attempt attempt) {
        Attempt previous = null;
        Attempt current = entry.running;
        while (current != attempt) {
            previous = current;
            current = current.nextRunning;
        }
        if (previous == null) {
            entry.running = current.nextRunning;
        } else {
            previous.nextRunning = current.nextRunning;
        }
    }

    private User findUser(String name) {
        checkName(name);
        int hash = hash(name);
        Stripe stripe = stripes[hash & (stripes.length - 1)];
        synchronized (stripe) {
            User entry = findInStripe(stripe, name, hash);
            if (entry == null) {
                throw new IllegalArgumentException("unknown user: " + name);
            }
            return entry;
        }
    }

    private static User findInStripe(Stripe stripe, String name, int hash) {
        for (User entry = stripe.table[bucket(hash, stripe.table.length)];
                entry != null; entry = entry.next) {
            if (entry.hash == hash && entry.name.equals(name)) {
                return entry;
            }
        }
        return null;
    }

    private static void grow(Stripe stripe) {
        User[] table = new User[stripe.table.length * 2];
        for (int i = 0; i < stripe.table.length; i++) {
            User entry = stripe.table[i];
            while (entry != null) {
                User next = entry.next;
                int index = bucket(entry.hash, table.length);
                entry.next = table[index];
                table[index] = entry;
                entry = next;
            }
        }
        stripe.table = table;
    }

    private static int hash(String name) {
        int hash = name.hashCode();
        return hash ^ (hash >>> 16);
    }

    private static int bucket(int hash, int length) {
        return (hash >>> 5) & (length - 1);
    }

    private static void checkName(String name) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("user must not be null or empty");
        }
    }

    private static String[] copyChecked(String[] values, String name) {
        if (values == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        String[] result = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            String value = values[i];
            if (value == null) {
                throw new IllegalArgumentException(name + " must not contain null");
            }
            result[i] = value;
        }
        return result;
    }

    private static String[] copy(String[] values) {
        String[] result = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = values[i];
        }
        return result;
    }
}

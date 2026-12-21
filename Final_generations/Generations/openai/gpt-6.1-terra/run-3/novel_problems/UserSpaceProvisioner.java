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
        public final State status;
        public final long generation;
        public final String[] manifest;

        private Snapshot(State status, long generation, String[] manifest) {
            this.status = status;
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

        private Metrics(long pending, long installing, long active, long failed) {
            this.pending = pending;
            this.installing = installing;
            this.active = active;
            this.failed = failed;
            this.total = pending + installing + active + failed;
        }
    }

    private static final int STRIPE_COUNT = 64;

    private static final int RUNNING = 0;
    private static final int SUCCEEDED = 1;
    private static final int ATTEMPT_FAILED = 2;
    private static final int SUPERSEDED = 3;

    private static final class Attempt {
        int outcome = RUNNING;
        String[] manifest;
        RuntimeException failure;
    }

    private static final class User {
        final String name;
        String[] configuration;
        long generation;
        State state;
        String[] manifest;
        Attempt attempt;
        User next;

        User(String name, String[] configuration) {
            this.name = name;
            this.configuration = configuration;
            this.generation = 0;
            this.state = State.PENDING;
        }
    }

    private static final class Stripe {
        User users;
    }

    private final Installer installer;
    private final Stripe[] stripes;

    public UserSpaceProvisioner(Installer installer) {
        if (installer == null) {
            throw new IllegalArgumentException("installer must not be null");
        }
        this.installer = installer;
        this.stripes = new Stripe[STRIPE_COUNT];
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    public void register(String user, String[] configuration) {
        validateUser(user);
        String[] copiedConfiguration = copyConfiguration(configuration);
        Stripe stripe = stripeFor(user);

        synchronized (stripe) {
            if (findUser(stripe, user) != null) {
                throw new IllegalArgumentException("user already registered: " + user);
            }
            User entry = new User(user, copiedConfiguration);
            entry.next = stripe.users;
            stripe.users = entry;
        }
    }

    public String[] activate(String user) throws InterruptedException {
        validateUser(user);
        Stripe stripe = stripeFor(user);
        User entry;
        Attempt attempt;
        String[] installationConfiguration;

        synchronized (stripe) {
            entry = requireUser(stripe, user);

            if (entry.state == State.ACTIVE) {
                return copyArray(entry.manifest);
            }
            if (entry.state == State.FAILED) {
                throw entry.attempt.failure;
            }
            if (entry.state == State.INSTALLING) {
                attempt = entry.attempt;
                while (attempt.outcome == RUNNING) {
                    stripe.wait();
                }
                return attemptResult(attempt);
            }

            installationConfiguration = copyArray(entry.configuration);
            attempt = new Attempt();
            entry.attempt = attempt;
            entry.state = State.INSTALLING;
        }

        return performInstallation(stripe, entry, attempt, installationConfiguration);
    }

    public String[] reinstall(String user, String[] configuration) {
        validateUser(user);
        String[] copiedConfiguration = copyConfiguration(configuration);
        String[] installationConfiguration = copyArray(copiedConfiguration);
        Stripe stripe = stripeFor(user);
        User entry;
        Attempt attempt = new Attempt();

        synchronized (stripe) {
            entry = requireUser(stripe, user);
            if (entry.generation == Long.MAX_VALUE) {
                throw new IllegalStateException("generation overflow");
            }

            if (entry.state == State.INSTALLING) {
                entry.attempt.outcome = SUPERSEDED;
            }
            entry.generation++;
            entry.configuration = copiedConfiguration;
            entry.manifest = null;
            entry.attempt = attempt;
            entry.state = State.INSTALLING;
            stripe.notifyAll();
        }

        return performInstallation(stripe, entry, attempt, installationConfiguration);
    }

    public Snapshot verify(String user) {
        validateUser(user);
        Stripe stripe = stripeFor(user);
        synchronized (stripe) {
            User entry = requireUser(stripe, user);
            String[] manifest = entry.manifest == null
                    ? null : copyArray(entry.manifest);
            return new Snapshot(entry.state, entry.generation, manifest);
        }
    }

    public Metrics snapshotMetrics() {
        return snapshotWithLocks(0);
    }

    /*
     * Acquiring the stripes in a fixed order gives the metrics operation one
     * atomic snapshot. Ordinary operations acquire at most one stripe.
     */
    private Metrics snapshotWithLocks(int index) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return snapshotWithLocks(index + 1);
            }
        }

        long pending = 0;
        long installing = 0;
        long active = 0;
        long failed = 0;
        for (int i = 0; i < stripes.length; i++) {
            for (User user = stripes[i].users; user != null; user = user.next) {
                switch (user.state) {
                    case PENDING:
                        pending++;
                        break;
                    case INSTALLING:
                        installing++;
                        break;
                    case ACTIVE:
                        active++;
                        break;
                    case FAILED:
                        failed++;
                        break;
                }
            }
        }
        return new Metrics(pending, installing, active, failed);
    }

    private String[] performInstallation(
            Stripe stripe, User entry, Attempt attempt, String[] configuration) {
        String[] manifest = null;
        RuntimeException failure = null;

        try {
            manifest = copyManifest(installer.install(entry.name, configuration));
        } catch (RuntimeException ex) {
            failure = ex;
        } catch (Throwable ex) {
            // Do not leave waiters blocked if a callback terminates abnormally.
            failure = new IllegalStateException("installer terminated abnormally", ex);
        }

        synchronized (stripe) {
            if (attempt.outcome == SUPERSEDED) {
                throw superseded();
            }

            if (failure != null) {
                attempt.failure = failure;
                attempt.outcome = ATTEMPT_FAILED;
                entry.manifest = null;
                entry.state = State.FAILED;
            } else {
                attempt.manifest = manifest;
                attempt.outcome = SUCCEEDED;
                entry.manifest = manifest;
                entry.state = State.ACTIVE;
            }
            stripe.notifyAll();
            return attemptResult(attempt);
        }
    }

    private static String[] attemptResult(Attempt attempt) {
        if (attempt.outcome == SUCCEEDED) {
            return copyArray(attempt.manifest);
        }
        if (attempt.outcome == ATTEMPT_FAILED) {
            throw attempt.failure;
        }
        if (attempt.outcome == SUPERSEDED) {
            throw superseded();
        }
        throw new IllegalStateException("installation is still running");
    }

    private static IllegalStateException superseded() {
        return new IllegalStateException("installation was superseded");
    }

    private Stripe stripeFor(String user) {
        return stripes[user.hashCode() & (STRIPE_COUNT - 1)];
    }

    private static User findUser(Stripe stripe, String name) {
        for (User user = stripe.users; user != null; user = user.next) {
            if (user.name.equals(name)) {
                return user;
            }
        }
        return null;
    }

    private static User requireUser(Stripe stripe, String name) {
        User user = findUser(stripe, name);
        if (user == null) {
            throw new IllegalArgumentException("unknown user: " + name);
        }
        return user;
    }

    private static void validateUser(String user) {
        if (user == null || user.length() == 0) {
            throw new IllegalArgumentException("username must not be null or empty");
        }
    }

    private static String[] copyConfiguration(String[] configuration) {
        if (configuration == null) {
            throw new IllegalArgumentException("configuration must not be null");
        }
        String[] copy = new String[configuration.length];
        for (int i = 0; i < configuration.length; i++) {
            String value = configuration[i];
            if (value == null) {
                throw new IllegalArgumentException("configuration entry must not be null");
            }
            copy[i] = value;
        }
        return copy;
    }

    private static String[] copyManifest(String[] manifest) {
        if (manifest == null) {
            throw new IllegalStateException("installer returned a null manifest");
        }
        String[] copy = new String[manifest.length];
        for (int i = 0; i < manifest.length; i++) {
            String value = manifest[i];
            if (value == null) {
                throw new IllegalStateException("installer returned a null manifest entry");
            }
            copy[i] = value;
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

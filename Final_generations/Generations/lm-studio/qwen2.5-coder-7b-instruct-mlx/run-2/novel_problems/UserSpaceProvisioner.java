@UserSpaceProvisioner.ThreadSafe
public class UserSpaceProvisioner {
    @interface ThreadSafe {}

    private final Map<String, User> users = new HashMap<>();
    private final Object lock = new Object();

    public void register(String user, String[] configuration) throws IllegalStateException {
        synchronized (lock) {
            if (user == null || user.isEmpty() || configuration == null || configuration.length == 0) {
                throw new IllegalArgumentException("Invalid user or configuration");
            }
            if (users.containsKey(user)) {
                throw new IllegalStateException("User already registered");
            }
            User newUser = new User();
            newUser.state = User.State.PENDING;
            newUser.configuration = configuration.clone();
            users.put(user, newUser);
        }
    }

    public void activate(String user) throws IllegalStateException {
        synchronized (lock) {
            User u = users.get(user);
            if (u == null || !u.state.equals(User.State.PENDING)) {
                throw new IllegalStateException("Invalid user or not in PENDING state");
            }
        }

        User u = users.get(user);
        synchronized (u) {
            String[] manifest = null;
            try {
                install(user, u.configuration);
                manifest = u.manifest.clone();
                u.state = User.State.ACTIVE;
            } catch (RuntimeException e) {
                u.state = User.State.FAILED;
                u.exception = new IllegalStateException("Installation failed", e);
            }
        }

        synchronized (lock) {
            for (User u : users.values()) {
                if (!u.equals(users.get(user))) {
                    synchronized (u) {
                        u.notifyAll();
                    }
                }
            }
        }
    }

    public void reinstall(String user, String[] configuration) throws IllegalStateException {
        synchronized (lock) {
            User u = users.get(user);
            if (u == null || !u.state.equals(User.State.ACTIVE)) {
                throw new IllegalStateException("Invalid user or not in ACTIVE state");
            }
        }

        User u = users.get(user);
        synchronized (u) {
            if (configuration == null || configuration.length == 0) {
                throw new IllegalArgumentException("Invalid configuration");
            }
            int nextGeneration = u.generation + 1;
            if (nextGeneration < u.generation) {
                throw new IllegalStateException("Revision overflow");
            }
            u.generation = nextGeneration;
            u.configuration = configuration.clone();
            String[] manifest = null;
            try {
                install(user, u.configuration);
                manifest = u.manifest.clone();
                u.state = User.State.ACTIVE;
            } catch (RuntimeException e) {
                u.state = User.State.FAILED;
                u.exception = new IllegalStateException("Installation failed", e);
            }
        }

        synchronized (lock) {
            for (User u : users.values()) {
                if (!u.equals(users.get(user))) {
                    synchronized (u) {
                        u.notifyAll();
                    }
                }
            }
        }
    }

    public String[] verify(String user) {
        User u = users.get(user);
        if (u == null) {
            throw new IllegalArgumentException("Invalid user");
        }
        synchronized (lock) {
            return u.state == User.State.ACTIVE ? u.manifest.clone() : null;
        }
    }

    public void snapshotMetrics() {
        int pending = 0, installing = 0, active = 0, failed = 0;
        for (User u : users.values()) {
            switch (u.state) {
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
        System.out.printf("Pending: %d, Installing: %d, Active: %d, Failed: %d\n", pending, installing, active, failed);
    }

    private void install(String user, String[] configuration) {
        // Simulated installation process
        try {
            Thread.sleep((long) (Math.random() * 2000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static class User {
        enum State { PENDING, INSTALLING, ACTIVE, FAILED }
        int generation = 0;
        String[] configuration;
        String[] manifest;
        State state = State.PENDING;
        IllegalStateException exception;

        User() {
            this.manifest = new String[0];
        }
    }
}

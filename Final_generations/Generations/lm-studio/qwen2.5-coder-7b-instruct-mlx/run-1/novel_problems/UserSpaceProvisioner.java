@UserSpaceProvisioner.ThreadSafe
public class UserSpaceProvisioner {
    @interface ThreadSafe {}

    private static final int MAX_GENERATION = Integer.MAX_VALUE / 2;

    private class User {
        String name;
        String[] configuration;
        State state = State.PENDING;
        int generation = 0;
        Throwable failure;

        User(String name, String[] configuration) {
            this.name = name;
            this.configuration = configuration.clone();
        }

        void install(String[] newConfiguration) {
            if (newConfiguration == null || newConfiguration.length == 0) {
                throw new IllegalArgumentException("Invalid configuration");
            }
            System.arraycopy(newConfiguration, 0, this.configuration, 0, newConfiguration.length);
        }
    }

    private enum State {
        PENDING, INSTALLING, ACTIVE, FAILED
    }

    private final Object monitor = new Object();
    private final HashMap<String, User> users = new HashMap<>();

    public void register(String user, String[] configuration) {
        synchronized (monitor) {
            if (user == null || user.isEmpty() || configuration == null || configuration.length == 0) {
                throw new IllegalArgumentException("Invalid user or configuration");
            }
            if (users.containsKey(user)) {
                throw new IllegalStateException("User already exists");
            }

            User newUser = new User(user, configuration);
            users.put(user, newUser);
        }
    }

    public void activate(String user) throws InterruptedException {
        synchronized (monitor) {
            User u = users.get(user);
            if (u == null || u.state != State.PENDING) {
                throw new IllegalStateException("User is not in PENDING state");
            }

            u.state = State.INSTALLING;
            monitor.notifyAll();
        }

        while (true) {
            synchronized (monitor) {
                User u = users.get(user);
                if (u.state == State.INSTALLING) {
                    monitor.wait();
                    continue;
                }
                break;
            }

            if (users.get(user).state == State.ACTIVE) {
                return;
            } else if (users.get(user).state == State.FAILED) {
                throw new IllegalStateException("Failed to activate user");
            }
        }
    }

    public void reinstall(String user, String[] configuration) {
        synchronized (monitor) {
            User u = users.get(user);
            if (u == null || u.state != State.PENDING) {
                throw new IllegalStateException("User is not in PENDING state");
            }

            u.install(configuration);
        }
    }

    public void verify(String user) throws InterruptedException {
        synchronized (monitor) {
            while (users.get(user).state == State.INSTALLING) {
                monitor.wait();
            }
        }

        System.out.println("User: " + user + ", State: " + users.get(user).state);
    }

    public void snapshotMetrics() {
        synchronized (monitor) {
            int pending = 0;
            int installing = 0;
            int active = 0;
            int failed = 0;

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

            System.out.println("Pending: " + pending);
            System.out.println("Installing: " + installing);
            System.out.println("Active: " + active);
            System.out.println("Failed: " + failed);
            System.out.println("Total users: " + users.size());
        }
    }
}

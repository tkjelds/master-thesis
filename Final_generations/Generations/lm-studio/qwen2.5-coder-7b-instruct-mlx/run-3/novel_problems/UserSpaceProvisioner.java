@UserSpaceProvisioner.ThreadSafe
public class UserSpaceProvisioner {
    @interface ThreadSafe {}

    private final static int MAX_USERS = 1024;
    private final static long MAX_MANIFEST_SIZE = Long.MAX_VALUE;

    private User[] users;
    private int userCount;
    private volatile long totalUsers;
    private volatile long activeUsers;

    public UserSpaceProvisioner() {
        users = new User[MAX_USERS];
        userCount = 0;
        totalUsers = 0;
        activeUsers = 0;
    }

    public void register(String user, String[] configuration) throws Exception {
        synchronized (this) {
            if (user == null || user.isEmpty() || configuration == null || configuration.length == 0) {
                throw new IllegalArgumentException("Invalid user or configuration");
            }
            for (int i = 0; i < userCount; ++i) {
                if (users[i].user.equals(user)) {
                    throw new IllegalStateException("Duplicate user registration");
                }
            }
            users[userCount++] = new User(user, configuration);
        }
    }

    public void activate(String user) throws Exception {
        for (int i = 0; i < userCount; ++i) {
            if (users[i].user.equals(user)) {
                synchronized (this) {
                    while (users[i].status != User.Status.PENDING && users[i].status != User.Status.INSTALLING) {
                        wait();
                    }
                    if (users[i].status == User.Status.INSTALLING) {
                        notifyAll();
                        throw new IllegalStateException("User is already being installed");
                    }
                    users[i].status = User.Status.INSTALLING;
                }

                try {
                    final User userObj = users[i];
                    new Thread(() -> {
                        try {
                            String[] manifest = this.install(user, userObj.configuration);
                            synchronized (this) {
                                if (users[i] == userObj && users[i].status == User.Status.INSTALLING) {
                                    users[i].manifest = manifest;
                                    users[i].status = User.Status.ACTIVE;
                                    ++activeUsers;
                                    totalUsers++;
                                    notifyAll();
                                }
                            }
                        } catch (Exception e) {
                            synchronized (this) {
                                if (users[i] == userObj && users[i].status == User.Status.INSTALLING) {
                                    users[i].status = User.Status.FAILED;
                                    notifyAll();
                                }
                            }
                        }
                    }).start();

                } catch (Exception e) {
                    synchronized (this) {
                        if (users[i].status == User.Status.INSTALLING) {
                            users[i].status = User.Status.FAILED;
                            notifyAll();
                        }
                    }
                }

                return;
            }
        }
        throw new IllegalStateException("Unknown user");
    }

    public void reinstall(String user, String[] configuration) throws Exception {
        for (int i = 0; i < userCount; ++i) {
            if (users[i].user.equals(user)) {
                synchronized (this) {
                    while (users[i].status != User.Status.ACTIVE && users[i].status != User.Status.FAILED) {
                        wait();
                    }
                    if (users[i].manifest == null || users[i].manifest.length > MAX_MANIFEST_SIZE) {
                        throw new IllegalStateException("Invalid manifest size");
                    }
                }

                users[i].configuration = configuration;
                ++users[i].generation;

                try {
                    final User userObj = users[i];
                    new Thread(() -> {
                        try {
                            String[] manifest = this.install(user, userObj.configuration);
                            synchronized (this) {
                                if (users[i] == userObj && users[i].status != User.Status.FAILED) {
                                    users[i].manifest = manifest;
                                    notifyAll();
                                }
                            }
                        } catch (Exception e) {
                            synchronized (this) {
                                if (users[i] == userObj && users[i].status != User.Status.FAILED) {
                                    users[i].manifest = null;
                                    notifyAll();
                                }
                            }
                        }
                    }).start();

                } catch (Exception e) {
                    synchronized (this) {
                        if (users[i].status != User.Status.FAILED) {
                            users[i].manifest = null;
                            notifyAll();
                        }
                    }
                }

                return;
            }
        }
        throw new IllegalStateException("Unknown user");
    }

    public String[] verify(String user) throws Exception {
        for (int i = 0; i < userCount; ++i) {
            if (users[i].user.equals(user)) {
                synchronized (this) {
                    while (users[i].status != User.Status.ACTIVE && users[i].status != User.Status.FAILED) {
                        wait();
                    }
                }

                return users[i].manifest != null ? users[i].manifest.clone() : null;
            }
        }
        throw new IllegalStateException("Unknown user");
    }

    public void snapshotMetrics() throws Exception {
        synchronized (this) {
            System.out.println("Total users: " + totalUsers);
            System.out.println("Active users: " + activeUsers);
        }
    }

    public String[] install(String user, String[] configuration) throws Exception {
        // Simulate installation
        Thread.sleep(1000);
        return configuration.clone();
    }

    private static class User {
        enum Status { PENDING, INSTALLING, ACTIVE, FAILED }
        String user;
        String[] configuration;
        String[] manifest;
        long generation;

        User(String user, String[] configuration) {
            this.user = user;
            this.configuration = configuration.clone();
            this.status = Status.PENDING;
        }
    }
}

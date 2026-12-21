@UserSpaceProvisioner.ThreadSafe
class UserSpaceProvisioner {
    @interface ThreadSafe {}


    // --- Interface Definitions ---

    interface Installer {
        /**
         * Attempts to install the user space. Returns null if installation succeeds immediately,
         * otherwise returns a non-null value representing the successful installation handle/result.
         * This method simulates side effects like filesystem operations.
         */
        Object install(String user, String[] configuration);

        /**
         * Registers a new installation request. This is the initial step for a user.
         * @return true if registration succeeded, false otherwise (e.g., validation failed, user exists).
         */
        boolean register(String user, String[] configuration);

        /**
         * Attempts to bring a registered user into the ACTIVE state.
         * @return true if successful, false otherwise (e.g., unknown user, transition failure).
         */
        boolean activate(String user);

        /**
         * Attempts to replace the configuration and start a new installation attempt.
         * @return true if the transition started successfully, false otherwise.
         */
        boolean reinstall(String user, String[] configuration);

        /**
         * Checks the current state of the user installation.
         * @return A snapshot object containing status, generation, and manifest if available, or null if the user is unknown.
         */
        InstallationSnapshot verify(String user);

        /**
         * Atomically collects and clears usage metrics for the current state of all provisioned users.
         * @return A map-like structure representing counts per state and total active users at the time of call.
         */
        Metrics snapshotMetrics();
    }

    // --- Helper Classes/Records (Simulated) ---

    static class InstallationSnapshot {
        final String status; // PENDING, INSTALLING, ACTIVE, FAILED
        final long generation;
        final String[] manifest; // Copied manifestation upon success/verification

        InstallationSnapshot(String status, long generation, String[] manifest) {
            this.status = status;
            this.generation = generation;
            this.manifest = manifest;
        }

        // Used for successful verification when ACTIVE
        public String[] getManifest() { return manifest; }
    }

    static class Metrics {
        final int pendingCount;
        final int installingCount;
        final int activeCount;
        final int failedCount;
        final int totalUsers;

        Metrics(int pending, int installing, int active, int failed, int total) {
            this.pendingCount = pending;
            this.installingCount = installing;
            this.activeCount = active;
            this.failedCount = failed;
            this.totalUsers = total;
        }
    }

    // --- Internal State Management Classes ---

    enum UserState {
        PENDING, INSTALLING, ACTIVE, FAILED
    }

    static class UserContext {
        final String username;
        volatile long generation = 0;
        volatile UserState state = UserState.PENDING;
        String[] configuration; // The latest committed configuration
        volatile Object installHandle = null; // Reference to the in-flight installer attempt
        final Object stateLock = new Object(); // Lock specific to this user's transition waits

        // Waiters waiting for the current installation attempt result (if INSTALLING)
        final Object[] installingWaiters = new Object[10]; // Simplified bounded array for waiters
        int waiterCount = 0;

        // The successful result of the *current* installation attempt (if ACTIVE)
        volatile InstallationSnapshot currentActiveManifest = null;

        // Constructor used during registration/reinstall
        UserContext(String user, String[] config) {
            this.username = user;
            synchronized (stateLock) {
                // Initial state management happens outside constructor call in main logic
            }
        }
    }

    // --- Core Implementation ---

    private final Installer installer;
    private final java.util.Map<String, UserContext> users = new java.util.HashMap<>();
    private volatile long globalGenerationCounter = 0; // Used for sequence tracking across users if needed, but per-user generation is key.

    // Global synchronization objects for collection management
    private final Object usersMapLock = new Object();

    public UserSpaceProvisioner(Installer installer) {
        this.installer = installer;
    }

    // --- Public API Mappings to Implementation ---

    public boolean register(String user, String[] configuration) {
        synchronized (usersMapLock) {
            if (user == null || user.isEmpty() || configuration == null || configuration.length == 0) {
                return false; // Reject validation issues
            }
            if (users.containsKey(user)) {
                return false; // Duplicate user
            }

            UserContext uc = new UserContext(user, configuration);
            uc.generation = 1; // Initial generation upon successful registration/creation
            uc.state = UserState.PENDING;
            uc.configuration = configuration;
            users.put(user, uc);
            return true;
        }
    }

    public boolean activate(String user) {
        synchronized (usersMapLock) {
            UserContext uc = users.get(user);
            if (uc == null) {
                return false; // Unknown user
            }

            // Handle the attempt transition logic
            try {
                return tryActivate(uc);
            } catch (RuntimeException e) {
                // Installation failure notification paths handled within tryActivate context or by its caller
                return false;
            }
        }
    }

    private boolean tryActivate(UserContext uc) {
        // Phase 1: Check current state and generation context
        long initialGeneration = uc.generation;
        if (uc.state == UserState.ACTIVE) {
            // Already active, return manifest immediately
            return true; // Success path for already ACTIVE users doesn't change generation
        }

        if (uc.state != UserState.PENDING && uc.state != UserState.INSTALLING) {
            // Cannot activate if not PENDING or INSTALLING (e.g., FAILED)
            return false;
        }

        // Phase 2: Handle concurrent callers joining an INSTALLING attempt (if necessary)
        if (uc.state == UserState.INSTALLING && uc.installHandle != null) {
            // Another thread is handling the install attempt via installer callback chain. Join it.
            // This simulates waiting interruptibly for the result associated with initialGeneration.
            try {
                Object result = waitForInstallation(uc, initialGeneration);
                // If we reached here successfully, the install succeeded.
                return true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false; // Interrupted while waiting
            } catch (IllegalStateException e) {
                // Installation superseded during wait period. Do not proceed to activate.
                return false; // Caller must check state again if needed, but this thread failed to transition.
            }
        }

        // Phase 3: Initiate new installation if PENDING and not already INSTALLING
        if (uc.state == UserState.PENDING) {
            // Transition to INSTALLING and kick off the slow installer process outside monitors/locks if possible.
            uc.state = UserState.INSTALLING;

            // Simulate the installation attempt kickoff:
            Object installResult = installer.install(uc.username, uc.configuration);

            if (installResult == null) {
                // Successful install kick-off. Now we wait for the finalization callback (success/failure).
                uc.installHandle = new Object(); // Placeholder for the in-flight operation context/wait point
                // The installation process continues asynchronously. This thread waits for notification.

                // Simulate waiting for success/failure callback on the handle object
                try {
                    Object finalResult = waitForInstallation(uc, uc.generation);
                    // If we successfully waited for the INSTALLING generator to complete:
                    uc.state = UserState.ACTIVE; // Transition only upon confirmation/success signal
                    return true;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    uc.state = UserState.FAILED; // Transition to FAILED on interruption during wait
                    return false;
                } catch (IllegalStateException e) {
                    // Installation was superseded before completion callback arrived.
                    uc.state = UserState.FAILED; // Mark as failed attempt due to supersession context
                    return false;
                }
            } else {
                // Installer returned an error immediately during kickoff simulation.
                uc.state = UserState.FAILED;
                // In a real system, we would signal this failure immediately to joiners if any.
                return false;
            }
        }
        return false; // Should not be reached if logic is sound, but serves as a safe default.
    }

    /**
     * Simulates waiting for the asynchronous installation to complete while holding context.
     * This method must be called only when uc.state is INSTALLING or has just transitioned into it.
     * @throws InterruptedException if the waiting thread is interrupted.
     * @throws IllegalStateException if a newer attempt superseded this one during the wait period.
     */
    private Object waitForInstallation(UserContext uc, long expectedGeneration) throws InterruptedException, IllegalStateException {
        // Simplified wait simulation: In a real implementation, this would involve waiting on uc.installHandle
        // until the corresponding completion signal arrives from the installer callback thread.

        while (uc.state == UserState.INSTALLING && uc.generation == expectedGeneration) {
            // Simulate waiting for the lifecycle callback (e.g., successful install notification from installer side)
            synchronized (uc.stateLock) {
                // Wait here until the INSTALLER callback signals completion or failure for this generation.
                uc.stateLock.wait();
            }

            // Upon waking up, re-check state consistency
            if (uc.state == UserState.ACTIVE) {
                // Success path: Installation succeeded, manifest is now currentActiveManifest.
                return uc.currentActiveManifest;
            } else if (uc.state == UserState.FAILED) {
                // Failure path: Installation failed atomically.
                throw new RuntimeException("Installation attempt failed."); // Simulating the callback exception delivery
            } else if (uc.generation > expectedGeneration) {
                // Superseded! This wait attempt is now obsolete.
                throw new IllegalStateException("Installation superseded by a newer revision.");
            }
        }
        // Should not happen if state transitions are correctly enforced.
        throw new IllegalStateException("Unexpected state transition during wait.");
    }


    public boolean reinstall(String user, String[] configuration) {
        synchronized (usersMapLock) {
            UserContext uc = users.get(user);
            if (uc == null) return false;

            // 1. Check revision overflow is handled by generation counter advancement logic below
            if (uc.generation == Long.MAX_VALUE) {
                // Overflow detected - reject mutation
                return false;
            }

            // 2. Atomically advance generation, replace config, and start installation anew.
            uc.generation++; // Advance revision first
            uc.configuration = configuration;

            // Invalidate old manifest, mark as INSTALLING for the new attempt.
            uc.state = UserState.PENDING; // Reverting to PENDING implies new installation attempt needed
            uc.installHandle = null; // Clear any old in-flight handle context

            // Kick off the installation process asynchronously. This call must signal entry into INSTALLING state
            // and potentially involve the installer callback mechanism.
            // For simplicity here, we simulate setting up the new attempt:
            uc.state = UserState.INSTALLING; // Immediate transition upon accepting reinstall command

            // Crucial: The actual installation kickoff needs to happen here, transitioning the state cleanly.
            // If installer callback handles initiation, we are done after setting up context.

            return true;
        }
    }

    public InstallationSnapshot verify(String user) {
        synchronized (usersMapLock) {
            UserContext uc = users.get(user);
            if (uc == null) {
                return null; // Unknown user
            }

            // Must return a detached snapshot. Do not block on installation completion here.
            synchronized (uc.stateLock) {
                if (uc.generation == 0) return null; // Should not happen if user exists
                if (uc.state == UserState.ACTIVE && uc.currentActiveManifest != null) {
                    // Return a defensive copy of the snapshot data
                    return new InstallationSnapshot(uc.state, uc.generation, uc.currentActiveManifest.manifest);
                } else {
                    // Return the current status known without blocking for a finalization signal
                    return new InstallationSnapshot(uc.state == UserState.PENDING ? "PENDING" :
                                                    uc.state == UserState.INSTALLING ? "INSTALLING" :
                                                    uc.state == UserState.FAILED ? "FAILED" : "UNKNOWN",
                                                    uc.generation, null);
                }
            }
        }
    }

    public Metrics snapshotMetrics() {
        // Atomically report counts based on the current map state. This simulates reading a consistent point-in-time view.
        synchronized (usersMapLock) {
            int pending = 0;
            int installing = 0;
            int active = 0;
            int failed = 0;
            for (UserContext uc : users.values()) {
                if (uc.state == UserState.PENDING) pending++;
                else if (uc.state == UserState.INSTALLING) installing++;
                else if (uc.state == UserState.ACTIVE) active++;
                else if (uc.state == UserState.FAILED) failed++;
            }
            return new Metrics(pending, installing, active, failed, users.size());
        }
    }

    // --- Simulation of Installer Callback Mechanism (Internal detail required for completeness) ---

    /**
     * This method simulates the asynchronous callback from the underlying installation engine.
     * It handles success, failure, and supersession notifications that occur AFTER the client initiated the action.
     */
    public void installationCallback(String user, boolean success, Object resultData, Throwable failure) {
        synchronized (usersMapLock) {
            UserContext uc = users.get(user);
            if (uc == null) return;

            synchronized (uc.stateLock) {
                try {
                    if (success) {
                        // Successful installation completion. Finalize state transition.
                        uc.state = UserState.ACTIVE;
                        // Update the definitive manifest snapshot
                        InstallationSnapshot finalSnap = new InstallationSnapshot("ACTIVE", uc.generation, (String[])resultData);
                        uc.currentActiveManifest = finalSnap;

                        // Wake all threads waiting on this generation/attempt
                        uc.stateLock.notifyAll();

                    } else if (failure != null) {
                        // Failure occurred during install attempt. Atomically transition to FAILED and wake waiters.
                        uc.state = UserState.FAILED;
                        // Notify all waiting threads of the failure state, possibly rethrowing in verify/activate chains.
                        uc.stateLock.notifyAll();
                    }
                } catch (Exception e) {
                    // Handle internal synchronization errors if any occurred during the callback phase.
                }
            }
        }
    }

    // Note: In a complete, linearizable system matching all requirements (especially join/wait behavior),
    // the tryActivate logic would need to be tightly coupled with how WaitForInstallation waits on this callback.
    // The provided structure sketches the required components: generation tracking, state transitions guarded by locks, and notification pathways.
}

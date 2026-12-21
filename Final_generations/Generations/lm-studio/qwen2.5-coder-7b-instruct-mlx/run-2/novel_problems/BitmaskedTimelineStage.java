@BitmaskedTimelineStage.ThreadSafe
public class BitmaskedTimelineStage {
    @interface ThreadSafe {}

    private static final int INITIAL = 2;
    private static final int SUCCESS = 4;
    private static final int WARNING = 8;
    private static final int FAILURE = 16;
    private static final int SKIPPED = 32;
    private static final int LOGGED = 64;

    private volatile int mask = INITIAL;
    private String message = "";
    private String label = "INITIAL";
    private long revision = 0;
    private Event[] pendingEvents = new Event[16];
    private int pendingIndex = 0;
    private int pendingCount = 0;
    private boolean dispatchActive = false;

    public void report(Event event) {
        synchronized (this) {
            if (++revision < 0) {
                throw new IllegalStateException("Revision overflow");
            }
            snapshot();
        }

        Event[] oldPendingEvents = pendingEvents;
        if (pendingCount + 1 > oldPendingEvents.length) {
            Event[] newPendingEvents = new Event[oldPendingEvents.length * 2];
            System.arraycopy(oldPendingEvents, 0, newPendingEvents, 0, oldPendingCount);
            pendingEvents = newPendingEvents;
        }

        Event newEvent = new Event(mask, message, label, revision);
        pendingEvents[pendingIndex] = newEvent;
        pendingCount++;
        pendingIndex = (pendingIndex + 1) % oldPendingEvents.length;

        synchronized (this) {
            if (dispatchActive) {
                notifyAll();
            }
        }
    }

    public void success(String message) {
        if (message == null) {
            throw new IllegalArgumentException("Message cannot be null");
        }
        updateMask(SUCCESS, message, "SUCCESS");
    }

    public void warning(String message) {
        if (message == null) {
            throw new IllegalArgumentException("Message cannot be null");
        }
        updateMask(WARNING, message, "WARNING");
    }

    public void failure(String message) {
        if (message == null) {
            throw new IllegalArgumentException("Message cannot be null");
        }
        updateMask(FAILURE, message, "FAILURE");
    }

    public void skip(String message) {
        if (message == null) {
            throw new IllegalArgumentException("Message cannot be null");
        }
        updateMask(SKIPPED, message, "SKIPPED");
    }

    public void log() {
        updateMask(LOGGED, null, "LOGGED");
    }

    public boolean dispatchNext() {
        Event event;
        synchronized (this) {
            if (dispatchActive || pendingCount == 0) {
                return false;
            }
            dispatchActive = true;
        }

        try {
            event = pendingEvents[0];
            System.arraycopy(pendingEvents, 1, pendingEvents, 0, --pendingCount);
        } finally {
            synchronized (this) {
                dispatchActive = false;
                notifyAll();
            }
        }

        try {
            event.report();
        } catch (RuntimeException e) {
            synchronized (this) {
                notifyAll();
            }
            throw e;
        }

        return true;
    }

    public void snapshot() {
        Event[] snapshotEvents = new Event[pendingCount];
        System.arraycopy(pendingEvents, 0, snapshotEvents, 0, pendingCount);
        Event reportEvent = new Event(mask, message, label, revision);
        reportEvent.report();
    }

    private void updateMask(int newOutcome, String newMessage, String newLabel) {
        synchronized (this) {
            mask &= ~(SUCCESS | WARNING | FAILURE | SKIPPED);
            message = newMessage;
            label = newLabel;

            if ((newOutcome & SUCCESS) != 0 && (mask & SUCCESS) == 0) {
                mask |= SUCCESS;
            } else if ((newOutcome & WARNING) != 0 && (mask & WARNING) == 0) {
                mask |= WARNING;
            } else if ((newOutcome & FAILURE) != 0 && (mask & FAILURE) == 0) {
                mask |= FAILURE;
            } else if ((newOutcome & SKIPPED) != 0 && (mask & SKIPPED) == 0) {
                mask |= SKIPPED;
            }

            if ((newOutcome & LOGGED) != 0 && (mask & LOGGED) == 0) {
                mask |= LOGGED;
                Event logEvent = new Event(mask, message, label, revision);
                pendingEvents[pendingIndex] = logEvent;
                pendingCount++;
                pendingIndex = (pendingIndex + 1) % pendingEvents.length;

                if (dispatchActive) {
                    notifyAll();
                }
            }

            ++revision;
        }
    }

    static class Event {
        private final int mask;
        private final String message;
        private final String label;
        private final long revision;

        public Event(int mask, String message, String label, long revision) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
        }

        public void report() {
            // Implement the report logic here
        }
    }
}

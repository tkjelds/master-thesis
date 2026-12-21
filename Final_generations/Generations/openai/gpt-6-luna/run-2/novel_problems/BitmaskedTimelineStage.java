@BitmaskedTimelineStage.ThreadSafe
public class BitmaskedTimelineStage {
    @interface ThreadSafe {}

    public static final int INITIAL = 2;
    public static final int SUCCESS = 4;
    public static final int WARNING = 8;
    public static final int FAILURE = 16;
    public static final int SKIPPED = 32;
    public static final int LOGGED = 64;

    public interface Timeline {
        void report(Event event);
    }

    public static class Event {
        public int mask;
        public String message;
        public String label;
        public long revision;

        public Event(int mask, String message, String label, long revision) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
        }

        private Event copy() {
            return new Event(mask, message, label, revision);
        }

        public int getMask() {
            return mask;
        }

        public String getMessage() {
            return message;
        }

        public String getLabel() {
            return label;
        }

        public long getRevision() {
            return revision;
        }
    }

    public static class Snapshot {
        public int mask;
        public String message;
        public String label;
        public long revision;
        public Event[] pendingEvents;
        public boolean dispatchActive;

        private Snapshot(int mask, String message, String label, long revision,
                         Event[] pendingEvents, boolean dispatchActive) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
            this.pendingEvents = pendingEvents;
            this.dispatchActive = dispatchActive;
        }

        public int getMask() {
            return mask;
        }

        public String getMessage() {
            return message;
        }

        public String getLabel() {
            return label;
        }

        public long getRevision() {
            return revision;
        }

        public Event[] getPendingEvents() {
            Event[] copy = new Event[pendingEvents.length];
            for (int i = 0; i < pendingEvents.length; i++) {
                copy[i] = pendingEvents[i].copy();
            }
            return copy;
        }

        public boolean isDispatchActive() {
            return dispatchActive;
        }
    }

    private final Object stateMonitor = new Object();
    private final Timeline timeline;

    private int mask = INITIAL;
    private String message = "";
    private String label = "INITIAL";
    private long revision = 0;

    private Event[] pending = new Event[8];
    private int queueHead = 0;
    private int queueSize = 0;
    private boolean dispatchActive = false;

    public BitmaskedTimelineStage(Timeline timeline) {
        if (timeline == null) {
            throw new NullPointerException("timeline");
        }
        this.timeline = timeline;
    }

    public void success(String message) {
        setOutcome(SUCCESS, "SUCCESS", message);
    }

    public void warning(String message) {
        setOutcome(WARNING, "WARNING", message);
    }

    public void failure(String message) {
        setOutcome(FAILURE, "FAILURE", message);
    }

    public void skip(String message) {
        setOutcome(SKIPPED, "SKIPPED", message);
    }

    private void setOutcome(int outcomeBit, String outcomeLabel, String newMessage) {
        if (newMessage == null) {
            throw new NullPointerException("message");
        }

        synchronized (stateMonitor) {
            ensureRevisionAvailable();
            mask = (mask & LOGGED) | outcomeBit;
            message = newMessage;
            label = outcomeLabel;
            revision++;
        }
    }

    public void log() {
        synchronized (stateMonitor) {
            ensureRevisionAvailable();
            ensureQueueCapacity();

            long nextRevision = revision + 1;
            int nextMask = mask | LOGGED;
            Event event = new Event(nextMask, message, label, nextRevision);

            int tail = (queueHead + queueSize) % pending.length;
            pending[tail] = event;
            queueSize++;

            mask = nextMask;
            revision = nextRevision;
        }
    }

    public boolean dispatchNext() {
        Event claimed;

        synchronized (stateMonitor) {
            if (dispatchActive || queueSize == 0) {
                return false;
            }

            claimed = pending[queueHead];
            pending[queueHead] = null;
            queueHead = (queueHead + 1) % pending.length;
            queueSize--;
            dispatchActive = true;
        }

        try {
            timeline.report(claimed);
            return true;
        } finally {
            synchronized (stateMonitor) {
                dispatchActive = false;
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (stateMonitor) {
            Event[] events = new Event[queueSize];
            for (int i = 0; i < queueSize; i++) {
                int index = (queueHead + i) % pending.length;
                events[i] = pending[index].copy();
            }
            return new Snapshot(mask, message, label, revision, events, dispatchActive);
        }
    }

    private void ensureRevisionAvailable() {
        if (revision == Long.MAX_VALUE) {
            throw new IllegalStateException("revision overflow");
        }
    }

    private void ensureQueueCapacity() {
        if (queueSize < pending.length) {
            return;
        }

        int newCapacity = pending.length * 2;
        if (newCapacity < pending.length) {
            newCapacity = Integer.MAX_VALUE;
        }

        Event[] expanded = new Event[newCapacity];
        for (int i = 0; i < queueSize; i++) {
            expanded[i] = pending[(queueHead + i) % pending.length];
        }
        pending = expanded;
        queueHead = 0;
    }
}

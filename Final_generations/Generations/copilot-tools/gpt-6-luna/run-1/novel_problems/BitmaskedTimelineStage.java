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
    }

    public static class Snapshot {
        public int mask;
        public String message;
        public String label;
        public long revision;
        public Event[] pendingEvents;
        public boolean dispatchActive;

        private Snapshot(
                int mask,
                String message,
                String label,
                long revision,
                Event[] pendingEvents,
                boolean dispatchActive) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
            this.pendingEvents = pendingEvents;
            this.dispatchActive = dispatchActive;
        }
    }

    private static final class EventData {
        private final int mask;
        private final String message;
        private final String label;
        private final long revision;

        private EventData(int mask, String message, String label, long revision) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
        }

        private Event copy() {
            return new Event(mask, message, label, revision);
        }
    }

    private static final class QueueNode {
        private final EventData event;
        private QueueNode next;

        private QueueNode(EventData event) {
            this.event = event;
        }
    }

    private final Object stateMonitor = new Object();
    private final Timeline timeline;

    private int mask = INITIAL;
    private String message = "";
    private String label = "INITIAL";
    private long revision;
    private QueueNode queueHead;
    private QueueNode queueTail;
    private boolean dispatchActive;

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

    private void setOutcome(int outcome, String outcomeLabel, String newMessage) {
        if (newMessage == null) {
            throw new NullPointerException("message");
        }

        synchronized (stateMonitor) {
            ensureRevisionAvailable();
            int newMask = outcome | (mask & LOGGED);
            long newRevision = revision + 1;

            mask = newMask;
            message = newMessage;
            label = outcomeLabel;
            revision = newRevision;
        }
    }

    public void log() {
        synchronized (stateMonitor) {
            ensureRevisionAvailable();
            int newMask = mask | LOGGED;
            long newRevision = revision + 1;
            EventData event = new EventData(newMask, message, label, newRevision);
            QueueNode node = new QueueNode(event);

            mask = newMask;
            revision = newRevision;
            if (queueTail == null) {
                queueHead = node;
            } else {
                queueTail.next = node;
            }
            queueTail = node;
        }
    }

    public boolean dispatchNext() {
        final Event event;

        synchronized (stateMonitor) {
            if (dispatchActive || queueHead == null) {
                return false;
            }

            event = queueHead.event.copy();
            queueHead = queueHead.next;
            if (queueHead == null) {
                queueTail = null;
            }
            dispatchActive = true;
        }

        try {
            timeline.report(event);
            return true;
        } finally {
            synchronized (stateMonitor) {
                dispatchActive = false;
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (stateMonitor) {
            int count = 0;
            for (QueueNode node = queueHead; node != null; node = node.next) {
                count++;
            }

            Event[] pendingEvents = new Event[count];
            QueueNode node = queueHead;
            for (int i = 0; i < count; i++) {
                pendingEvents[i] = node.event.copy();
                node = node.next;
            }

            return new Snapshot(mask, message, label, revision, pendingEvents, dispatchActive);
        }
    }

    private void ensureRevisionAvailable() {
        if (revision == Long.MAX_VALUE) {
            throw new ArithmeticException("revision overflow");
        }
    }
}

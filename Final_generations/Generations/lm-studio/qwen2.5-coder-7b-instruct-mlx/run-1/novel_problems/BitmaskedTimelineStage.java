@BitmaskedTimelineStage.ThreadSafe
class BitmaskedTimelineStage implements Timeline {
    @interface ThreadSafe {}

    private static final int INITIAL = 2;
    private static final int SUCCESS = 4;
    private static final int WARNING = 8;
    private static final int FAILURE = 16;
    private static final int SKIPPED = 32;
    private static final int LOGGED = 64;

    private volatile int state = INITIAL;
    private String message = "";
    private String label = "INITIAL";
    private int revision = 0;
    private final Event[] queue = new Event[1024];
    private int head = 0;
    private int tail = 0;

    public synchronized boolean dispatchNext() {
        if (head == tail || state != INITIAL) {
            return false;
        }
        Event event = queue[head++];
        if (head == tail) {
            head = 0;
            tail = 0;
        }
        report(event);
        return true;
    }

    public synchronized void log() {
        if (message == null) {
            throw new IllegalArgumentException("Message cannot be null");
        }
        state |= LOGGED;
        queue[tail++] = new Event(state, message, label, revision++);
        if (tail == queue.length) {
            tail = 0;
        }
    }

    public synchronized void report(Event event) {
        if (event == null) {
            throw new IllegalArgumentException("Event cannot be null");
        }
        state = event.mask;
        message = event.message;
        label = event.label;
        revision++;
    }

    public synchronized TimelineSnapshot snapshot() {
        return new TimelineSnapshot(state, message, label, revision, getQueueCopy(), dispatchNext());
    }

    private Event[] getQueueCopy() {
        Event[] copy = new Event[queue.length];
        System.arraycopy(queue, head, copy, 0, tail - head);
        return copy;
    }

    @Override
    public void report(Event event) {
        dispatchNext();
    }

    static class TimelineSnapshot {
        private final int mask;
        private final String message;
        private final String label;
        private final int revision;
        private final Event[] pendingEvents;
        private final boolean dispatchActive;

        TimelineSnapshot(int mask, String message, String label, int revision, Event[] pendingEvents, boolean dispatchActive) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
            this.pendingEvents = pendingEvents.clone();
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

        public int getRevision() {
            return revision;
        }

        public Event[] getPendingEvents() {
            return pendingEvents.clone();
        }

        public boolean isDispatchActive() {
            return dispatchActive;
        }
    }

    static class Event {
        private final int mask;
        private final String message;
        private final String label;
        private final int revision;

        Event(int mask, String message, String label, int revision) {
            this.mask = mask;
            this.message = message;
            this.label = label;
            this.revision = revision;
        }
    }

    interface Timeline {
        void report(Event event);
        void success(String message);
        void warning(String message);
        void failure(String message);
        void skip(String message);
        void log();
        boolean dispatchNext();
        TimelineSnapshot snapshot();
    }
}

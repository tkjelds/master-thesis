@PersistedScheduleContext.ThreadSafe
public final class PersistedScheduleContext {
    @interface ThreadSafe {}

    public interface ScheduleSink {
        void persist(ScheduleSnapshot snapshot);
    }

    public static final class Reservation {
        public final long id;
        public final long start;
        public final long end;

        private Reservation(long id, long start, long end) {
            this.id = id;
            this.start = start;
            this.end = end;
        }
    }

    public static final class ScheduleSnapshot {
        public final long revision;
        public final long committedRevision;
        public final long durableRevision;
        public final Reservation[] reservations;
        public final boolean flushing;
        public final RuntimeException failure;

        private ScheduleSnapshot(
                long revision,
                long committedRevision,
                long durableRevision,
                Reservation[] reservations,
                boolean flushing,
                RuntimeException failure) {
            this.revision = revision;
            this.committedRevision = committedRevision;
            this.durableRevision = durableRevision;
            this.reservations = reservations;
            this.flushing = flushing;
            this.failure = failure;
        }
    }

    private final Object lock = new Object();
    private final ScheduleSink sink;

    private long[] ids = new long[0];
    private long[] starts = new long[0];
    private long[] ends = new long[0];
    private int size;

    private long nextId = 1;
    private boolean idsExhausted;
    private long committedRevision;
    private long durableRevision;
    private Thread flusherThread;
    private RuntimeException persistenceFailure;

    public PersistedScheduleContext(ScheduleSink sink) {
        if (sink == null) {
            throw new IllegalArgumentException("sink must not be null");
        }
        this.sink = sink;
    }

    public long reserve(long start, long end) {
        synchronized (lock) {
            throwIfPersistenceFailed();
            if (start >= end) {
                throw new IllegalArgumentException("start must be less than end");
            }

            int insertionIndex = 0;
            while (insertionIndex < size && starts[insertionIndex] < start) {
                insertionIndex++;
            }

            if (insertionIndex > 0 && ends[insertionIndex - 1] > start) {
                return -1;
            }
            if (insertionIndex < size && starts[insertionIndex] < end) {
                return -1;
            }

            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("Committed revision exhausted");
            }
            if (idsExhausted) {
                throw new IllegalStateException("Reservation ID space exhausted");
            }

            ensureCapacity(size + 1);

            long id = nextId;
            for (int i = size; i > insertionIndex; i--) {
                ids[i] = ids[i - 1];
                starts[i] = starts[i - 1];
                ends[i] = ends[i - 1];
            }
            ids[insertionIndex] = id;
            starts[insertionIndex] = start;
            ends[insertionIndex] = end;
            size++;
            committedRevision++;

            if (id == Long.MAX_VALUE) {
                idsExhausted = true;
            } else {
                nextId = id + 1;
            }
            return id;
        }
    }

    public boolean cancel(long reservationId) {
        synchronized (lock) {
            throwIfPersistenceFailed();

            int index = 0;
            while (index < size && ids[index] != reservationId) {
                index++;
            }
            if (index == size) {
                return false;
            }
            if (committedRevision == Long.MAX_VALUE) {
                throw new IllegalStateException("Committed revision exhausted");
            }

            for (int i = index; i < size - 1; i++) {
                ids[i] = ids[i + 1];
                starts[i] = starts[i + 1];
                ends[i] = ends[i + 1];
            }
            size--;
            committedRevision++;
            return true;
        }
    }

    public void flush() throws InterruptedException {
        Thread currentThread = Thread.currentThread();
        long targetRevision;

        synchronized (lock) {
            if (flusherThread == currentThread) {
                throw new IllegalStateException("The flusher cannot recursively flush");
            }

            targetRevision = committedRevision;
            while (true) {
                if (durableRevision >= targetRevision) {
                    return;
                }
                if (persistenceFailure != null) {
                    throw persistenceFailure;
                }
                if (flusherThread == null) {
                    flusherThread = currentThread;
                    break;
                }
                lock.wait();
            }
        }

        try {
            while (true) {
                ScheduleSnapshot pendingSnapshot;
                synchronized (lock) {
                    if (durableRevision >= targetRevision) {
                        return;
                    }
                    if (persistenceFailure != null) {
                        throw persistenceFailure;
                    }
                    pendingSnapshot = createSnapshot();
                }

                try {
                    sink.persist(pendingSnapshot);
                } catch (RuntimeException failure) {
                    synchronized (lock) {
                        if (persistenceFailure == null) {
                            persistenceFailure = failure;
                        }
                        lock.notifyAll();
                    }
                    throw failure;
                }

                synchronized (lock) {
                    if (pendingSnapshot.revision > durableRevision) {
                        durableRevision = pendingSnapshot.revision;
                    }
                    lock.notifyAll();
                    if (durableRevision >= targetRevision) {
                        return;
                    }
                }
            }
        } finally {
            synchronized (lock) {
                if (flusherThread == currentThread) {
                    flusherThread = null;
                }
                lock.notifyAll();
            }
        }
    }

    public ScheduleSnapshot snapshot() {
        synchronized (lock) {
            return createSnapshot();
        }
    }

    private void throwIfPersistenceFailed() {
        if (persistenceFailure != null) {
            throw new IllegalStateException("Persistence has failed", persistenceFailure);
        }
    }

    private void ensureCapacity(int required) {
        if (required <= ids.length) {
            return;
        }
        if (size == Integer.MAX_VALUE) {
            throw new IllegalStateException("Reservation capacity exhausted");
        }

        int newCapacity;
        if (ids.length == 0) {
            newCapacity = 8;
        } else if (ids.length > Integer.MAX_VALUE / 2) {
            newCapacity = Integer.MAX_VALUE;
        } else {
            newCapacity = ids.length * 2;
        }
        if (newCapacity < required) {
            newCapacity = required;
        }

        long[] newIds = new long[newCapacity];
        long[] newStarts = new long[newCapacity];
        long[] newEnds = new long[newCapacity];
        System.arraycopy(ids, 0, newIds, 0, size);
        System.arraycopy(starts, 0, newStarts, 0, size);
        System.arraycopy(ends, 0, newEnds, 0, size);
        ids = newIds;
        starts = newStarts;
        ends = newEnds;
    }

    private ScheduleSnapshot createSnapshot() {
        Reservation[] copy = new Reservation[size];
        for (int i = 0; i < size; i++) {
            copy[i] = new Reservation(ids[i], starts[i], ends[i]);
        }
        return new ScheduleSnapshot(
                committedRevision,
                committedRevision,
                durableRevision,
                copy,
                flusherThread != null,
                persistenceFailure);
    }
}

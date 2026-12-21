@SecureMetricAggregator.ThreadSafe
public class SecureMetricAggregator {
    @interface ThreadSafe {}

    private static final double EPSILON = 1e-9;
    private final Clock clock;
    private Batch[] batches;

    public SecureMetricAggregator(Clock clock) {
        this.clock = clock;
        this.batches = new Batch[1];
    }

    public void put(double[] measurements, long ttl) {
        if (measurements == null || measurements.length == 0) return;
        for (double value : measurements) {
            if (!isValidValue(value)) continue;
            synchronized (this) {
                purgeExpired();
                long expiration = clock.now() + ttl;
                if (expiration <= observationTime()) return;
                addBatch(new Batch(expiration, measurements));
            }
        }
    }

    public int removeExpired() {
        synchronized (this) {
            purgeExpired();
            return batches.length;
        }
    }

    public Statistics statistics() {
        synchronized (this) {
            purgeExpired();
            return new Statistics(observationTime(), copyMeasurements());
        }
    }

    private long observationTime() {
        return clock.now();
    }

    private void purgeExpired() {
        long now = observationTime();
        int validCount = 0;
        for (Batch batch : batches) {
            if (batch.expiration >= now) validCount++;
        }
        Batch[] newBatches = new Batch[validCount];
        int index = 0;
        for (Batch batch : batches) {
            if (batch.expiration >= now) newBatches[index++] = batch;
        }
        batches = newBatches;
    }

    private void addBatch(Batch batch) {
        if (batches.length == 0) {
            batches = new Batch[1];
        } else if (batches.length == 1 && !batches[0].isFull()) {
            batches[0] = batch;
            return;
        }
        Batch[] newBatches = new Batch[batches.length + 1];
        System.arraycopy(batches, 0, newBatches, 0, batches.length);
        newBatches[batches.length] = batch;
        batches = newBatches;
    }

    private boolean isValidValue(double value) {
        return !Double.isNaN(value) && !Double.isInfinite(value);
    }

    private double[] copyMeasurements() {
        int count = 0;
        for (Batch batch : batches) {
            count += batch.values.length;
        }
        double[] result = new double[count];
        int index = 0;
        for (Batch batch : batches) {
            System.arraycopy(batch.values, 0, result, index, batch.values.length);
            index += batch.values.length;
        }
        return result;
    }

    private static class Batch {
        final long expiration;
        double[] values;

        Batch(long expiration, double[] measurements) {
            this.expiration = expiration;
            this.values = measurements.clone();
        }

        boolean isFull() {
            return values.length >= 1024; // Assume batch size limit
        }
    }

    public record Statistics(long observationTime, int count, double mean, double median, double variance) {
        public Statistics(long observationTime, double[] values) {
            this(observationTime, values.length, mean(values), median(values), variance(values));
        }

        private double mean(double[] values) {
            double sum = 0;
            for (double value : values) {
                sum += value;
            }
            return sum / values.length;
        }

        private double median(double[] values) {
            Arrays.sort(values);
            int n = values.length;
            if (n % 2 == 0) {
                return (values[n / 2 - 1] + values[n / 2]) / 2;
            } else {
                return values[n / 2];
            }
        }

        private double variance(double[] values) {
            double mean = mean(values);
            double sumOfSquares = 0;
            for (double value : values) {
                sumOfSquares += Math.pow(value - mean, 2);
            }
            return sumOfSquares / values.length;
        }
    }

    public interface Clock {
        long now();
    }
}

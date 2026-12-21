@SecureMetricAggregator.ThreadSafe
public class SecureMetricAggregator {
    @interface ThreadSafe {}

    private static class Batch {
        final double[] measurements;
        final long expiration;

        Batch(double[] measurements, long expiration) {
            this.measurements = measurements;
            this.expiration = expiration;
        }
    }

    private final Clock clock;
    private final Batch[] batches;

    public SecureMetricAggregator(Clock clock, int capacity) {
        this.clock = clock;
        this.batches = new Batch[capacity];
    }

    public synchronized void put(double[] measurements, long ttl) {
        if (measurements == null || measurements.length == 0 || ttl <= 0) {
            throw new IllegalArgumentException("Invalid input");
        }
        for (double measurement : measurements) {
            if (Double.isNaN(measurement) || Double.isInfinite(measurement)) {
                throw new IllegalArgumentException("Invalid measurement");
            }
        }
        long now = clock.now();
        long expiration = now + ttl;
        if (expiration < 0) {
            throw new IllegalStateException("Timestamp overflow");
        }
        Batch newBatch = new Batch(measurements.clone(), expiration);
        for (int i = 0; i < batches.length; i++) {
            if (batches[i] == null) {
                batches[i] = newBatch;
                return;
            }
        }
        // Handle full capacity case (not implemented for brevity)
    }

    public synchronized int removeExpired() {
        long now = clock.now();
        int removedCount = 0;
        for (int i = 0; i < batches.length; ) {
            if (batches[i] != null && batches[i].expiration <= now) {
                removedCount += batches[i].measurements.length;
                batches[i] = null;
                i++;
            } else {
                i++;
            }
        }
        return removedCount;
    }

    public synchronized Statistics statistics() {
        long now = clock.now();
        removeExpired();
        double sum = 0;
        int count = 0;
        for (Batch batch : batches) {
            if (batch != null) {
                for (double measurement : batch.measurements) {
                    sum += measurement;
                    count++;
                }
            }
        }
        double mean = count > 0 ? sum / count : Double.NaN;
        double median = calculateMedian(count, batch -> batch.measurements);
        double variance = count > 0 ? calculateVariance(sum, count, mean) : Double.NaN;
        return new Statistics(now, count, mean, median, variance);
    }

    private double calculateMedian(int count, java.util.function.Function<Batch, double[]> batchFunc) {
        if (count == 0) {
            return Double.NaN;
        }
        double[] values = new double[count];
        int index = 0;
        for (Batch batch : batches) {
            if (batch != null) {
                System.arraycopy(batchFunc.apply(batch), 0, values, index, batch.measurements.length);
                index += batch.measurements.length;
            }
        }
        java.util.Arrays.sort(values);
        if (count % 2 == 0) {
            return (values[count / 2 - 1] + values[count / 2]) / 2;
        } else {
            return values[count / 2];
        }
    }

    private double calculateVariance(double sum, int count, double mean) {
        double sumOfSquares = 0;
        for (Batch batch : batches) {
            if (batch != null) {
                for (double measurement : batch.measurements) {
                    sumOfSquares += Math.pow(measurement - mean, 2);
                }
            }
        }
        return count > 0 ? sumOfSquares / count : Double.NaN;
    }

    public static record Statistics(long observationTime, int count, double mean, double median, double variance) {}
}

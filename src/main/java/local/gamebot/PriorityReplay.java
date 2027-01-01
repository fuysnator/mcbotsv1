package local.gamebot;

import java.util.ArrayList;
import java.util.Random;

/** Proportional replay with a sum tree and normalized importance weights. */
final class PriorityReplay<T> {
    record Sample<T>(T value, int slot, double weight) {}
    private final int capacity, leaves;
    private final ArrayList<T> entries;
    private final double[] sum, min;
    private int size, cursor;
    private double maxPriority = 1;

    PriorityReplay(int capacity) {
        this.capacity = capacity;
        int n = 1; while (n < capacity) n *= 2;
        leaves = n; sum = new double[n * 2]; min = new double[n * 2];
        java.util.Arrays.fill(min, Double.POSITIVE_INFINITY);
        entries = new ArrayList<>(java.util.Collections.nCopies(capacity, null));
    }
    int size() { return size; }
    void add(T value, double error) {
        entries.set(cursor, value);
        set(cursor, Math.max(maxPriority, priority(error)));
        cursor = (cursor + 1) % capacity; if (size < capacity) size++;
    }
    private double priority(double error) { return Math.pow(Math.min(100, Math.abs(error)) + 0.01, 0.6); }
    void update(int slot, double error) { set(slot, priority(error)); }
    private void set(int slot, double p) {
        maxPriority = Math.max(maxPriority, p);
        int i = leaves + slot; sum[i] = min[i] = p;
        while ((i /= 2) > 0) {
            sum[i] = sum[i * 2] + sum[i * 2 + 1]; min[i] = Math.min(min[i * 2], min[i * 2 + 1]);
        }
    }
    Sample<T> sample(Random random) {
        if (size == 0) throw new IllegalStateException("Empty replay");
        double target = random.nextDouble() * sum[1]; int i = 1;
        while (i < leaves) {
            if (target < sum[i * 2]) i *= 2;
            else { target -= sum[i * 2]; i = i * 2 + 1; }
        }
        int slot = i - leaves;
        return new Sample<>(entries.get(slot), slot, Math.pow(min[1] / sum[i], 0.4));
    }
}

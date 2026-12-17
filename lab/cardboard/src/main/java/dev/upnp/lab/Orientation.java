package dev.upnp.lab;

import java.util.ArrayDeque;

final class Orientation {
    private static final long STABLE_MS = 2000;
    private static final double STABLE_TRACE = 1 + 2 * Math.cos(Math.toRadians(5));
    private record Axis(double x, double y, double z) {
        Axis unit() {
            double length = Math.sqrt(x * x + y * y + z * z);
            return new Axis(x / length, y / length, z / length);
        }

        Axis cross(Axis other) {
            return new Axis(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x);
        }

        double dotBack(float[] matrix) {
            return x * matrix[2] + y * matrix[5] + z * matrix[8];
        }
    }

    private record Reading(long ms, float[] matrix) {}

    private final double cos, sin;
    private final ArrayDeque<Reading> window = new ArrayDeque<>();
    private Axis right, up, back;

    double x, y;

    Orientation(int rotation) {
        double angle = rotation * Math.PI / 2;
        cos = Math.cos(angle);
        sin = Math.sin(angle);
    }

    boolean project(long ms, float[] matrix, boolean locked) {
        if (locked) window.clear();
        else updateCenter(ms, matrix);
        if (back == null) return false;
        double z = back.dotBack(matrix);
        x = Math.toDegrees(Math.atan2(-right.dotBack(matrix), z));
        y = Math.toDegrees(Math.atan2(-up.dotBack(matrix), z));
        return true;
    }

    private void updateCenter(long ms, float[] matrix) {
        long discardThrough = -1;
        for (Reading previous : window) {
            double trace = 0;
            for (int i = 0; i < 9; i++) trace += previous.matrix[i] * matrix[i];
            if (trace < STABLE_TRACE) discardThrough = previous.ms;
        }
        window.addLast(new Reading(ms, matrix.clone()));
        while (window.getFirst().ms <= discardThrough) window.removeFirst();
        if (ms - window.getFirst().ms < STABLE_MS) return;

        double[] sum = new double[9];
        for (Reading reading : window) {
            for (int i = 0; i < 9; i++) sum[i] += reading.matrix[i];
        }
        window.clear();
        back = new Axis(sum[2], sum[5], sum[8]).unit();
        Axis meanRight = new Axis(cos * sum[0] - sin * sum[1], cos * sum[3] - sin * sum[4],
                cos * sum[6] - sin * sum[7]);
        up = back.cross(meanRight).unit();
        right = up.cross(back);
    }
}

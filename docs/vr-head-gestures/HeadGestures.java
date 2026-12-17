package dev.upnp.lab;

import java.util.ArrayDeque;

final class HeadGestures {
    enum Gesture { UP, DOWN, LEFT, RIGHT, VERTICAL, HORIZONTAL }
    private enum Phase { CENTERING, READY, MOVING, WAIT_FOR_RETURN }

    private static final long STABLE_MS = 2000, MAX_GAP_MS = 120, REPEAT_MS = 450;
    private static final long MIN_STROKE_MS = 100, MAX_STROKE_MS = 700, MAX_OUTWARD_MS = 350;
    private static final double STABLE_TRACE = 1 + 2 * Math.cos(Math.toRadians(5));
    private static final double LEAVE = 12, RETURN = 8;
    private static final double SMALL_MIN = 20, SMALL_MAX = 40, LARGE_MIN = 50, LARGE_MAX = 75;
    private static final double AXIS_RATIO = 1.5;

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
    private Phase phase = Phase.CENTERING;
    private long previousMs = -1, peakMs;
    private double previousAngle, departureMs, returnMs, peak;
    private Gesture direction, first;

    HeadGestures(int displayRotation) {
        double angle = displayRotation * Math.PI / 2;
        cos = Math.cos(angle);
        sin = Math.sin(angle);
    }

    Gesture sample(long ms, float[] matrix) {
        long interval = ms - previousMs;
        if (previousMs < 0 || interval <= 0 || interval > MAX_GAP_MS) {
            phase = Phase.CENTERING;
            window.clear();
        }
        previousMs = ms;
        updateCenter(ms, matrix);
        if (phase == Phase.CENTERING) return null;

        double x = -right.dotBack(matrix);
        double y = -up.dotBack(matrix);
        double angle = Math.toDegrees(Math.atan2(Math.hypot(x, y), back.dotBack(matrix)));
        double from = previousAngle;
        previousAngle = angle;
        if (phase == Phase.READY) {
            if (angle < LEAVE) return null;
            departureMs = ms - interval * (angle - LEAVE) / (angle - from);
            if (departureMs - returnMs > REPEAT_MS) first = null;
            phase = Phase.MOVING;
            peak = 0;
            direction = null;
        }
        if (angle <= RETURN) {
            returnMs = ms - interval * (angle - RETURN) / (angle - from);
            Gesture stroke = phase == Phase.MOVING ? classify() : null;
            phase = Phase.READY;
            if (stroke != null && stroke == first) {
                first = null;
                return stroke;
            }
            first = stroke;
            return null;
        }
        if (phase == Phase.WAIT_FOR_RETURN) return null;
        if (ms - departureMs > MAX_STROKE_MS || angle > LARGE_MAX) {
            phase = Phase.WAIT_FOR_RETURN;
            return null;
        }
        if (angle >= SMALL_MIN) {
            Gesture current = direction(x, y);
            if (current == null || direction != null && current != direction) {
                phase = Phase.WAIT_FOR_RETURN;
                return null;
            }
            direction = current;
            if (angle > peak) {
                peak = angle;
                peakMs = ms;
            }
        }
        return null;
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
        phase = Phase.READY;
        first = null;
    }

    private static Gesture direction(double x, double y) {
        if (Math.abs(x) >= AXIS_RATIO * Math.abs(y)) return x > 0 ? Gesture.RIGHT : Gesture.LEFT;
        if (Math.abs(y) >= AXIS_RATIO * Math.abs(x)) return y > 0 ? Gesture.UP : Gesture.DOWN;
        return null;
    }

    private Gesture classify() {
        double duration = returnMs - departureMs;
        if (duration < MIN_STROKE_MS || duration > MAX_STROKE_MS || direction == null
                || peakMs - departureMs > MAX_OUTWARD_MS) return null;
        if (peak <= SMALL_MAX) return direction;
        if (peak < LARGE_MIN) return null;
        return direction == Gesture.UP || direction == Gesture.DOWN ? Gesture.VERTICAL : Gesture.HORIZONTAL;
    }
}

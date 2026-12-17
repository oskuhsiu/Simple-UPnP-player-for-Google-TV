package dev.upnp.lab;

import static dev.upnp.lab.HeadGestures.Gesture.*;

final class HeadGestures {
    enum Gesture { UP, DOWN, LEFT, RIGHT, VERTICAL, HORIZONTAL, HOLD_LEFT, HOLD_RIGHT, STOP }

    record Limits(double center, double leave, double valid, double pairMs) {
        Limits {
            if (!(0 < center && center < leave && leave <= valid && pairMs > 0)) throw new IllegalArgumentException();
        }
    }

    static final Limits STANDARD = new Limits(3, 5, 8, 450);
    static final Limits SMALL = new Limits(1.9, 2.8, 4, 450);
    static final int GAP_MS = 120;
    private enum Phase { READY, MOVING, HELD, WAIT }
    private final int rotation;
    private final Limits horizontal, vertical;
    private Orientation pose;
    private Phase phase = Phase.READY;
    private Gesture first, stroke;
    private Limits limits;
    private long previousMs = -1;
    private double lastX, lastY, departure, arrival, peak, validSince;

    HeadGestures(int rotation, Limits horizontal, Limits vertical) {
        this.rotation = rotation;
        this.horizontal = horizontal;
        this.vertical = vertical;
    }

    Gesture sample(long ms, float[] matrix) {
        long dt = ms - previousMs;
        if (previousMs < 0 || dt <= 0 || dt > GAP_MS) {
            first = null;
            phase = Phase.READY;
            pose = new Orientation(rotation);
        }
        previousMs = ms;
        if (phase == Phase.READY && first != null && ms - dt - arrival > limits.pairMs) first = null;
        boolean locked = phase == Phase.MOVING || phase == Phase.HELD || first != null;
        if (!pose.project(ms, matrix, locked)) return null;

        double x = Math.abs(pose.x), y = Math.abs(pose.y);
        double px = lastX, py = lastY;
        lastX = x;
        lastY = y;
        if (phase == Phase.READY) {
            if (x < horizontal.leave && y < vertical.leave) return null;
            boolean across = x >= y;
            Limits next = across ? horizontal : vertical;
            double now = across ? x : y, before = across ? px : py;
            if (now < next.leave) return null;
            departure = now > before ? ms - dt * (now - next.leave) / (now - before) : ms;
            if (first != null && departure - arrival > limits.pairMs) first = null;
            limits = next;
            phase = Phase.MOVING;
            peak = 0;
            validSince = -1;
            stroke = across ? (pose.x > 0 ? RIGHT : LEFT) : (pose.y > 0 ? UP : DOWN);
        }
        if (x <= horizontal.center && y <= vertical.center) {
            if (phase == Phase.HELD) {
                phase = Phase.READY;
                return STOP;
            }
            arrival = ms - dt * Math.min(fraction(x, px, horizontal.center), fraction(y, py, vertical.center));
            double duration = arrival - departure;
            boolean valid = phase == Phase.MOVING && peak >= limits.valid && duration >= 100 && duration <= 800;
            phase = Phase.READY;
            Gesture previous = first;
            first = valid && previous == null ? stroke : null;
            if (!valid || previous == null) return null;
            if (previous == stroke) return stroke;
            if (horizontal(previous) != horizontal(stroke)) return null;
            return horizontal(stroke) ? HORIZONTAL : VERTICAL;
        }
        if (phase == Phase.WAIT) return null;

        boolean across = horizontal(stroke);
        double along = across ? x : y, off = across ? y : x;
        boolean reversed = switch (stroke) {
            case RIGHT -> pose.x < 0;
            case LEFT -> pose.x > 0;
            case UP -> pose.y < 0;
            case DOWN -> pose.y > 0;
            default -> throw new IllegalStateException();
        };
        boolean diagonal = Math.tan(Math.toRadians(along)) < 1.5 * Math.tan(Math.toRadians(off));
        boolean holding = validSince >= 0 && along >= limits.valid;
        boolean expired = peak < limits.valid ? ms - departure > 400 : !holding && ms - departure > 800;
        if (Math.max(x, y) > 30 || Math.max(x, y) >= limits.valid && (reversed || diagonal)
                || phase == Phase.MOVING && expired) {
            boolean held = phase == Phase.HELD;
            first = null;
            phase = Phase.WAIT;
            return held ? STOP : null;
        }
        peak = Math.max(peak, along);
        if (first == stroke && across) {
            if (along < limits.valid) validSince = -1;
            else if (validSince < 0) validSince = ms;
            else if (ms - validSince >= 500) {
                phase = Phase.HELD;
                first = null;
                return stroke == LEFT ? HOLD_LEFT : HOLD_RIGHT;
            }
        }
        return null;
    }

    private static boolean horizontal(Gesture gesture) {
        return gesture == LEFT || gesture == RIGHT;
    }

    private static double fraction(double current, double previous, double threshold) {
        return previous <= threshold ? 1 : (threshold - current) / (previous - current);
    }
}

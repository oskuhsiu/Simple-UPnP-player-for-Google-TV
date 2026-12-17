package dev.upnp.lab;

import dev.upnp.lab.HeadGestures.Gesture;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static dev.upnp.lab.HeadGestures.Gesture.*;

final class HeadGestureCheck {
    private record Rotation(double x, double y, double z, double w) {
        static Rotation around(int x, int y, int z, double degrees) {
            double half = Math.toRadians(degrees) / 2;
            double s = Math.sin(half);
            return new Rotation(x * s, y * s, z * s, Math.cos(half));
        }

        Rotation times(Rotation b) {
            return new Rotation(w * b.x + x * b.w + y * b.z - z * b.y,
                    w * b.y + y * b.w + z * b.x - x * b.z,
                    w * b.z + z * b.w + x * b.y - y * b.x,
                    w * b.w - x * b.x - y * b.y - z * b.z);
        }

        void toMatrix(float[] r) {
            r[0] = (float) (1 - 2 * (y * y + z * z));
            r[1] = (float) (2 * (x * y - w * z));
            r[2] = (float) (2 * (x * z + w * y));
            r[3] = (float) (2 * (x * y + w * z));
            r[4] = (float) (1 - 2 * (x * x + z * z));
            r[5] = (float) (2 * (y * z - w * x));
            r[6] = (float) (2 * (x * z - w * y));
            r[7] = (float) (2 * (y * z + w * x));
            r[8] = (float) (1 - 2 * (x * x + y * y));
        }
    }

    private static final Rotation UPRIGHT = Rotation.around(1, 0, 0, 90);
    private final Random noise;
    private final float[] matrix = new float[9];
    private final List<Gesture> events = new ArrayList<>();
    private final HeadGestures detector;
    private static final Gesture[] PAIRS = {UP, DOWN, LEFT, RIGHT, VERTICAL, HORIZONTAL};
    private final Rotation origin;
    private final boolean small;
    private final int display, step;
    private long ms;
    private double yaw, pitch, roll;

    private HeadGestureCheck(Rotation origin, int display, int step, Random noise, boolean small) {
        this.origin = origin;
        this.display = display;
        this.step = step;
        this.noise = noise;
        this.small = small;
        var limits = small ? HeadGestures.SMALL : HeadGestures.STANDARD;
        detector = new HeadGestures(display, limits, limits);
    }

    private HeadGestureCheck move(int duration, double right, double up, double tilt) {
        long start = ms;
        while (ms < start + duration) {
            int jitter = step / 5;
            ms = Math.min(start + duration, ms + step + noise.nextInt(2 * jitter + 1) - jitter);
            double f = (1 - Math.cos(Math.PI * (ms - start) / duration)) / 2;
            double x = yaw + f * (right - yaw) + .35 * Math.sin(ms / 246.0) + .4 * noise.nextDouble() - .2;
            double y = pitch + f * (up - pitch) + .35 * Math.sin(ms / 173.0) + .4 * noise.nextDouble() - .2;
            double z = roll + f * (tilt - roll) + noise.nextDouble() - .5;
            origin.times(Rotation.around(0, 1, 0, -x))
                    .times(Rotation.around(1, 0, 0, y))
                    .times(Rotation.around(0, 0, 1, z + 90 * display)).toMatrix(matrix);
            Gesture event = detector.sample(ms, matrix);
            if (event != null) events.add(event);
        }
        yaw = right;
        pitch = up;
        roll = tilt;
        return this;
    }

    private HeadGestureCheck hold(int duration) {
        return move(duration, yaw, pitch, roll);
    }

    private HeadGestureCheck stroke(double right, double up, int halfMs) {
        double x = yaw, y = pitch, z = roll;
        double tilt = noise.nextDouble() * 30 - 15;
        return move(halfMs, x + right, y + up, z + tilt).move(halfMs, x, y, z);
    }

    private static HeadGestureCheck ready() {
        return new HeadGestureCheck(UPRIGHT, 1, 20, new Random(42), false).hold(2300);
    }

    private void expect(String name, Gesture... expected) {
        if (!events.equals(List.of(expected))) {
            throw new AssertionError(name + " display=" + display + " step=" + step + " origin=" + origin
                    + " expected=" + List.of(expected) + " actual=" + events);
        }
        events.clear();
    }

    private void randomStroke(Gesture gesture, int sign) {
        double angle = (small ? 5 : 10) + noise.nextDouble() * 5;
        double drift = angle * (noise.nextDouble() * .5 - .25);
        int halfMs = 160 + noise.nextInt(81);
        switch (gesture) {
            case UP -> stroke(drift, angle, halfMs);
            case DOWN -> stroke(drift, -angle, halfMs);
            case LEFT -> stroke(-angle, drift, halfMs);
            case RIGHT -> stroke(angle, drift, halfMs);
            case VERTICAL -> stroke(drift, angle * sign, halfMs);
            case HORIZONTAL -> stroke(angle * sign, drift, halfMs);
            default -> throw new AssertionError();
        }
    }

    private void checkCenter() {
        move(1, 65, 0, 0).hold(2300).move(700, 0, 0, 0).hold(2300).expect("recenter");
        for (Gesture gesture : PAIRS) {
            int sign = noise.nextBoolean() ? 1 : -1;
            randomStroke(gesture, sign);
            hold(noise.nextInt(101)).expect("single");
            randomStroke(gesture, -sign);
            expect("double", gesture);
        }
        stroke(0, 12, 180).stroke(12, 0, 180).expect("cross axis");
        stroke(12, 12, 200).stroke(12, 12, 200).expect("diagonal");
        stroke(12, 0, 160).hold(500).stroke(12, 0, 160).expect("late");
        hold(600).move(200, 0, 0, 40).move(200, 0, 0, 0).expect("roll");
    }

    private static void sweepCenters(long seed, boolean small) {
        Random random = new Random(seed);
        int centers = 0;
        for (int heading = 0; heading < 20; heading++) {
            for (int height = 0; height < 25; height++) {
                for (int roll = 0; roll < 20; roll++) {
                    double azimuth = 18 * (heading + random.nextDouble()) - 180;
                    double z = 2 * (height + random.nextDouble()) / 25 - 1;
                    double tilt = 18 * (roll + random.nextDouble()) - 180;
                    Rotation origin = Rotation.around(0, 0, 1, azimuth)
                            .times(Rotation.around(1, 0, 0, Math.toDegrees(Math.acos(-z))))
                            .times(Rotation.around(0, 0, 1, tilt));
                    new HeadGestureCheck(origin, random.nextInt(4), 10 + random.nextInt(31), random, small).checkCenter();
                    centers++;
                }
            }
        }
        System.out.println((small ? "5-10 " : "10-15 ") + "Seed " + seed + ", " + centers + " center changes, " + centers * PAIRS.length
                + " gesture pairs and all rejection checks passed");
    }

    public static void main(String[] args) {
        ready().stroke(0, 12, 180).stroke(0, -12, 180).expect("small opposite", VERTICAL);
        Rotation[] origins = {UPRIGHT, Rotation.around(1, 0, 0, 0), Rotation.around(1, 0, 0, 180),
                UPRIGHT.times(Rotation.around(0, 0, 1, 65)), Rotation.around(0, 0, 1, 179).times(UPRIGHT)};
        for (Rotation origin : origins) {
            for (int display = 0; display < 4; display++) {
                for (int step : new int[]{10, 20, 40}) {
                    for (boolean small : new boolean[]{false, true}) {
                        new HeadGestureCheck(origin, display, step, new Random(42), small).checkCenter();
                    }
                }
            }
        }
        new HeadGestureCheck(UPRIGHT, 1, 20, new Random(42), false).hold(1100)
                .stroke(12, 0, 180).stroke(12, 0, 180).expect("early");
        ready().hold(10000).expect("natural motion");
        ready().stroke(0, 12, 180).hold(1000).expect("single");
        ready().stroke(0, 12, 180).stroke(0, -12, 180).expect("opposite", VERTICAL);
        ready().stroke(0, 5, 180).stroke(0, 5, 180).expect("too small");
        ready().stroke(0, 12, 900).stroke(0, 12, 900).expect("slow");
        ready().stroke(0, 12, 40).stroke(0, 12, 40).expect("spikes");
        for (int jump : new int[]{200, -200}) {
            HeadGestureCheck gap = ready().stroke(0, 12, 180);
            gap.ms += jump;
            gap.stroke(0, 12, 180).stroke(0, 12, 180).expect("gap");
            gap.hold(2300).stroke(0, -12, 180).stroke(0, -12, 180).expect("recovery", DOWN);
        }
        ready().move(600, 65, 0, 0).hold(2300).stroke(0, 12, 180).stroke(0, 12, 180).expect("new center", UP);
        ready().move(600, 0, 0, 90).hold(2300).stroke(0, -12, 180).stroke(0, -12, 180).expect("new roll", LEFT);
        ready().stroke(12, 0, 180).stroke(12, 0, 180).stroke(12, 0, 180).expect("no shared stroke", RIGHT);
        ready().stroke(12, 0, 180).move(180, 12, 0, 0).hold(3000).move(180, 0, 0, 0).expect("held", HOLD_RIGHT, STOP);
        System.out.println("Rejection, timing and recentering checks passed");
        for (String seed : args) {
            sweepCenters(Long.parseLong(seed), false);
            sweepCenters(Long.parseLong(seed), true);
        }
    }
}

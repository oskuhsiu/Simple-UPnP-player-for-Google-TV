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
    private final Rotation origin;
    private final int display, step;
    private long ms;
    private double yaw, pitch, roll;

    private HeadGestureCheck(Rotation origin, int display, int step, Random noise) {
        this.origin = origin;
        this.display = display;
        this.step = step;
        this.noise = noise;
        detector = new HeadGestures(display);
    }

    private HeadGestureCheck move(int duration, double right, double up, double tilt) {
        long start = ms;
        while (ms < start + duration) {
            int jitter = step / 5;
            ms = Math.min(start + duration, ms + step + noise.nextInt(2 * jitter + 1) - jitter);
            double f = (1 - Math.cos(Math.PI * (ms - start) / duration)) / 2;
            double x = yaw + f * (right - yaw) + Math.sin(ms / 246.0) + noise.nextDouble() - .5;
            double y = pitch + f * (up - pitch) + Math.sin(ms / 173.0) + noise.nextDouble() - .5;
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
        return new HeadGestureCheck(UPRIGHT, 1, 20, new Random(42)).hold(2300);
    }

    private void expect(String name, Gesture... expected) {
        if (!events.equals(List.of(expected))) {
            throw new AssertionError(name + " display=" + display + " step=" + step + " origin=" + origin
                    + " expected=" + List.of(expected) + " actual=" + events);
        }
        events.clear();
    }

    private static void pairs(Rotation origin, int display, int step) {
        for (Gesture gesture : Gesture.values()) {
            HeadGestureCheck trace = new HeadGestureCheck(origin, display, step, new Random(42)).hold(2300);
            switch (gesture) {
                case UP -> trace.stroke(8, 27, 180).hold(90).stroke(-10, 33, 240);
                case DOWN -> trace.stroke(-9, -32, 210).stroke(8, -27, 160);
                case RIGHT -> trace.stroke(29, 9, 220).stroke(34, -10, 200);
                case LEFT -> trace.stroke(-32, -9, 180).stroke(-27, 7, 160);
                case VERTICAL -> trace.stroke(14, 62, 260).stroke(-15, -56, 225);
                case HORIZONTAL -> trace.stroke(-57, 16, 240).stroke(61, -12, 270);
            }
            trace.hold(1000).expect("pair", gesture);
        }
    }

    private void randomStroke(Gesture gesture) {
        double small = 25 + noise.nextDouble() * 10;
        double large = (55 + noise.nextDouble() * 10) * (noise.nextBoolean() ? 1 : -1);
        double drift = noise.nextDouble() * .6 - .3;
        int halfMs = 160 + noise.nextInt(111);
        switch (gesture) {
            case UP -> stroke(small * drift, small, halfMs);
            case DOWN -> stroke(small * drift, -small, halfMs);
            case LEFT -> stroke(-small, small * drift, halfMs);
            case RIGHT -> stroke(small, small * drift, halfMs);
            case VERTICAL -> stroke(large * drift, large, halfMs);
            case HORIZONTAL -> stroke(large, large * drift, halfMs);
        }
    }

    private void checkCenter() {
        move(1, 65, 0, 0).hold(2300).move(700, 0, 0, 0).hold(2300).expect("recenter");
        for (Gesture gesture : Gesture.values()) {
            randomStroke(gesture);
            hold(noise.nextInt(201)).expect("single");
            randomStroke(gesture);
            expect("double", gesture);
        }
        stroke(0, 30, 180).stroke(0, -30, 180).expect("opposite");
        stroke(27, 27, 200).stroke(27, 27, 200).expect("diagonal");
        stroke(30, 0, 900).stroke(30, 0, 900).expect("slow");
    }

    private static void sweepCenters(long seed) {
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
                    new HeadGestureCheck(origin, random.nextInt(4), 10 + random.nextInt(31), random).checkCenter();
                    centers++;
                }
            }
        }
        System.out.println("Seed " + seed + ", " + centers + " center changes, " + centers * Gesture.values().length
                + " gesture pairs and all rejection checks passed");
    }

    public static void main(String[] args) {
        Rotation[] origins = {UPRIGHT, Rotation.around(1, 0, 0, 0), Rotation.around(1, 0, 0, 180),
                UPRIGHT.times(Rotation.around(0, 0, 1, 65)), Rotation.around(0, 0, 1, 179).times(UPRIGHT)};
        int pairs = 0;
        for (Rotation origin : origins) {
            for (int display = 0; display < 4; display++) {
                for (int step : new int[]{10, 20, 40}) {
                    pairs(origin, display, step);
                    pairs += Gesture.values().length;
                }
            }
        }
        System.out.println(pairs + " noisy gesture pairs passed");

        new HeadGestureCheck(UPRIGHT, 1, 20, new Random(42)).hold(1800)
                .stroke(30, 0, 180).stroke(30, 0, 180).expect("early");
        ready().hold(10000).expect("natural motion");
        ready().stroke(0, 60, 250).hold(1000).expect("single");
        ready().stroke(30, 0, 180).move(180, 30, 0, 0).hold(1000).expect("no second return");
        ready().stroke(0, 30, 180).stroke(0, -30, 180).expect("opposite");
        ready().stroke(30, 0, 180).stroke(60, 0, 240).expect("different sizes");
        ready().stroke(60, 0, 240).stroke(0, 60, 240).expect("different axes");
        ready().stroke(30, 0, 180).hold(600).stroke(30, 0, 180).expect("too late");
        ready().stroke(28, 28, 210).stroke(28, 28, 210).expect("diagonal");
        ready().stroke(45, 0, 200).stroke(45, 0, 200).expect("ambiguous size");
        ready().stroke(85, 0, 250).stroke(85, 0, 250).expect("too far");
        ready().stroke(0, 15, 180).stroke(0, 15, 180).expect("too small");
        ready().stroke(0, 30, 900).stroke(0, 30, 900).expect("slow");
        ready().stroke(0, 30, 40).stroke(0, 30, 40).expect("spikes");
        ready().move(180, 0, 0, 60).move(180, 0, 0, 0).move(180, 0, 0, 60).move(180, 0, 0, 0).expect("roll");
        HeadGestureCheck gap = ready().stroke(0, 30, 180);
        gap.ms += 200;
        gap.stroke(0, 30, 180).stroke(0, 30, 180).expect("gap");
        gap.hold(2300).stroke(0, -30, 180).stroke(0, -30, 180).expect("recovery", DOWN);
        ready().move(600, 65, 0, 0).hold(2300).stroke(0, 30, 180).stroke(0, 30, 180).expect("new center", UP);
        ready().move(600, 0, 0, 90).hold(2300).stroke(0, -30, 180).stroke(0, -30, 180).expect("new roll", LEFT);
        ready().stroke(30, 0, 180).stroke(30, 0, 180).stroke(30, 0, 180).expect("no shared stroke", RIGHT);
        System.out.println("Rejection, timing and recentering checks passed");
        sweepCenters(args.length == 0 ? 20261217 : Long.parseLong(args[0]));
    }
}

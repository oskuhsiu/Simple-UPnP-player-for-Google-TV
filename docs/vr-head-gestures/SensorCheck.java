package dev.upnp.lab;

import java.util.ArrayList;
import java.util.List;

final class SensorCheck {
    record Q(double x, double y, double z, double w) {
        static Q about(int x, int y, int z, double degrees) {
            double half = Math.toRadians(degrees) / 2;
            double s = Math.sin(half);
            return new Q(s * x, s * y, s * z, Math.cos(half));
        }

        Q compose(Q b) {
            return new Q(w * b.x + x * b.w + y * b.z - z * b.y,
                    w * b.y + y * b.w + z * b.x - x * b.z,
                    w * b.z + z * b.w + x * b.y - y * b.x,
                    w * b.w - x * b.x - y * b.y - z * b.z);
        }

        float[] sensorValues() {
            return new float[]{(float) x, (float) y, (float) z, (float) w};
        }
    }

    private static void verify(int display, boolean vertical, int peak, String expected) {
        int[] axisX = {1, 2, 129, 130}, axisY = {2, 129, 130, 1};
        Q facingNorth = Q.about(1, 0, 0, 90).compose(Q.about(0, 0, 1, 90 * display));
        HeadGestures detector = new HeadGestures(display);
        List<String> actual = new ArrayList<>();
        float[] raw = new float[9], screen = new float[9];
        for (int t = 0; t <= 3500; t += 20) {
            int phase = t < 2300 || t > 3120 ? 0 : (t - 2300) % 460;
            double angle = phase >= 360 ? 0 : peak * Math.pow(Math.sin(Math.PI * phase / 360), 2);
            Q head = vertical ? Q.about(1, 0, 0, angle) : Q.about(0, 0, 1, -angle);
            AndroidSensor.getRotationMatrixFromVector(raw, head.compose(facingNorth).sensorValues());
            if (!AndroidSensor.remapCoordinateSystemImpl(raw, axisX[display], axisY[display], screen)) {
                throw new AssertionError("Remap failed for display " + display);
            }
            double c = Math.cos(Math.toRadians(angle)), s = Math.sin(Math.toRadians(angle));
            double[] reference = vertical ? new double[]{1, 0, 0, 0, -s, -c, 0, c, -s}
                    : new double[]{c, 0, -s, -s, 0, -c, 0, 1, 0};
            for (int i = 0; i < 9; i++) {
                if (Math.abs(screen[i] - reference[i]) > 1e-6) throw new AssertionError("SDK mismatch at " + i);
            }
            HeadGestures.Gesture event = detector.sample(t, raw);
            if (event != null) {
                if (t <= 2940) throw new AssertionError("Premature event at " + t);
                actual.add(event.name());
            }
        }
        if (!actual.equals(List.of(expected))) {
            throw new AssertionError("Display " + display + " expected " + expected + " got " + actual);
        }
    }

    public static void main(String[] args) {
        for (int display = 0; display < 4; display++) {
            verify(display, true, 30, "UP");
            verify(display, true, -30, "DOWN");
            verify(display, false, 30, "RIGHT");
            verify(display, false, -30, "LEFT");
            verify(display, true, 60, "VERTICAL");
            verify(display, true, -60, "VERTICAL");
            verify(display, false, 60, "HORIZONTAL");
            verify(display, false, -60, "HORIZONTAL");
        }
        System.out.println("32 trajectories passed through SDK remap and HeadGestures");
    }
}

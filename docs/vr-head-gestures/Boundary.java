package dev.upnp.lab;

import dev.upnp.lab.SensorCheck.Q;
import java.util.ArrayList;
import java.util.List;

class Boundary {
    static int count;
    static void verify(int display, int step, int t0, double peak, double bearing, int gap, String expected) {
        HeadGestures model = new HeadGestures(display);
        Q world = Q.about(0, 0, 1, 179).compose(Q.about(1, 0, 0, 165)).compose(Q.about(0, 0, 1, -71));
        Q mount = Q.about(0, 0, 1, display * 90);
        List<String> out = new ArrayList<>();
        double a = Math.toRadians(bearing);
        float[] matrix = new float[9];
        for (int t = 0; t <= 3600; t += step) {
            int dt = Math.min(Math.abs(t - t0 - 150), Math.abs(t - t0 - 350 - gap));
            double half = Math.toRadians(peak * Math.max(0, 1 - dt / 150.0)) / 2;
            Q motion = new Q(Math.sin(a) * Math.sin(half), -Math.cos(a) * Math.sin(half), 0, Math.cos(half));
            AndroidSensor.getRotationMatrixFromVector(matrix, world.compose(motion).compose(mount).sensorValues());
            var result = model.sample(t, matrix);
            if (result != null) out.add(result.name());
        }
        if (!out.equals(expected.isEmpty() ? List.of() : List.of(expected))) throw new AssertionError(
                peak + " " + bearing + " " + gap + " " + step + " " + t0 + " " + expected + " " + out);
        count++;
    }

    public static void main(String[] args) {
        double[] peaks = {19.9, 20.1, 39.9, 40.1, 49.9, 50.1, 74.9, 75.1};
        String[] directions = {"RIGHT", "UP", "LEFT", "DOWN"};
        double cone = Math.toDegrees(Math.atan(2.0 / 3));
        for (int r = 0; r < 4; r++) {
            for (int i = 0; i < 4; i++) {
                String large = i % 2 == 0 ? "HORIZONTAL" : "VERTICAL";
                String[] expected = {"", directions[i], directions[i], "", "", large, large, ""};
                for (int k = 0; k < peaks.length; k++) {
                    verify(r, 10, 2200, peaks[k], i * 90, 200, expected[k]);
                }
                for (int sign : new int[]{-1, 1}) {
                    verify(r, 10, 2200, 30, i * 90 + sign * (cone - .1), 200, directions[i]);
                    verify(r, 10, 2200, 30, i * 90 + sign * (cone + .1), 200, "");
                }
                for (int step : new int[]{5, 10, 20, 30, 40}) {
                    for (int phase = 0; phase < step; phase++) {
                        verify(r, step, 2200 + phase, 30, i * 90, 449, directions[i]);
                        verify(r, step, 2200 + phase, 30, i * 90, 451, "");
                    }
                }
            }
        }
        System.out.println(count + " amplitude, off-axis and repeat-time boundary checks passed via SDK");
    }
}

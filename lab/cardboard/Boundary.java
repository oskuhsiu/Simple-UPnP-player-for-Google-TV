package dev.upnp.lab;

import dev.upnp.lab.SensorCheck.Q;
import java.util.ArrayList;
import java.util.List;

class Boundary {
    static int count;
    static void verify(HeadGestures.Limits profile, int display, int step, int t0, double peak, double bearing, int gap, String expected) {
        HeadGestures model = new HeadGestures(display, profile, profile);
        Q world = Q.about(0, 0, 1, 179).compose(Q.about(1, 0, 0, 165)).compose(Q.about(0, 0, 1, -71));
        Q mount = Q.about(0, 0, 1, display * 90);
        List<String> out = new ArrayList<>();
        double a = Math.toRadians(bearing);
        float[] matrix = new float[9];
        for (int t = 0; t <= 3600; t += step) {
            int dt = Math.min(Math.abs(t - t0 - 150), Math.abs(t - t0 - 450 - gap));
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

    static void held(int approach, int duration, String... expected) {
        var model = new HeadGestures(0, HeadGestures.STANDARD, HeadGestures.STANDARD);
        List<String> events = new ArrayList<>();
        float[] matrix = new float[9];
        int threshold = 2600 + approach;
        int end = threshold + duration;
        for (int t = 0; t <= end + 200; t++) {
            double angle;
            if (t < 2600) angle = t >= 2200 && t < 2400 ? 10 : 0;
            else if (t < threshold) angle = 6;
            else angle = t <= end ? 10 : 0;
            AndroidSensor.getRotationMatrixFromVector(matrix, Q.about(0, 1, 0, -angle).sensorValues());
            var result = model.sample(t, matrix);
            if (result != null) events.add(result.name());
        }
        if (!events.equals(List.of(expected))) throw new AssertionError(
                "approach=" + approach + " hold=" + duration + " actual=" + events);
    }

    public static void main(String[] args) {
        held(100, 499, "RIGHT");
        held(100, 500, "HOLD_RIGHT", "STOP");
        held(340, 500, "HOLD_RIGHT", "STOP");
        String[] directions = {"RIGHT", "UP", "LEFT", "DOWN"};
        double cone = Math.toDegrees(Math.atan(2.0 / 3));
        for (var profile : List.of(HeadGestures.STANDARD, HeadGestures.SMALL)) {
            double peak = profile == HeadGestures.STANDARD ? 12 : 6;
            double straight = profile == HeadGestures.STANDARD ? 10 : 5.875;
            for (int r = 0; r < 4; r++) {
                for (int i = 0; i < 4; i++) {
                    int bearing = i * 90;
                    verify(profile, r, 10, 2200, profile.valid() - .1, bearing, 200, "");
                    verify(profile, r, 10, 2200, profile.valid() + .1, bearing, 200, directions[i]);
                    for (int sign : new int[]{-1, 1}) {
                        verify(profile, r, 10, 2200, peak, bearing + sign * (cone - .1), 200, directions[i]);
                        verify(profile, r, 10, 2200, peak, bearing + sign * (cone + .1), 200, "");
                    }
                    for (int step : new int[]{5, 10, 20, 30, 40}) {
                        for (int phase = 0; phase < step; phase++) {
                            verify(profile, r, step, 2200 + phase, straight, bearing, 329, directions[i]);
                            verify(profile, r, step, 2200 + phase, straight, bearing, 331, "");
                        }
                    }
                }
            }
        }
        System.out.println(count + " amplitude, off-axis and repeat-time boundary checks passed via SDK");
    }
}

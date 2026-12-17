package dev.upnp.lab;

import dev.upnp.lab.HeadGestures.Limits;

final class Calibration {
    private static final String[] LABELS = {"自然觀看", "↑", "↓", "←", "→"};
    private final Limits[] results = new Limits[5];
    private final Orientation pose;
    private Limits firstPair;
    private int step;
    private long start = -1, leftAt, returnedAt;
    private double swayX, swayY, peak, skew, speed, weakest, gap, error;
    private boolean retry, moving;
    private int count;
    String measurement;

    Calibration(int rotation) {
        pose = new Orientation(rotation);
    }

    String prompt() {
        if (start < 0) return "保持自然姿勢";
        if (step == 0) return LABELS[0];
        return (retry ? "重試  " : "") + LABELS[step] + "  兩次，每次回中  " + (firstPair == null ? "1/2" : "2/2");
    }

    boolean sample(long ms, float[] matrix) {
        measurement = null;
        if (!pose.project(ms, matrix, start >= 0)) return false;
        if (start < 0) start = ms;
        if (step == 0) {
            swayX = Math.max(swayX, Math.abs(pose.x));
            swayY = Math.max(swayY, Math.abs(pose.y));
            if (ms - start < 1500) return false;
            measurement = "sway," + swayX + "," + swayY;
            step++;
            begin(ms);
            return false;
        }
        boolean horizontal = step >= 3;
        double along = (horizontal ? pose.x : pose.y) * (step == 2 || step == 3 ? -1 : 1);
        double off = Math.abs(horizontal ? pose.y : pose.x);
        double noise = horizontal ? swayX : swayY;
        double rest = Math.max(1.5, noise + .5);
        if (!moving && along > rest + 1) {
            moving = true;
            leftAt = ms;
            if (count == 1) gap = ms - returnedAt;
        }
        if (moving && along > peak) {
            peak = along;
            speed = 1000 * peak / Math.max(1, ms - leftAt);
            skew = off;
        }
        if (moving && Math.abs(along) <= rest) {
            if (peak >= rest + 2 && peak <= 25 && peak >= 1.5 * skew && ms - leftAt >= 100
                    && ms - leftAt <= 800 && speed >= 10 && speed <= 400) {
                count++;
                weakest = Math.min(weakest, peak);
                error = Math.max(error, Math.abs(along));
                returnedAt = ms;
            }
            moving = false;
            if (count < 2) peak = 0;
        }
        if (ms - start < 3000) return false;
        retry = count != 2 || moving || gap > 700;
        if (retry) {
            measurement = "retry," + LABELS[step];
            begin(ms);
            return false;
        }
        double center = Math.max(rest, error + .3);
        double valid = Math.max(center + 1.5, weakest * .72);
        Limits pair = new Limits(center, (center + valid) / 2, valid, Math.max(300, gap + 200));
        measurement = "direction," + LABELS[step] + "," + weakest + "," + skew + "," + error + "," + speed + "," + gap;
        if (firstPair == null) {
            firstPair = pair;
        } else {
            results[step++] = combine(firstPair, pair);
            firstPair = null;
        }
        begin(ms);
        return step == LABELS.length;
    }

    private void begin(long ms) {
        start = ms;
        count = 0;
        peak = error = 0;
        weakest = Double.POSITIVE_INFINITY;
        moving = false;
    }

    Limits horizontal() {
        return combine(results[3], results[4]);
    }

    Limits vertical() {
        return combine(results[1], results[2]);
    }

    private static Limits combine(Limits a, Limits b) {
        return new Limits(Math.max(a.center(), b.center()), Math.min(a.leave(), b.leave()),
                Math.min(a.valid(), b.valid()), Math.max(a.pairMs(), b.pairMs()));
    }
}

package dev.upnp.lab;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.PrintWriter;

final class Trial implements Closeable {
    private final BufferedReader trace;
    private final PrintWriter input, events;
    private String[] next;
    long time;

    Trial(File folder, File source) throws IOException {
        if (!folder.mkdir()) throw new IOException("試次名稱已使用");
        trace = source == null ? null : new BufferedReader(new FileReader(source));
        if (trace != null) {
            try {
                advance();
            } catch (IOException e) {
                trace.close();
                throw e;
            }
        }
        input = new PrintWriter(new File(folder, "input.csv"));
        events = new PrintWriter(new File(folder, "events.csv"));
    }

    void advance() throws IOException {
        String line = trace.readLine();
        if (line == null) {
            next = null;
            return;
        }
        String[] fields = line.split(",");
        if (fields.length < 2) throw new IOException("缺少軌跡事件");
        try {
            time = Long.parseLong(fields[0]);
        } catch (NumberFormatException e) {
            throw new IOException("軌跡時間格式錯誤", e);
        }
        next = fields;
    }

    String kind() {
        return next == null ? null : next[1];
    }

    int rotation() {
        return Integer.parseInt(next[2]);
    }

    float[] matrix() {
        float[] result = new float[9];
        for (int i = 0; i < 9; i++) result[i] = Float.parseFloat(next[i + 3]);
        return result;
    }

    void sample(long ms, boolean calibrating, int rotation, float[] matrix) {
        StringBuilder row = new StringBuilder().append(ms).append(calibrating ? ",demo," : ",pose,").append(rotation);
        for (float value : matrix) row.append(',').append(value);
        input.println(row);
    }

    void interrupt(long ms, String kind) {
        input.println(ms + "," + kind);
        input.flush();
    }

    void log(long ms, String action, long before, long after, boolean playing, boolean panel) {
        events.println(ms + "," + before + "," + after + "," + playing + "," + panel + "," + action);
        events.flush();
    }

    @Override public void close() throws IOException {
        input.close();
        events.close();
        if (trace != null) trace.close();
        if (input.checkError() || events.checkError()) throw new IOException("無法寫入試次");
    }
}

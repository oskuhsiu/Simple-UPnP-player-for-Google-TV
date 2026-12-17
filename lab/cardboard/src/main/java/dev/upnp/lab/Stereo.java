package dev.upnp.lab;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.opengl.GLES11Ext;
import android.opengl.GLSurfaceView;
import android.view.Surface;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

import static android.opengl.GLES20.*;

final class Stereo extends GLSurfaceView implements GLSurfaceView.Renderer {
    private final ExoPlayer player;
    private final AtomicBoolean available = new AtomicBoolean();
    private final float[] transform = new float[16];
    private final FloatBuffer vertices = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private SurfaceTexture video;
    private Surface surface;
    private int position, matrix, width, height;
    private boolean ready, released;
    private volatile float aspect;

    Stereo(Context context, ExoPlayer player) {
        super(context);
        this.player = player;
        player.addListener(new Player.Listener() {
            @Override public void onVideoSizeChanged(VideoSize size) {
                if (size.height > 0) {
                    aspect = size.width * size.pixelWidthHeightRatio / size.height;
                    requestRender();
                }
            }
        });
        vertices.put(new float[]{-1,-1, 1,-1, -1,1, 1,1}).rewind();
        setEGLContextClientVersion(2);
        setPreserveEGLContextOnPause(true);
        setRenderer(this);
        setRenderMode(RENDERMODE_WHEN_DIRTY);
    }

    private int shader(int type, String code) {
        int id = glCreateShader(type);
        glShaderSource(id, code);
        glCompileShader(id);
        int[] status = new int[1];
        glGetShaderiv(id, GL_COMPILE_STATUS, status, 0);
        if (status[0] == 0) throw new IllegalStateException(glGetShaderInfoLog(id));
        return id;
    }

    @Override public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        int program = glCreateProgram();
        glAttachShader(program, shader(GL_VERTEX_SHADER,
                "attribute vec2 p; uniform mat4 m; varying vec2 uv; void main(){"
                + "gl_Position=vec4(p,0.,1.); uv=(m*vec4(p*vec2(.5,-.5)+.5,0.,1.)).xy;}"));
        glAttachShader(program, shader(GL_FRAGMENT_SHADER,
                "#extension GL_OES_EGL_image_external : require\nprecision mediump float;"
                + "uniform samplerExternalOES v; varying vec2 uv; void main(){gl_FragColor=texture2D(v,uv);}"));
        glLinkProgram(program);
        glUseProgram(program);
        position = glGetAttribLocation(program, "p");
        matrix = glGetUniformLocation(program, "m");
        int[] id = new int[1];
        glGenTextures(1, id, 0);
        glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id[0]);
        glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        SurfaceTexture texture = new SurfaceTexture(id[0]);
        video = texture;
        ready = false;
        texture.setOnFrameAvailableListener(t -> {
            available.set(true);
            requestRender();
        });
        post(() -> {
            if (released) {
                texture.release();
                return;
            }
            if (surface != null) surface.release();
            surface = new Surface(texture);
            player.setVideoSurface(surface);
        });
    }

    @Override public void onSurfaceChanged(GL10 gl, int w, int h) {
        width = w / 2;
        height = h;
    }

    @Override public void onDrawFrame(GL10 gl) {
        glClear(GL_COLOR_BUFFER_BIT);
        if (available.getAndSet(false)) {
            video.updateTexImage();
            video.getTransformMatrix(transform);
            ready = true;
        }
        float ratio = aspect;
        if (!ready || ratio <= 0) return;
        glUniformMatrix4fv(matrix, 1, false, transform, 0);
        glVertexAttribPointer(position, 2, GL_FLOAT, false, 0, vertices);
        glEnableVertexAttribArray(position);
        int w = Math.round(.86f * Math.min(width, height * ratio));
        int h = Math.round(w / ratio);
        for (int i = 0; i < 2; i++) {
            glViewport(i * width + (width - w) / 2, (height - h) / 2, w, h);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        }
    }

    void release() {
        released = true;
        player.clearVideoSurface();
        onPause();
        if (surface != null) surface.release();
        if (video != null) video.release();
    }
}

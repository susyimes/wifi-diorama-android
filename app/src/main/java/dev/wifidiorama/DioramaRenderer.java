package dev.wifidiorama;

import static android.opengl.GLES20.*;

import android.opengl.GLSurfaceView;
import android.opengl.Matrix;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Procedural geometry, a baked sunlight map and small reusable walk-cycle meshes. */
final class DioramaRenderer implements GLSurfaceView.Renderer {
    static final class Frame {
        final Camera camera;
        final FloorPlan plan;
        final Motion.Pose[] poses;

        Frame(Camera camera, FloorPlan plan, Motion.Pose[] poses) {
            this.camera = camera;
            this.plan = plan;
            this.poses = poses;
        }
    }

    volatile Frame next;
    private int shader, uCam, uModel, uMode, uSize, shadowMap;
    private Mesh home, backdrop;
    private final Mesh[][] figures = new Mesh[3][17];
    private final float[] m = new float[16];
    private FloorPlan shown;
    private static final String VS =
            """
            uniform mat4 cam,model;
            attribute vec3 p;
            attribute vec4 color;
            varying vec4 tint;
            varying vec3 world;
            void main(){
                vec4 v=model*vec4(p,1.);
                gl_Position=cam*v;
                world=v.xyz;
                tint=color;
            }
            """;
    private static final String FS =
            """
            precision highp float;
            varying vec4 tint;
            varying vec3 world;
            uniform sampler2D sun;
            uniform int mode;
            uniform vec2 size;
            float castShade(vec2 uv){
                float h=texture2D(sun,uv).r*4.;
                return smoothstep(.025,.115,h-world.y);
            }
            void main(){
                if (mode==0) {
                    vec2 f=gl_FragCoord.xy/size;
                    vec3 bg=mix(vec3(.875,.923,.919),vec3(.945,.965,.961),smoothstep(.01,.96,f.y));
                    vec2 q=abs(world.xz-vec2(5.57,4.14))-vec2(5.53,4.00);
                    float shade=length(max(q,vec2(0.)));
                    bg-=vec3(.20,.17,.15)*exp(-shade*2.36);
                    vec2 grid=fract(world.xz*2.)-.5;
                    bg-=vec3(.048,.043,.04)*(1.-smoothstep(.018,.057,length(grid)));
                    gl_FragColor=vec4(bg,1.);
                } else if(mode==1){
                    vec2 uv=(world.xz+world.y*vec2(.54,-.32)+vec2(2.5,4.))/16.;
                    vec2 d=vec2(.0016,0.);
                    float s=castShade(uv)*.32+.17*(castShade(uv+d)+castShade(uv-d)+
                            castShade(uv+d.yx)+castShade(uv-d.yx));
                    gl_FragColor=vec4(tint.rgb*(vec3(1.)-vec3(.18,.145,.107)*s),tint.a);
                } else gl_FragColor=tint;
            }
            """;

    private static final class Mesh {
        final int id, n;

        Mesh(Shapes s) {
            n = s.size / Shapes.STRIDE;
            int[] a = new int[1];
            glGenBuffers(1, a, 0);
            id = a[0];
            FloatBuffer data =
                    ByteBuffer.allocateDirect(s.size * 4)
                            .order(ByteOrder.nativeOrder())
                            .asFloatBuffer();
            data.put(s.data, 0, s.size).rewind();
            glBindBuffer(GL_ARRAY_BUFFER, id);
            glBufferData(GL_ARRAY_BUFFER, s.size * 4, data, GL_STATIC_DRAW);
        }

        void draw() {
            glBindBuffer(GL_ARRAY_BUFFER, id);
            glVertexAttribPointer(0, 3, GL_FLOAT, false, 28, 0);
            glVertexAttribPointer(1, 4, GL_FLOAT, false, 28, 12);
            glDrawArrays(GL_TRIANGLES, 0, n);
        }

        void delete() {
            glDeleteBuffers(1, new int[] {id}, 0);
        }
    }

    private static int compile(int type, String code) {
        int id = glCreateShader(type);
        glShaderSource(id, code);
        glCompileShader(id);
        int[] ok = new int[1];
        glGetShaderiv(id, GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException(glGetShaderInfoLog(id));
        return id;
    }

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig cfg) {
        shader = glCreateProgram();
        int vert = compile(GL_VERTEX_SHADER, VS), frag = compile(GL_FRAGMENT_SHADER, FS);
        glAttachShader(shader, vert);
        glAttachShader(shader, frag);
        glBindAttribLocation(shader, 0, "p");
        glBindAttribLocation(shader, 1, "color");
        glLinkProgram(shader);
        int[] ok = new int[1];
        glGetProgramiv(shader, GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException(glGetProgramInfoLog(shader));
        glDeleteShader(vert);
        glDeleteShader(frag);
        glUseProgram(shader);
        uCam = glGetUniformLocation(shader, "cam");
        uModel = glGetUniformLocation(shader, "model");
        uMode = glGetUniformLocation(shader, "mode");
        uSize = glGetUniformLocation(shader, "size");
        glEnableVertexAttribArray(0);
        glEnableVertexAttribArray(1);
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LEQUAL);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glClearColor(.94f, .965f, .957f, 1);
        glGenTextures(1, ok, 0);
        shadowMap = ok[0];
        glBindTexture(GL_TEXTURE_2D, shadowMap);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        home = null;
        shown = null;
        for (Mesh[] row : figures) java.util.Arrays.fill(row, null);
        Shapes ground = new Shapes();
        ground.box(5.5f, -.66f, 4, 240, .03f, 240, 0xFFFFFF);
        backdrop = new Mesh(ground);
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int w, int h) {
        glViewport(0, 0, w, h);
        glUniform2f(uSize, w, h);
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        Frame f = next;
        if (f == null) return;
        FloorPlan layout = f.plan != null && f.plan.custom() ? f.plan : null;
        if (home == null || layout != shown) {
            if (home != null) home.delete();
            shown = layout;
            Shapes scene = Apartment.model(shown);
            home = new Mesh(scene);
            bakeSun(scene);
        }
        glUniformMatrix4fv(uCam, 1, false, f.camera.matrix(), 0);
        Matrix.setIdentityM(m, 0);
        glUniformMatrix4fv(uModel, 1, false, m, 0);
        glUniform1i(uMode, 0);
        backdrop.draw();
        glClear(GL_DEPTH_BUFFER_BIT);
        glUniform1i(uMode, 1);
        home.draw();
        if (f.poses == null) return;
        glUniform1i(uMode, 2);
        for (int i = 0; i < 3; i++) {
            Motion.Pose p = f.poses[i];
            int step = p.moving ? (Math.round(p.phase * 16 / (float) (2 * Math.PI)) & 15) : 16;
            if (figures[i][step] == null) {
                Shapes s = new Shapes();
                s.shadow(0, 0, i == 2 ? .35f : .46f, i == 2 ? .60f : .36f, .35f);
                float phase = step * (float) (2 * Math.PI / 16), walk = p.moving ? 1 : 0;
                if (i == 2) Residents.cat(s, phase, walk);
                else Residents.person(s, i, phase, walk);
                figures[i][step] = new Mesh(s);
            }
            Matrix.setIdentityM(m, 0);
            Matrix.translateM(m, 0, p.x, .01f, p.z);
            Matrix.rotateM(m, 0, (float) Math.toDegrees(p.angle), 0, 1, 0);
            glUniformMatrix4fv(uModel, 1, false, m, 0);
            figures[i][step].draw();
        }
    }

    // Rasterize once per layout. Store the highest surface along each ray in an 8-bit texture.
    private void bakeSun(Shapes scene) {
        int n = 512;
        byte[] map = new byte[n * n];
        float[] a = scene.data;
        for (int i = 0; i < scene.size; i += 21) {
            if (a[i + 6] < 1) continue;
            float h = a[i + 1], h1 = a[i + 8], h2 = a[i + 15];
            if (Math.max(h, Math.max(h1, h2)) < .04f) continue;
            float x = (a[i] + .54f * h + 2.5f) * 32, z = (a[i + 2] - .32f * h + 4) * 32;
            float x1 = (a[i + 7] + .54f * h1 + 2.5f) * 32, z1 = (a[i + 9] - .32f * h1 + 4) * 32;
            float x2 = (a[i + 14] + .54f * h2 + 2.5f) * 32, z2 = (a[i + 16] - .32f * h2 + 4) * 32;
            float det = (x1 - x) * (z2 - z) - (x2 - x) * (z1 - z);
            if (Math.abs(det) < .0001f) continue;
            int l = Math.max(0, (int) Math.min(x, Math.min(x1, x2))),
                    r = Math.min(n - 1, (int) Math.max(x, Math.max(x1, x2)));
            int b = Math.max(0, (int) Math.min(z, Math.min(z1, z2))),
                    t = Math.min(n - 1, (int) Math.max(z, Math.max(z1, z2)));
            for (int v = b; v <= t; v++)
                for (int u = l; u <= r; u++) {
                    float q = u + .5f - x, p = v + .5f - z;
                    float f = (q * (z2 - z) - p * (x2 - x)) / det,
                            g = (p * (x1 - x) - q * (z1 - z)) / det;
                    if (f < 0 || g < 0 || f + g > 1) continue;
                    int height = Math.round(63.75f * (h + f * (h1 - h) + g * (h2 - h)));
                    if (height > (map[v * n + u] & 255))
                        map[v * n + u] = (byte) Math.min(height, 255);
                }
        }
        glBindTexture(GL_TEXTURE_2D, shadowMap);
        glTexImage2D(
                GL_TEXTURE_2D,
                0,
                GL_LUMINANCE,
                n,
                n,
                0,
                GL_LUMINANCE,
                GL_UNSIGNED_BYTE,
                ByteBuffer.wrap(map));
    }
}

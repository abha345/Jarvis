package com.example.jarvis;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class MainActivity extends Activity implements JarvisService.UiListener {

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int AMBER = Color.rgb(255, 170, 60);
    private static final int DIM = Color.rgb(160, 130, 90);
    private static final int BG = Color.rgb(5, 4, 3);

    private OrbView orb;
    private ScrollView setupScroll;
    private TextView status, heard, reply, setupToggle;
    private Button startBtn;
    private boolean setupVisible = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setBackgroundColor(BG);
        main.setPadding(dp(16), dp(10), dp(16), dp(10));

        TextView title = new TextView(this);
        title.setText("J.A.R.V.I.S");
        title.setTextColor(AMBER);
        title.setTextSize(20);
        title.setLetterSpacing(0.35f);
        title.setGravity(Gravity.CENTER);
        main.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));

        FrameLayout stage = new FrameLayout(this);
        orb = new OrbView(this);
        stage.addView(orb, new FrameLayout.LayoutParams(MATCH, MATCH));
        setupScroll = buildSetup();
        setupScroll.setVisibility(View.GONE);
        stage.addView(setupScroll, new FrameLayout.LayoutParams(MATCH, MATCH));
        main.addView(stage, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        status = text("", AMBER, 16);
        main.addView(status, new LinearLayout.LayoutParams(MATCH, WRAP));

        heard = text("", DIM, 13);
        heard.setMaxLines(2);
        main.addView(heard, new LinearLayout.LayoutParams(MATCH, WRAP));

        reply = text("", Color.WHITE, 16);
        reply.setMinLines(2);
        reply.setMaxLines(3);
        main.addView(reply, new LinearLayout.LayoutParams(MATCH, WRAP));

        startBtn = styledButton("START", new View.OnClickListener() {
            public void onClick(View v) { toggleJarvis(); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.setMargins(0, dp(8), 0, dp(4));
        main.addView(startBtn, lp);

        setupToggle = text("\u2699  Setup & permissions", DIM, 14);
        setupToggle.setPadding(0, dp(10), 0, dp(10));
        setupToggle.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showSetup(!setupVisible); }
        });
        main.addView(setupToggle, new LinearLayout.LayoutParams(MATCH, WRAP));

        setContentView(main);

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            showSetup(true);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        JarvisService.uiListener = this;
        onState(JarvisService.uiStateNow);
    }

    @Override
    protected void onPause() {
        if (JarvisService.uiListener == this) JarvisService.uiListener = null;
        super.onPause();
    }

    // ---- Service callbacks ------------------------------------------------

    @Override
    public void onState(int state) {
        if (!JarvisService.isRunning) state = JarvisService.ST_IDLE;
        orb.setMode(state);
        switch (state) {
            case JarvisService.ST_LISTENING:
                status.setText("Listening... say \"Jarvis\"");
                break;
            case JarvisService.ST_THINKING:
                status.setText("Thinking...");
                break;
            case JarvisService.ST_SPEAKING:
                status.setText("Speaking...");
                break;
            default:
                status.setText("Offline. Tap START.");
        }
        startBtn.setText(JarvisService.isRunning ? "STOP" : "START");
    }

    @Override
    public void onText(String who, String text) {
        if ("Heard".equals(who)) {
            heard.setText("Heard: " + text);
        } else {
            reply.setText(text);
        }
    }

    // ---- Actions ------------------------------------------------------------

    private void toggleJarvis() {
        if (JarvisService.isRunning) {
            stopService(new Intent(this, JarvisService.class));
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Do step 1 first and tap Allow", Toast.LENGTH_LONG).show();
            showSetup(true);
            return;
        }
        startForegroundService(new Intent(this, JarvisService.class));
        status.setText("Starting...");
    }

    private void showSetup(boolean show) {
        setupVisible = show;
        setupScroll.setVisibility(show ? View.VISIBLE : View.GONE);
        orb.setVisibility(show ? View.GONE : View.VISIBLE);
        setupToggle.setText(show ? "\u2190  Back to Jarvis" : "\u2699  Setup & permissions");
    }

    private void askPermissions() {
        List<String> list = new ArrayList<String>();
        list.add(Manifest.permission.RECORD_AUDIO);
        list.add(Manifest.permission.CALL_PHONE);
        list.add(Manifest.permission.READ_CONTACTS);
        list.add(Manifest.permission.ANSWER_PHONE_CALLS);
        if (Build.VERSION.SDK_INT >= 33) {
            list.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        requestPermissions(list.toArray(new String[0]), 1);
    }

    private ScrollView buildSetup() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(12), 0, dp(12));
        sv.addView(box, new ViewGroup.LayoutParams(MATCH, WRAP));

        box.addView(text("Setup (do this once)", AMBER, 18));

        addStep(box, "Allows the microphone, calls, contacts and answering calls.",
                "1. Allow permissions", new View.OnClickListener() {
                    public void onClick(View v) { askPermissions(); }
                });

        addStep(box, "Lets Jarvis open apps, calls and music while the screen is off. "
                        + "Find Jarvis in the list and switch it on.",
                "2. Allow display over other apps", new View.OnClickListener() {
                    public void onClick(View v) {
                        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + getPackageName())));
                    }
                });

        addStep(box, "Stops Android from putting Jarvis to sleep. Tap Allow.",
                "3. Keep Jarvis awake", new View.OnClickListener() {
                    public void onClick(View v) {
                        try {
                            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    Uri.parse("package:" + getPackageName())));
                        } catch (Exception e) {
                            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                        }
                    }
                });

        addStep(box, "Needed only for the Instagram follower alert. If the switch is greyed out, "
                        + "tap the button below first, then the 3 dots at the top right, then "
                        + "\"Allow restricted settings\".",
                "4a. Open Jarvis app info", new View.OnClickListener() {
                    public void onClick(View v) {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + getPackageName())));
                    }
                });

        addStep(box, "Switch on Jarvis follower tracker.",
                "4b. Allow Instagram follower tracking", new View.OnClickListener() {
                    public void onClick(View v) {
                        startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                    }
                });

        addStep(box, "Optional. Jarvis picks a male voice by itself. If it still sounds female, "
                        + "choose a male voice here.",
                "5. Choose voice (optional)", new View.OnClickListener() {
                    public void onClick(View v) {
                        try {
                            startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
                        } catch (Exception e) {
                            startActivity(new Intent(Settings.ACTION_SETTINGS));
                        }
                    }
                });

        TextView cmds = text(
                "Things you can say:\n\n"
                + "Jarvis, open YouTube\n"
                + "Jarvis, call Mom  /  call 9876543210\n"
                + "Jarvis, what is 64 minus 84\n"
                + "Jarvis, play Shape of You\n"
                + "Jarvis, what time is it\n"
                + "Jarvis, what is my battery\n"
                + "Jarvis, set an alarm for 6:30 AM\n"
                + "Jarvis, remind me in 10 minutes to drink water\n"
                + "Jarvis, remind me at 5 PM to call Dad\n"
                + "Jarvis, pick up the call  /  hang up\n"
                + "Jarvis, I have 87 followers, tell me when I reach 100\n"
                + "Jarvis, notify me when the battery is full\n"
                + "Jarvis, goodbye", DIM, 14);
        cmds.setGravity(Gravity.START);
        cmds.setPadding(0, dp(18), 0, dp(8));
        box.addView(cmds);
        return sv;
    }

    private void addStep(LinearLayout box, String help, String label, View.OnClickListener l) {
        TextView t = text(help, DIM, 13);
        t.setGravity(Gravity.START);
        t.setPadding(0, dp(14), 0, dp(4));
        box.addView(t);
        box.addView(styledButton(label, l));
    }

    // ---- Small helpers ------------------------------------------------------

    private TextView text(String s, int color, int sizeSp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(sizeSp);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(2), 0, dp(2));
        return t;
    }

    private Button styledButton(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(AMBER);
        b.setTextSize(16);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(24, 14, 4));
        bg.setStroke(dp(2), AMBER);
        bg.setCornerRadius(dp(26));
        b.setBackground(bg);
        b.setOnClickListener(l);
        return b;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    // ====================================================================
    // The glowing rotating orb
    // ====================================================================

    public static class OrbView extends View {
        private static final int N = 1300;
        private static final int[] KIND_RGB = {
                Color.rgb(255, 140, 30), Color.rgb(255, 226, 165), Color.rgb(225, 75, 20)};

        private final float[] bx = new float[N];
        private final float[] by = new float[N];
        private final float[] bz = new float[N];
        private final int[] kind = new int[N];
        private final float[][] buf = new float[6][N * 2];
        private final int[] cnt = new int[6];

        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private final float density;

        private float angle = 0f, speed = 0.3f, pulse = 0f, time = 0f, baseR = 1f;
        private int mode = JarvisService.ST_IDLE;
        private long last = 0;

        public OrbView(Context c) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            dot.setStyle(Paint.Style.STROKE);
            dot.setStrokeCap(Paint.Cap.ROUND);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(1.6f * density);
            ring.setStrokeCap(Paint.Cap.ROUND);
            dash.setStyle(Paint.Style.STROKE);
            dash.setStrokeWidth(2f * density);
            dash.setColor(Color.argb(110, 255, 150, 40));
            dash.setPathEffect(new DashPathEffect(new float[]{3f * density, 13f * density}, 0f));
            generate();
        }

        public void setMode(int m) {
            mode = m;
        }

        private void generate() {
            Random rnd = new Random(11);
            int sphereCount = N * 6 / 10;
            int sphereIdx = 0;
            float[] tilts = {0.35f, 1.2f, 2.0f};
            for (int i = 0; i < N; i++) {
                int type = i % 10;
                float x, y, z;
                if (type <= 5) {
                    float yy = 1f - 2f * (sphereIdx + 0.5f) / sphereCount;
                    float r = (float) Math.sqrt(Math.max(0f, 1f - yy * yy));
                    float th = sphereIdx * 2.39996323f;
                    float rad = 0.78f + 0.22f * rnd.nextFloat();
                    x = (float) Math.cos(th) * r * rad;
                    y = yy * rad;
                    z = (float) Math.sin(th) * r * rad;
                    sphereIdx++;
                } else if (type <= 8) {
                    int k = (i / 10) % 3;
                    double a = rnd.nextDouble() * Math.PI * 2;
                    float rr = 1.02f + 0.2f * (rnd.nextFloat() - 0.3f);
                    float x0 = (float) Math.cos(a) * rr;
                    float y0 = (float) Math.sin(a) * rr;
                    float z0 = (rnd.nextFloat() - 0.5f) * 0.14f;
                    float t = tilts[k];
                    float y1 = y0 * (float) Math.cos(t) - z0 * (float) Math.sin(t);
                    float z1 = y0 * (float) Math.sin(t) + z0 * (float) Math.cos(t);
                    float roll = k * 1.1f;
                    x = x0 * (float) Math.cos(roll) - y1 * (float) Math.sin(roll);
                    y = x0 * (float) Math.sin(roll) + y1 * (float) Math.cos(roll);
                    z = z1;
                } else {
                    double a = rnd.nextDouble() * Math.PI * 6;
                    float rr = rnd.nextFloat() * 0.6f;
                    x = (float) Math.cos(a) * rr;
                    y = (rnd.nextFloat() - 0.5f) * 0.5f;
                    z = (float) Math.sin(a) * rr;
                }
                bx[i] = x;
                by[i] = y;
                bz[i] = z;
                float k2 = rnd.nextFloat();
                kind[i] = k2 < 0.12f ? 1 : (k2 < 0.30f ? 2 : 0);
            }
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            baseR = Math.min(w, h) * 0.30f;
            glow.setShader(new RadialGradient(0, 0, baseR * 1.6f,
                    new int[]{0x66FFA030, 0x28FF7A10, 0x00FF7A10},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            core.setShader(new RadialGradient(0, 0, baseR * 0.38f,
                    new int[]{0xFFFFF4C8, 0x99FFB347, 0x00FF8A00},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            long now = System.nanoTime();
            float dt = last == 0 ? 0.016f : Math.min(0.05f, (now - last) / 1e9f);
            last = now;
            time += dt;

            float targetSpeed, targetPulse;
            switch (mode) {
                case JarvisService.ST_LISTENING:
                    targetSpeed = 0.45f;
                    targetPulse = 0.025f * (float) Math.sin(time * 2f);
                    break;
                case JarvisService.ST_THINKING:
                    targetSpeed = 1.7f;
                    targetPulse = 0.035f * (float) Math.sin(time * 12f);
                    break;
                case JarvisService.ST_SPEAKING:
                    targetSpeed = 0.95f;
                    targetPulse = 0.06f * (float) Math.sin(time * 9f)
                            * (0.6f + 0.4f * (float) Math.sin(time * 3.3f));
                    break;
                default:
                    targetSpeed = 0.22f;
                    targetPulse = 0.01f * (float) Math.sin(time * 1.2f);
            }
            float k = Math.min(1f, dt * 3f);
            speed += (targetSpeed - speed) * k;
            pulse += (targetPulse - pulse) * Math.min(1f, dt * 10f);
            angle += speed * dt;

            int w = getWidth(), h = getHeight();
            float cx = w / 2f;
            float cy = h / 2f + (float) Math.sin(time * 0.9f) * 5f * density;
            float R = baseR * (1f + pulse);

            float cosA = (float) Math.cos(angle), sinA = (float) Math.sin(angle);
            float tilt = 0.45f + 0.1f * (float) Math.sin(time * 0.3f);
            float cosT = (float) Math.cos(tilt), sinT = (float) Math.sin(tilt);

            for (int g = 0; g < 6; g++) cnt[g] = 0;
            for (int i = 0; i < N; i++) {
                float x1 = bx[i] * cosA + bz[i] * sinA;
                float z1 = -bx[i] * sinA + bz[i] * cosA;
                float y2 = by[i] * cosT - z1 * sinT;
                float z2 = by[i] * sinT + z1 * cosT;
                float p = 3f / (3f - z2);
                int g = kind[i] * 2 + (z2 > -0.1f ? 1 : 0);
                int c = cnt[g]++;
                buf[g][c * 2] = cx + x1 * p * R;
                buf[g][c * 2 + 1] = cy + y2 * p * R;
            }

            // Soft glow behind everything
            canvas.save();
            canvas.translate(cx, cy);
            float gs = 1f + pulse * 1.5f;
            canvas.scale(gs, gs);
            canvas.drawCircle(0, 0, baseR * 1.6f, glow);
            canvas.restore();

            // Back particles first, then front ones
            for (int depth = 0; depth < 2; depth++) {
                for (int kd = 0; kd < 3; kd++) {
                    int g = kd * 2 + depth;
                    int color = KIND_RGB[kd];
                    int alpha = depth == 0 ? 95 : 235;
                    dot.setColor(Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color)));
                    float wdt = (depth == 0 ? 1.6f : 2.6f) * density * (kd == 1 ? 1.3f : 1f);
                    dot.setStrokeWidth(wdt);
                    canvas.drawPoints(buf[g], 0, cnt[g] * 2, dot);
                }
            }

            // Bright core
            canvas.save();
            canvas.translate(cx, cy);
            float cs = 1f + pulse * 3f;
            canvas.scale(cs, cs);
            canvas.drawCircle(0, 0, baseR * 0.38f, core);
            canvas.restore();

            // Thin HUD rings that turn around the orb
            float deg = angle * 57.2958f;
            for (int i = 0; i < 4; i++) {
                float rad = R * (1.2f + 0.13f * i);
                oval.set(cx - rad, cy - rad, cx + rad, cy + rad);
                ring.setColor(Color.argb(170 - i * 25, 255, 160, 50));
                canvas.save();
                canvas.rotate(deg * (i % 2 == 0 ? 1.1f : -1.5f) * (1f + i * 0.4f) + i * 70f, cx, cy);
                canvas.drawArc(oval, 0f, 55f + i * 22f, false, ring);
                canvas.drawArc(oval, 180f, 30f + i * 14f, false, ring);
                canvas.restore();
            }
            canvas.save();
            canvas.rotate(-deg * 3f, cx, cy);
            canvas.drawCircle(cx, cy, R * 1.12f, dash);
            canvas.restore();

            postInvalidateOnAnimation();
        }
    }
}

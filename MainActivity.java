package com.example.jarvis;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private LinearLayout root;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, dp(40), pad, pad);
        scroll.addView(root);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText("Jarvis");
        title.setTextSize(32);
        root.addView(title);

        TextView intro = new TextView(this);
        intro.setText("Do these steps in order, one time only. Then tap Start Jarvis.");
        intro.setTextSize(16);
        intro.setPadding(0, dp(8), 0, dp(16));
        root.addView(intro);

        addButton("1. Allow permissions", new View.OnClickListener() {
            public void onClick(View v) { askPermissions(); }
        });

        addButton("2. Allow \"Display over other apps\"", new View.OnClickListener() {
            public void onClick(View v) {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            }
        });

        addButton("3. Stop battery saver from sleeping Jarvis", new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Exception e) {
                    startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                }
            }
        });

        addButton("4. Start Jarvis", new View.OnClickListener() {
            public void onClick(View v) { startJarvis(); }
        });

        addButton("Stop Jarvis", new View.OnClickListener() {
            public void onClick(View v) {
                stopService(new Intent(MainActivity.this, JarvisService.class));
                Toast.makeText(MainActivity.this, "Jarvis stopped", Toast.LENGTH_SHORT).show();
            }
        });

        TextView help = new TextView(this);
        help.setTextSize(15);
        help.setPadding(0, dp(20), 0, 0);
        help.setText(
                "Say \"Jarvis\" and then a command:\n\n"
                + "- Jarvis, open YouTube\n"
                + "- Jarvis, call Mom\n"
                + "- Jarvis, call 9876543210\n"
                + "- Jarvis, remind me in 10 minutes to take medicine\n"
                + "- Jarvis, set a timer for 5 minutes\n"
                + "- Jarvis, notify me when the battery is full\n"
                + "- Jarvis, notify me when the battery reaches 80 percent\n"
                + "- Jarvis, what time is it\n"
                + "- Jarvis, what is my battery\n"
                + "- Jarvis, goodbye (stops Jarvis)");
        root.addView(help);
    }

    private void askPermissions() {
        List<String> list = new ArrayList<String>();
        list.add(Manifest.permission.RECORD_AUDIO);
        list.add(Manifest.permission.CALL_PHONE);
        list.add(Manifest.permission.READ_CONTACTS);
        if (Build.VERSION.SDK_INT >= 33) {
            list.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        requestPermissions(list.toArray(new String[0]), 1);
    }

    private void startJarvis() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Do step 1 first and tap Allow", Toast.LENGTH_LONG).show();
            return;
        }
        Intent i = new Intent(this, JarvisService.class);
        startForegroundService(i);
        Toast.makeText(this, "Jarvis started. Say: Jarvis, what time is it", Toast.LENGTH_LONG).show();
    }

    private void addButton(String text, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, dp(6));
        root.addView(b, lp);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
}

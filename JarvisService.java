package com.example.jarvis;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.SearchManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.AlarmClock;
import android.provider.ContactsContract;
import android.provider.MediaStore;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.telecom.TelecomManager;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class JarvisService extends Service implements TextToSpeech.OnInitListener {

    // ---- Talking to the screen ----------------------------------------
    public interface UiListener {
        void onState(int state);
        void onText(String who, String text);
    }

    public static final int ST_IDLE = 0, ST_LISTENING = 1, ST_THINKING = 2, ST_SPEAKING = 3;
    public static UiListener uiListener;
    public static boolean isRunning = false;
    public static int uiStateNow = ST_IDLE;
    private static JarvisService instance;

    private void ui(int state) {
        uiStateNow = state;
        UiListener l = uiListener;
        if (l != null) l.onState(state);
    }

    private void uiText(String who, String text) {
        UiListener l = uiListener;
        if (l != null) l.onText(who, text);
    }

    // ---- Settings -------------------------------------------------------
    private static final String CH_SERVICE = "jarvis_service";
    private static final String CH_ALERT = "jarvis_alert";
    private static final String[] WAKE_WORDS = {
            "jarvis", "jarvas", "jarvus", "jervis", "garvis", "jarves", "jarvice"};
    private static final String[] MALE_VOICE_CODES = {
            "-iol-", "-iom-", "-tpd-", "-gbb-", "-gbd-", "-rjs-"};
    private static final long AWAKE_WINDOW_MS = 10000;

    private static final String NUM = "(\\d+|an?|one|two|three|four|five|six|seven|eight|nine|ten)";
    private static final String UNIT = "(second|sec|minute|min|hour)";
    private static final Pattern REMIND_IN = Pattern.compile(
            "^(?:remind me|notify me|alert me|set (?:a |an )?(?:timer|alarm))\\s*(?:in|for|after)\\s+"
                    + NUM + "\\s*" + UNIT + "s?\\s*(?:to|about|that)?\\s*(.*)$");
    private static final Pattern REMIND_TO = Pattern.compile(
            "^(?:remind me|notify me|alert me)\\s+(?:to|about|that)\\s+(.+?)\\s+in\\s+"
                    + NUM + "\\s*" + UNIT + "s?$");
    private static final Pattern REMIND_AT = Pattern.compile(
            "^(?:remind me|notify me|alert me)\\s+(?:at|by)\\s+(.+?)\\s+(?:to|about|that)\\s+(.+)$");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable listenRunnable = new Runnable() {
        public void run() { listen(); }
    };
    private final Runnable speechDone = new Runnable() {
        public void run() {
            speaking = false;
            if (running) ui(ST_LISTENING);
            scheduleListen(300);
        }
    };

    private SpeechRecognizer recognizer;
    private Intent recognizerIntent;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private boolean running = false;
    private boolean speaking = false;
    private boolean listening = false;
    private int sayToken = 0;
    private long awakeUntil = 0;
    private PowerManager.WakeLock wakeLock;
    private BroadcastReceiver batteryReceiver;
    private int batteryTarget = -1;
    private int nextAlertId = 100;

    // ------------------------------------------------------------------
    // Service life cycle
    // ------------------------------------------------------------------

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        createChannels(this);

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:listen");
        wakeLock.acquire();

        recognizerIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US");
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);

        tts = new TextToSpeech(this, this);
        muteBeeps(true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = new Notification.Builder(this, CH_SERVICE)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Jarvis is listening")
                .setContentText("Say \"Jarvis\" and then your command")
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(1, n);
        }

        if (!running) {
            running = true;
            isRunning = true;
            ui(ST_LISTENING);
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                alert("Jarvis cannot listen",
                        "Speech recognition is missing. Update the Google app from the Play Store.");
                stopSelf();
                return START_NOT_STICKY;
            }
            scheduleListen(1500);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        isRunning = false;
        instance = null;
        handler.removeCallbacksAndMessages(null);
        destroyRecognizer();
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        if (batteryReceiver != null) {
            try { unregisterReceiver(batteryReceiver); } catch (Exception e) { /* ignore */ }
            batteryReceiver = null;
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        muteBeeps(false);
        ui(ST_IDLE);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private static void createChannels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                CH_SERVICE, "Jarvis running", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(
                CH_ALERT, "Jarvis alerts", NotificationManager.IMPORTANCE_HIGH));
    }

    private void muteBeeps(boolean mute) {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        int dir = mute ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE;
        try { am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, dir, 0); } catch (Exception e) { /* ignore */ }
        try { am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, dir, 0); } catch (Exception e) { /* ignore */ }
    }

    // ------------------------------------------------------------------
    // Talking (text to speech) - male voice
    // ------------------------------------------------------------------

    @Override
    public void onInit(int status) {
        if (status != TextToSpeech.SUCCESS) {
            return;
        }
        tts.setLanguage(Locale.US);
        boolean maleFound = pickMaleVoice();
        tts.setPitch(maleFound ? 0.9f : 0.7f);
        tts.setSpeechRate(0.97f);

        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String utteranceId) { }
            @Override public void onDone(String utteranceId) { handler.post(speechDone); }
            @Override public void onError(String utteranceId) { handler.post(speechDone); }
        });
        ttsReady = true;
        say("Jarvis online. At your service.");
    }

    private boolean pickMaleVoice() {
        try {
            Set<Voice> voices = tts.getVoices();
            if (voices == null) return false;
            Voice best = null;
            int bestScore = 0;
            for (Voice v : voices) {
                Locale l = v.getLocale();
                if (l == null || !"en".equals(l.getLanguage())) continue;
                if (v.getFeatures() != null && v.getFeatures().contains("notInstalled")) continue;
                String name = v.getName().toLowerCase(Locale.ROOT);
                if (name.contains("female")) continue;
                int score = 0;
                if (name.contains("male")) score += 10;
                for (String code : MALE_VOICE_CODES) {
                    if (name.contains(code)) { score += 8; break; }
                }
                if (score == 0) continue;
                if ("GB".equals(l.getCountry())) score += 2;
                if (!v.isNetworkConnectionRequired()) score += 1;
                if (score > bestScore) {
                    bestScore = score;
                    best = v;
                }
            }
            if (best != null) {
                tts.setVoice(best);
                return true;
            }
        } catch (Exception e) {
            // fall through
        }
        return false;
    }

    private void say(String text) {
        uiText("Jarvis", text);
        if (!ttsReady) {
            scheduleListen(500);
            return;
        }
        speaking = true;
        ui(ST_SPEAKING);
        stopListeningNow();
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis-" + System.nanoTime());

        // Safety net in case Android never tells us the speech finished.
        final int token = ++sayToken;
        handler.postDelayed(new Runnable() {
            public void run() {
                if (token == sayToken && speaking) {
                    speechDone.run();
                }
            }
        }, 6000L + text.length() * 120L);
    }

    // ------------------------------------------------------------------
    // Listening (speech to text)
    // ------------------------------------------------------------------

    private void createRecognizer() {
        destroyRecognizer();
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) { }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float rmsdB) { }
            @Override public void onBufferReceived(byte[] buffer) { }
            @Override public void onEndOfSpeech() { }
            @Override public void onPartialResults(Bundle partialResults) { }
            @Override public void onEvent(int eventType, Bundle params) { }

            @Override
            public void onError(int error) {
                listening = false;
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    alert("Jarvis needs permission",
                            "Open the Jarvis app and allow the microphone.");
                    stopSelf();
                    return;
                }
                if (error == SpeechRecognizer.ERROR_NO_MATCH
                        || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    scheduleListen(200);
                } else {
                    destroyRecognizer();
                    scheduleListen(1500);
                }
            }

            @Override
            public void onResults(Bundle results) {
                listening = false;
                ArrayList<String> list =
                        results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (list != null && !list.isEmpty()) {
                    handleSpeech(list.get(0));
                }
                if (!speaking) {
                    scheduleListen(200);
                }
            }
        });
    }

    private void destroyRecognizer() {
        listening = false;
        if (recognizer != null) {
            try { recognizer.cancel(); } catch (Exception e) { /* ignore */ }
            try { recognizer.destroy(); } catch (Exception e) { /* ignore */ }
            recognizer = null;
        }
    }

    private void stopListeningNow() {
        if (recognizer != null) {
            try { recognizer.cancel(); } catch (Exception e) { /* ignore */ }
        }
        listening = false;
    }

    private void scheduleListen(long delayMs) {
        handler.removeCallbacks(listenRunnable);
        handler.postDelayed(listenRunnable, delayMs);
    }

    private void listen() {
        if (!running || speaking || listening) {
            return;
        }
        try {
            if (recognizer == null) {
                createRecognizer();
            }
            listening = true;
            recognizer.startListening(recognizerIntent);
            ui(ST_LISTENING);
        } catch (Exception e) {
            listening = false;
            destroyRecognizer();
            scheduleListen(2000);
        }
    }

    // ------------------------------------------------------------------
    // Understanding what you said
    // ------------------------------------------------------------------

    private void handleSpeech(String raw) {
        uiText("Heard", raw);
        String text = raw.toLowerCase(Locale.ROOT).trim();

        boolean heardWake = false;
        for (String w : WAKE_WORDS) {
            int i = text.indexOf(w);
            if (i >= 0) {
                heardWake = true;
                text = (text.substring(0, i) + " " + text.substring(i + w.length())).trim();
                break;
            }
        }

        boolean awake = System.currentTimeMillis() < awakeUntil;
        if (!heardWake && !awake) {
            return; // not talking to Jarvis
        }

        text = text.replaceAll("^[,.!?\\s]+|[,.!?\\s]+$", "");
        text = text.replaceFirst("^(hey|hi|ok|okay)\\s+", "");
        text = text.replaceAll("^[,.!?\\s]+", "");

        if (text.isEmpty()) {
            awakeUntil = System.currentTimeMillis() + AWAKE_WINDOW_MS;
            say("Yes?");
            return;
        }

        awakeUntil = 0;
        ui(ST_THINKING);
        runCommand(text);
    }

    private void runCommand(String text) {
        Matcher m;

        // 1. Stop
        if (text.matches(".*\\b(goodbye|stop listening|shut down|exit)\\b.*")) {
            running = false;
            say("Goodbye.");
            handler.postDelayed(new Runnable() {
                public void run() { stopSelf(); }
            }, 2500);
            return;
        }

        // 2. Time
        if (text.contains("what time") || text.contains("time is it")) {
            say("It is " + new SimpleDateFormat("h:mm a", Locale.US).format(new Date()));
            return;
        }

        // 3. Hang up / answer calls
        if (text.matches(".*\\b(hang up|hangup|end the call|end call|cut the call|cut call|disconnect|reject)\\b.*")) {
            endCall();
            return;
        }
        boolean callWord = text.contains("call") || text.contains("phone");
        if ((text.startsWith("pick up") || text.startsWith("answer") || text.startsWith("accept"))
                && (callWord || text.split("\\s+").length <= 2)) {
            answerCall();
            return;
        }

        // 4. Play a song
        m = Pattern.compile("^(?:play|put on)\\s+(.+)$").matcher(text);
        if (m.matches()) {
            playSong(m.group(1));
            return;
        }

        // 5. Open an app
        m = Pattern.compile("^(?:open|launch|start)\\s+(.+)$").matcher(text);
        if (m.matches()) {
            openApp(m.group(1));
            return;
        }

        // 6. Call someone
        m = Pattern.compile("^(?:call|phone|dial)\\s+(.+)$").matcher(text);
        if (m.matches()) {
            callPerson(m.group(1));
            return;
        }

        // 7. Reminders, timers and alarms
        m = REMIND_AT.matcher(text);
        if (m.matches()) {
            setAlarm(m.group(1), m.group(2));
            return;
        }
        m = REMIND_IN.matcher(text);
        if (m.matches()) {
            setReminder(m.group(1), m.group(2), m.group(3));
            return;
        }
        m = REMIND_TO.matcher(text);
        if (m.matches()) {
            setReminder(m.group(2), m.group(3), m.group(1));
            return;
        }
        if (text.contains("alarm") || text.contains("wake me up")) {
            int idx = text.indexOf("alarm");
            if (idx < 0) idx = text.indexOf("wake me up");
            setAlarm(text.substring(idx), "Jarvis alarm");
            return;
        }

        // 8. Instagram followers
        if (text.contains("follower")) {
            handleFollowers(text);
            return;
        }

        // 9. Battery
        if (text.contains("battery")) {
            handleBattery(text);
            return;
        }

        // 10. Simple maths
        String answer = mathAnswer(text);
        if (answer != null) {
            say(answer);
            return;
        }

        say("Sorry, I do not know how to do that yet.");
    }

    // ------------------------------------------------------------------
    // Open an app
    // ------------------------------------------------------------------

    private String simplify(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private void openApp(String spoken) {
        String name = spoken.replaceFirst("^the\\s+", "").replaceFirst("\\s+app$", "").trim();
        String want = simplify(name);
        if (want.isEmpty()) {
            say("Which app?");
            return;
        }

        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);

        String bestPackage = null;
        String bestLabel = null;
        int bestScore = 0;
        for (ResolveInfo ri : apps) {
            String label = ri.loadLabel(pm).toString();
            String l = simplify(label);
            if (l.isEmpty()) continue;
            int score = 0;
            if (l.equals(want)) score = 3;
            else if (l.contains(want)) score = 2;
            else if (l.length() > 2 && want.contains(l)) score = 1;
            if (score > bestScore) {
                bestScore = score;
                bestPackage = ri.activityInfo.packageName;
                bestLabel = label;
            }
        }

        if (bestPackage == null) {
            say("I could not find an app called " + name);
            return;
        }

        Intent launch = pm.getLaunchIntentForPackage(bestPackage);
        if (launch == null) {
            say("I could not open " + bestLabel);
            return;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        say("Opening " + bestLabel);
        final Intent toStart = launch;
        handler.postDelayed(new Runnable() {
            public void run() {
                try {
                    startActivity(toStart);
                } catch (Exception e) {
                    say("I could not open it. Please allow Display over other apps in the Jarvis app.");
                }
            }
        }, 900);
    }

    // ------------------------------------------------------------------
    // Play a song
    // ------------------------------------------------------------------

    private void playSong(String spoken) {
        final String query = spoken.replaceFirst("^(the\\s+)?song\\s+", "")
                .replaceFirst("\\s+song$", "").trim();
        if (query.isEmpty()) {
            say("Which song?");
            return;
        }
        say("Playing " + query);

        handler.postDelayed(new Runnable() {
            public void run() {
                String[] musicApps = {
                        "com.google.android.apps.youtube.music",
                        "com.spotify.music",
                        "com.jio.media.jiobeats",
                        "com.gaana",
                        "com.amazon.mp3"};
                PackageManager pm = getPackageManager();
                for (String pkg : musicApps) {
                    if (pm.getLaunchIntentForPackage(pkg) == null) continue;
                    try {
                        Intent i = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
                        i.setPackage(pkg);
                        i.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*");
                        i.putExtra(SearchManager.QUERY, query);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                        return;
                    } catch (Exception e) {
                        // try the next app
                    }
                }
                try {
                    Intent i = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
                    i.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*");
                    i.putExtra(SearchManager.QUERY, query);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } catch (Exception e) {
                    try {
                        Intent web = new Intent(Intent.ACTION_VIEW, Uri.parse(
                                "https://www.youtube.com/results?search_query=" + Uri.encode(query + " song")));
                        web.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(web);
                    } catch (Exception e2) {
                        say("I could not open a music app.");
                    }
                }
            }
        }, 1200);
    }

    // ------------------------------------------------------------------
    // Calls: make, answer, hang up
    // ------------------------------------------------------------------

    private void callPerson(String spoken) {
        String who = spoken.replaceFirst("^(my|to)\\s+", "").trim();

        if (who.matches("[0-9 +\\-]+")) {
            placeCall(who.replace(" ", ""), who);
            return;
        }

        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            say("I need contacts permission. Open the Jarvis app and tap setup.");
            return;
        }

        String number = null;
        String label = null;
        Cursor c = null;
        try {
            c = getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER},
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                    new String[]{"%" + who + "%"},
                    null);
            if (c != null && c.moveToFirst()) {
                label = c.getString(0);
                number = c.getString(1);
            }
        } catch (Exception e) {
            // ignore, handled below
        } finally {
            if (c != null) c.close();
        }

        if (number == null) {
            say("I could not find " + who + " in your contacts.");
            return;
        }
        placeCall(number, label);
    }

    private void placeCall(String number, String label) {
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            say("I need phone permission. Open the Jarvis app and tap setup.");
            return;
        }
        say("Calling " + label);
        final Intent call = new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number)));
        call.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        handler.postDelayed(new Runnable() {
            public void run() {
                try {
                    startActivity(call);
                } catch (Exception e) {
                    say("I could not start the call.");
                }
            }
        }, 1800);
    }

    private void answerCall() {
        if (checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
            say("I need permission to answer calls. Open the Jarvis app and tap setup.");
            return;
        }
        try {
            TelecomManager tm = (TelecomManager) getSystemService(Context.TELECOM_SERVICE);
            tm.acceptRingingCall();
        } catch (Exception e) {
            say("I could not answer the call.");
        }
    }

    private void endCall() {
        if (checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
            say("I need permission to end calls. Open the Jarvis app and tap setup.");
            return;
        }
        try {
            TelecomManager tm = (TelecomManager) getSystemService(Context.TELECOM_SERVICE);
            if (Build.VERSION.SDK_INT >= 28) {
                tm.endCall();
            } else {
                say("Ending calls needs a newer Android version.");
            }
        } catch (Exception e) {
            say("I could not end the call.");
        }
    }

    // ------------------------------------------------------------------
    // Reminders, timers and alarms
    // ------------------------------------------------------------------

    private int parseNumber(String s) {
        switch (s) {
            case "a": case "an": case "one": return 1;
            case "two": return 2;
            case "three": return 3;
            case "four": return 4;
            case "five": return 5;
            case "six": return 6;
            case "seven": return 7;
            case "eight": return 8;
            case "nine": return 9;
            case "ten": return 10;
            default:
                try { return Integer.parseInt(s); } catch (Exception e) { return 1; }
        }
    }

    private void setReminder(String numberWord, String unit, String about) {
        int n = parseNumber(numberWord);
        long ms;
        String unitName;
        if (unit.startsWith("sec")) { ms = n * 1000L; unitName = "second"; }
        else if (unit.startsWith("min")) { ms = n * 60000L; unitName = "minute"; }
        else { ms = n * 3600000L; unitName = "hour"; }

        final String what = about == null ? "" : about.trim();
        final String message = what.isEmpty() ? "Your timer is done." : "Reminder: " + what;

        handler.postDelayed(new Runnable() {
            public void run() {
                alert("Jarvis reminder", message);
                say(message);
            }
        }, ms);

        say("Okay. I will remind you in " + n + " " + unitName + (n == 1 ? "" : "s")
                + (what.isEmpty() ? "." : " to " + what + "."));
    }

    /** Reads a time like "7 am", "7:30 pm" or "6 30" and returns {hour24, minute}, or null. */
    private int[] parseClock(String s) {
        Matcher m = Pattern.compile(
                "(\\d{1,2})(?:[:.\\s]?(\\d{2}))?\\s*(a\\.?\\s?m\\.?|p\\.?\\s?m\\.?)?").matcher(s);
        if (!m.find()) return null;
        int hour = Integer.parseInt(m.group(1));
        int min = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        String ap = m.group(3);
        if (hour > 23 || min > 59) return null;

        if (ap != null) {
            boolean pm = ap.startsWith("p");
            hour = hour % 12 + (pm ? 12 : 0);
        } else if (hour >= 1 && hour <= 12) {
            Calendar now = Calendar.getInstance();
            int nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
            int am = (hour % 12) * 60 + min;
            int pmm = am + 12 * 60;
            if (am > nowMin) hour = hour % 12;
            else if (pmm > nowMin) hour = hour % 12 + 12;
            else hour = hour % 12;
        }
        return new int[]{hour, min};
    }

    private void setAlarm(String timeText, String label) {
        int[] hm = parseClock(timeText);
        if (hm == null) {
            say("Which time? For example, set an alarm for 7 30 AM.");
            return;
        }
        try {
            Intent i = new Intent(AlarmClock.ACTION_SET_ALARM);
            i.putExtra(AlarmClock.EXTRA_HOUR, hm[0]);
            i.putExtra(AlarmClock.EXTRA_MINUTES, hm[1]);
            i.putExtra(AlarmClock.EXTRA_MESSAGE, label);
            i.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            int h12 = hm[0] % 12 == 0 ? 12 : hm[0] % 12;
            say("Alarm set for " + String.format(Locale.US, "%d:%02d %s",
                    h12, hm[1], hm[0] < 12 ? "AM" : "PM"));
        } catch (Exception e) {
            say("I could not set the alarm. Please allow Display over other apps in the Jarvis app.");
        }
    }

    // ------------------------------------------------------------------
    // Instagram followers (counts new-follower notifications)
    // ------------------------------------------------------------------

    private void handleFollowers(String text) {
        SharedPreferences sp = getSharedPreferences("jarvis", Context.MODE_PRIVATE);

        Matcher have = Pattern.compile(
                "(?:i have|i've got|i got|currently|now|have)\\s+(\\d+)\\s+followers").matcher(text);
        Matcher goal = Pattern.compile(
                "(?:reach|reaches|reached|get to|gets to|hit|cross|touch)\\s+(\\d+)").matcher(text);

        if (have.find()) {
            sp.edit().putInt("ig_count", Integer.parseInt(have.group(1))).apply();
        }
        if (goal.find()) {
            sp.edit().putInt("ig_goal", Integer.parseInt(goal.group(1))).apply();
        } else if (!have.find(0)) {
            Matcher any = Pattern.compile("(\\d+)\\s+followers").matcher(text);
            if (any.find()) sp.edit().putInt("ig_goal", Integer.parseInt(any.group(1))).apply();
        }

        int count = sp.getInt("ig_count", -1);
        int target = sp.getInt("ig_goal", -1);

        if (text.contains("how many")) {
            if (count < 0) say("I do not know yet. Tell me, I have 87 followers.");
            else say("I am counting " + count + " followers.");
            return;
        }
        if (target < 0) {
            say("Tell me your goal, for example: tell me when I reach 100 followers.");
            return;
        }
        if (count < 0) {
            say("Goal saved: " + target + " followers. Now tell me how many you have, "
                    + "for example: I have 87 followers.");
            return;
        }
        if (count >= target) {
            say("You already have " + count + " followers.");
            sp.edit().remove("ig_goal").apply();
            return;
        }
        say("Okay. You have " + count + ". I will tell you when you reach " + target + ".");
    }

    private static void followerGoalReached(final Context c, final int count) {
        final String msg = "Congratulations! You reached " + count + " followers on Instagram.";
        createChannels(c);
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        Notification n = new Notification.Builder(c, CH_ALERT)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Instagram goal reached")
                .setContentText(msg)
                .setAutoCancel(true)
                .build();
        nm.notify((int) (System.currentTimeMillis() % 100000), n);

        final JarvisService s = instance;
        if (s != null) {
            s.handler.post(new Runnable() {
                public void run() { s.say(msg); }
            });
        }
    }

    public static class FollowerListener extends NotificationListenerService {
        private static final HashMap<String, String> LAST_SEEN = new HashMap<String, String>();

        @Override
        public void onNotificationPosted(StatusBarNotification sbn) {
            try {
                if (!"com.instagram.android".equals(sbn.getPackageName())) return;
                Bundle ex = sbn.getNotification().extras;
                CharSequence title = ex.getCharSequence(Notification.EXTRA_TITLE);
                CharSequence body = ex.getCharSequence(Notification.EXTRA_TEXT);
                String all = ((title == null ? "" : title) + " " + (body == null ? "" : body))
                        .toLowerCase(Locale.ROOT);
                if (!all.contains("started following you")) return;

                String key = sbn.getKey();
                if (all.equals(LAST_SEEN.get(key))) return; // same notification updated
                LAST_SEEN.put(key, all);

                int add = 1;
                Matcher m = Pattern.compile("and (\\d+) others?").matcher(all);
                if (m.find()) add = 1 + Integer.parseInt(m.group(1));
                else if (all.contains(" and ")) add = 2;

                SharedPreferences sp = getSharedPreferences("jarvis", Context.MODE_PRIVATE);
                int count = sp.getInt("ig_count", -1);
                if (count < 0) return;
                count += add;
                sp.edit().putInt("ig_count", count).apply();

                int goal = sp.getInt("ig_goal", -1);
                if (goal > 0 && count >= goal) {
                    sp.edit().remove("ig_goal").apply();
                    followerGoalReached(getApplicationContext(), count);
                }
            } catch (Exception e) {
                // ignore
            }
        }
    }

    // ------------------------------------------------------------------
    // Battery
    // ------------------------------------------------------------------

    private int currentBattery() {
        Intent i = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) return -1;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        return level * 100 / scale;
    }

    private void handleBattery(String text) {
        boolean wantsAlert = text.contains("notify") || text.contains("alert")
                || text.contains("tell me when") || text.contains("let me know")
                || text.contains("remind");
        int level = currentBattery();

        if (!wantsAlert) {
            say("Your battery is at " + level + " percent.");
            return;
        }
        if (text.contains("low") || text.contains("below") || text.contains("drops")) {
            say("For now I can only watch for the battery going up, like when it is full.");
            return;
        }

        Matcher pm = Pattern.compile("(\\d+)\\s*(?:%|percent)").matcher(text);
        int target = pm.find() ? Integer.parseInt(pm.group(1)) : 100;
        if (target > 100) target = 100;
        if (target < 1) target = 1;

        if (level >= target) {
            say("Your battery is already at " + level + " percent.");
            return;
        }
        watchBattery(target);
        say("Okay. I will notify you when the battery reaches " + target + " percent.");
    }

    private void watchBattery(int target) {
        batteryTarget = target;
        if (batteryReceiver != null) return;

        batteryReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent i) {
                int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int pct = level * 100 / scale;
                int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                boolean full = status == BatteryManager.BATTERY_STATUS_FULL;
                if (batteryTarget > 0 && (pct >= batteryTarget || (batteryTarget == 100 && full))) {
                    batteryTarget = -1;
                    String msg = "Your battery is at " + pct + " percent.";
                    alert("Battery alert", msg);
                    say(msg);
                }
            }
        };
        IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(batteryReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(batteryReceiver, filter);
        }
    }

    // ------------------------------------------------------------------
    // Simple maths
    // ------------------------------------------------------------------

    private static final String[] NUMBER_WORDS = {
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen",
            "seventeen", "eighteen", "nineteen", "twenty"};

    private String expr = "";
    private int pos = 0;

    /** Returns a sentence to speak, or null if the text is not a maths question. */
    private String mathAnswer(String text) {
        String s = text.toLowerCase(Locale.ROOT);
        s = s.replaceAll("^(what is|what's|whats|how much is|calculate|compute|solve|tell me)\\s+", "");
        s = s.replace("?", "").replace(",", "").replace("=", "");
        s = s.replace("\u00d7", "*").replace("\u00f7", "/").replace("\u2212", "-");
        s = s.replaceAll("\\bplus\\b", "+");
        s = s.replaceAll("\\bminus\\b|\\bsubtract\\b", "-");
        s = s.replaceAll("\\bmultiplied by\\b|\\btimes\\b|\\binto\\b", "*");
        s = s.replaceAll("\\bdivided by\\b|\\bover\\b", "/");
        s = s.replaceAll("(?<=\\d)\\s*x\\s*(?=\\d)", "*");

        // The microphone often hears "two" as "to" or "too", and "four" as "for".
        if (s.matches(".*[+\\-*/].*")) {
            s = s.replaceAll("\\b(to|too)\\b", "2").replaceAll("\\bfor\\b", "4")
                    .replaceAll("\\bate\\b", "8");
        }
        for (int i = 0; i < NUMBER_WORDS.length; i++) {
            s = s.replaceAll("\\b" + NUMBER_WORDS[i] + "\\b", String.valueOf(i));
        }
        s = s.trim();

        Matcher pc = Pattern.compile(
                "^(\\d+(?:\\.\\d+)?)\\s*(?:%|percent)\\s+of\\s+(\\d+(?:\\.\\d+)?)$").matcher(s);
        if (pc.matches()) {
            double v = Double.parseDouble(pc.group(1)) / 100.0 * Double.parseDouble(pc.group(2));
            return "The answer is " + formatNumber(v);
        }
        Matcher sq = Pattern.compile("^(?:the )?square root of (\\d+(?:\\.\\d+)?)$").matcher(s);
        if (sq.matches()) {
            return "The answer is " + formatNumber(Math.sqrt(Double.parseDouble(sq.group(1))));
        }
        Matcher sd = Pattern.compile("^(\\d+(?:\\.\\d+)?) squared$").matcher(s);
        if (sd.matches()) {
            double v = Double.parseDouble(sd.group(1));
            return "The answer is " + formatNumber(v * v);
        }

        if (!s.matches("[0-9+\\-*/().\\s]+")) return null;
        if (!s.matches(".*\\d.*") || !s.matches(".*[+\\-*/].*")) return null;

        try {
            expr = s;
            pos = 0;
            double value = parseExpr();
            skipSpaces();
            if (pos != expr.length()) return null;
            return "The answer is " + formatNumber(value);
        } catch (ArithmeticException e) {
            return "You cannot divide by zero.";
        } catch (Exception e) {
            return null;
        }
    }

    private double parseExpr() {
        double v = parseTerm();
        while (true) {
            skipSpaces();
            if (matchChar('+')) v += parseTerm();
            else if (matchChar('-')) v -= parseTerm();
            else return v;
        }
    }

    private double parseTerm() {
        double v = parseFactor();
        while (true) {
            skipSpaces();
            if (matchChar('*')) {
                v *= parseFactor();
            } else if (matchChar('/')) {
                double d = parseFactor();
                if (d == 0) throw new ArithmeticException("divide by zero");
                v /= d;
            } else {
                return v;
            }
        }
    }

    private double parseFactor() {
        skipSpaces();
        if (matchChar('-')) return -parseFactor();
        if (matchChar('+')) return parseFactor();
        if (matchChar('(')) {
            double v = parseExpr();
            skipSpaces();
            if (!matchChar(')')) throw new IllegalArgumentException("missing bracket");
            return v;
        }
        int start = pos;
        while (pos < expr.length()
                && (Character.isDigit(expr.charAt(pos)) || expr.charAt(pos) == '.')) {
            pos++;
        }
        if (start == pos) throw new IllegalArgumentException("number expected");
        return Double.parseDouble(expr.substring(start, pos));
    }

    private void skipSpaces() {
        while (pos < expr.length() && Character.isWhitespace(expr.charAt(pos))) pos++;
    }

    private boolean matchChar(char c) {
        if (pos < expr.length() && expr.charAt(pos) == c) {
            pos++;
            return true;
        }
        return false;
    }

    private String formatNumber(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) {
            long l = (long) v;
            return l < 0 ? "minus " + (-l) : String.valueOf(l);
        }
        String t = String.format(Locale.US, "%.4f", Math.abs(v))
                .replaceAll("0+$", "").replaceAll("\\.$", "");
        return (v < 0 ? "minus " : "") + t;
    }

    // ------------------------------------------------------------------
    // Notifications
    // ------------------------------------------------------------------

    private void alert(String title, String body) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        Notification n = new Notification.Builder(this, CH_ALERT)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                .build();
        nm.notify(nextAlertId++, n);
    }
}

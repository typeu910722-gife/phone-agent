package com.yz.phoneagent;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** 手腳＋耳朵嘴巴＋主迴圈。開啟無障礙權限後常駐，畫面右側會有一顆麥克風按鈕。 */
public class AgentService extends AccessibilityService {
    static volatile AgentService instance;
    private static final StringBuilder LOG = new StringBuilder();
    private static final Pattern RISKY = Pattern.compile(
            "傳送|送出|發送|付款|支付|購買|下單|結帳|刪除|移除|清除|轉帳|匯款|確認訂單|"
                    + "\\b(send|pay|buy|purchase|delete|remove|transfer|checkout)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern YES = Pattern.compile("好|可以|確定|執行|要|對|是|ok|yes", Pattern.CASE_INSENSITIVE);
    private static final Pattern NO = Pattern.compile("不|否|取消|別|no", Pattern.CASE_INSENSITIVE);
    private static final int MAX_STEPS = 25, MAX_ELEMENTS = 140;

    private Handler main;
    private WindowManager wm;
    private LinearLayout panel;
    private TextView status;
    private TextView micBtn, yesBtn, noBtn;
    private WindowManager.LayoutParams overlayLp;
    private float downY;
    private int startY;
    private boolean dragging;
    private TextToSpeech tts;
    private volatile boolean ttsReady;
    private SpeechRecognizer recognizer;
    private volatile boolean running, stop;
    private volatile String lastPkg = "";
    private int utterance;
    private final LinkedBlockingQueue<String> heard = new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<String> spoken = new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<Boolean> confirmQ = new LinkedBlockingQueue<>();
    private final Map<String, String> apps = new LinkedHashMap<>(); // package -> 名稱

    private static final class El {
        int id; String label, cls, flags; AccessibilityNodeInfo node; Rect b;
    }

    private static final class TtsDone extends UtteranceProgressListener {
        private final LinkedBlockingQueue<String> q;
        TtsDone(LinkedBlockingQueue<String> q) { this.q = q; }
        @Override public void onStart(String id) {}
        @Override public void onDone(String id) { q.offer(id); }
        @Override public void onError(String id) { q.offer(id); }
    }

    private static final class Listener implements RecognitionListener {
        private final LinkedBlockingQueue<String> heard;
        Listener(LinkedBlockingQueue<String> q) { this.heard = q; }
        @Override public void onReadyForSpeech(Bundle b) {}
        @Override public void onBeginningOfSpeech() {}
        @Override public void onRmsChanged(float v) {}
        @Override public void onBufferReceived(byte[] b) {}
        @Override public void onEndOfSpeech() {}
        @Override public void onPartialResults(Bundle b) {}
        @Override public void onEvent(int t, Bundle b) {}
        @Override public void onError(int code) { log("語音辨識沒有結果（代碼 " + code + "）"); heard.offer(""); }
        @Override public void onResults(Bundle b) {
            ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            heard.offer(r == null || r.isEmpty() ? "" : r.get(0));
        }
    }

    // ---------- 紀錄 ----------
    static void log(String s) {
        synchronized (LOG) {
            LOG.append(new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date())).append(' ').append(s).append('\n');
            if (LOG.length() > 20000) LOG.delete(0, LOG.length() - 15000);
        }
    }

    static String logText() { synchronized (LOG) { return LOG.toString(); } }

    static void clearLog() { synchronized (LOG) { LOG.setLength(0); } }

    // ---------- 生命週期 ----------
    @Override protected void onServiceConnected() {
        instance = this;
        main = new Handler(Looper.getMainLooper());
        final UtteranceProgressListener done = new TtsDone(spoken);
        tts = new TextToSpeech(this, st -> {
            if (st != TextToSpeech.SUCCESS) { log("語音朗讀無法啟動，只會顯示文字"); return; }
            tts.setLanguage(Locale.TAIWAN);
            tts.setOnUtteranceProgressListener(done);
            ttsReady = true;
        });
        buildOverlay();
        log("無障礙服務已啟動");
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    @Override public boolean onUnbind(Intent intent) {
        instance = null;
        stop = true;
        try { if (panel != null) wm.removeView(panel); } catch (Exception ignored) {}
        if (tts != null) tts.shutdown();
        if (recognizer != null) recognizer.destroy();
        return super.onUnbind(intent);
    }

    // ---------- 懸浮面板 ----------
    private int dp(int v) { return Ui.dp(this, v); }

    private TextView pill(String text, int color, View.OnClickListener l) {
        TextView t = Ui.text(this, text, 15, Ui.TEXT, true);
        t.setPadding(dp(18), dp(10), dp(18), dp(10));
        t.setBackground(Ui.ripple(Ui.round(this, color, 22)));
        t.setElevation(dp(4));
        t.setVisibility(View.GONE);
        t.setOnClickListener(l);
        return t;
    }

    private void buildOverlay() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.END);
        panel.setPadding(dp(8), dp(8), dp(8), dp(8));
        panel.setClipToPadding(false);
        panel.setClipChildren(false);

        status = Ui.text(this, "", 14, Ui.TEXT, false);
        status.setBackground(Ui.outline(this, 0xF2191C23, Ui.LINE, 16));
        status.setPadding(dp(14), dp(10), dp(14), dp(10));
        status.setMaxWidth(dp(250));
        status.setLineSpacing(dp(2), 1);
        status.setElevation(dp(4));
        status.setVisibility(View.GONE);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sl.bottomMargin = dp(8);
        panel.addView(status, sl);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row.setClipChildren(false);
        yesBtn = pill("可以", Ui.OK, v -> confirmQ.offer(true));
        noBtn = pill("不要", Ui.BAD, v -> confirmQ.offer(false));
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        gap.rightMargin = dp(8);
        row.addView(yesBtn, gap);
        row.addView(noBtn, new LinearLayout.LayoutParams(gap));

        micBtn = Ui.text(this, "🎤", 22, Ui.TEXT, true);
        micBtn.setGravity(Gravity.CENTER);
        micBtn.setBackground(Ui.oval(Ui.ACCENT));
        micBtn.setElevation(dp(6));
        micBtn.setOnClickListener(v -> { if (running) { stop = true; setStatus("停止中…"); } else listenThenRun(); });
        micBtn.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downY = e.getRawY(); startY = overlayLp.y; dragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(e.getRawY() - downY) > dp(8)) dragging = true;
                    if (dragging) { overlayLp.y = startY + (int) (e.getRawY() - downY); wm.updateViewLayout(panel, overlayLp); }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (dragging) getSharedPreferences("cfg", MODE_PRIVATE).edit().putInt("overlay_y", overlayLp.y).apply();
                    else v.performClick();
                    return true;
                default:
                    return false;
            }
        });
        row.addView(micBtn, new LinearLayout.LayoutParams(dp(54), dp(54)));
        panel.addView(row);

        overlayLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        overlayLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        overlayLp.y = getSharedPreferences("cfg", MODE_PRIVATE).getInt("overlay_y", 0);
        wm.addView(panel, overlayLp);
    }

    /** 麥克風按鈕的三種樣子：待命（紫）、聆聽中（綠）、執行中（紅，按下可停止）。 */
    private void setMic(String icon, int color) {
        main.post(() -> { micBtn.setText(icon); micBtn.setBackground(Ui.oval(color)); });
    }

    private void setStatus(String s) {
        main.post(() -> {
            status.setText(s);
            status.setVisibility(s == null || s.isEmpty() ? View.GONE : View.VISIBLE);
        });
    }

    private void showConfirm(boolean on) {
        main.post(() -> { yesBtn.setVisibility(on ? View.VISIBLE : View.GONE); noBtn.setVisibility(on ? View.VISIBLE : View.GONE); });
    }

    // ---------- 嘴巴 ----------
    private void say(String text) {
        log("🤖 " + text);
        setStatus(text);
        if (!ttsReady) { sleep(1500); return; }
        spoken.clear();
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "u" + (++utterance));
        try { spoken.poll(60, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
    }

    // ---------- 耳朵 ----------
    private String listenBlocking() {
        heard.clear();
        main.post(this::startListening);
        try {
            String s = heard.poll(25, TimeUnit.SECONDS);
            return s == null ? "" : s.trim();
        } catch (InterruptedException e) { return ""; }
    }

    private void startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            log("沒有麥克風權限：請打開 Phone Agent App 按「授予麥克風權限」");
            heard.offer(""); return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            log("這支手機沒有可用的語音辨識服務（需要 Google App 的語音服務）");
            heard.offer(""); return;
        }
        try {
            if (recognizer != null) recognizer.destroy();
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new Listener(heard));
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-TW");
            i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
            recognizer.startListening(i);
        } catch (Exception e) {
            log("語音辨識啟動失敗：" + e);
            heard.offer("");
        }
    }

    void listenThenRun() {
        if (running) return;
        running = true;
        new Thread(() -> {
            setMic("🎤", Ui.OK);
            setStatus("請說話…");
            String goal = listenBlocking();
            if (goal.isEmpty()) {
                running = false;
                setMic("🎤", Ui.ACCENT);
                setStatus("沒聽到內容");
                main.postDelayed(() -> { if (!running) setStatus(""); }, 3000);
                return;
            }
            runTask(goal);
        }).start();
    }

    /** 從 App 畫面打字下指令時呼叫。 */
    void startTask(String goal) {
        if (running) return;
        running = true;
        new Thread(() -> runTask(goal)).start();
    }

    private boolean confirm(String question) {
        say(question + " 要執行嗎？");
        confirmQ.clear();
        showConfirm(true);
        new Thread(() -> {
            String a = listenBlocking();
            if (a.isEmpty()) return;
            if (NO.matcher(a).find()) confirmQ.offer(false);
            else if (YES.matcher(a).find()) confirmQ.offer(true);
        }).start();
        Boolean r = null;
        try { r = confirmQ.poll(30, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        showConfirm(false);
        log(r != null && r ? "使用者：同意" : "使用者：不同意（或沒有回應）");
        return r != null && r;
    }

    // ---------- 眼睛：讀畫面 ----------
    private List<El> readScreen() {
        List<El> out = new ArrayList<>();
        AccessibilityNodeInfo root = null;
        for (int i = 0; i < 3 && root == null; i++) {
            root = getRootInActiveWindow();
            if (root == null) sleep(500);
        }
        if (root == null) { lastPkg = ""; return out; }
        lastPkg = String.valueOf(root.getPackageName());
        walk(root, out, 0);
        return out;
    }

    private void walk(AccessibilityNodeInfo n, List<El> out, int depth) {
        if (n == null || out.size() >= MAX_ELEMENTS || depth > 40) return;
        if (n.isVisibleToUser()) {
            CharSequence t = n.getText() != null && n.getText().length() > 0 ? n.getText() : n.getContentDescription();
            String label = t == null ? "" : t.toString().trim().replace('\n', ' ');
            boolean clickable = n.isClickable(), editable = n.isEditable();
            if (n.isPassword()) label = "（密碼欄）";
            if (label.isEmpty() && clickable && !editable && n.getViewIdResourceName() != null) {
                String id = n.getViewIdResourceName();
                label = "(" + id.substring(id.lastIndexOf('/') + 1) + ")";
            }
            if (!label.isEmpty() || editable) {
                El e = new El();
                e.id = out.size();
                e.label = label.length() > 80 ? label.substring(0, 80) : label;
                String c = String.valueOf(n.getClassName());
                e.cls = c.substring(c.lastIndexOf('.') + 1);
                StringBuilder f = new StringBuilder();
                if (clickable) f.append("可點、");
                if (editable) f.append("輸入框、");
                if (n.isChecked()) f.append("已勾選、");
                if (editable && n.isFocused()) f.append("游標在此、");
                if (n.isScrollable()) f.append("可捲動、");
                e.flags = f.length() > 0 ? f.substring(0, f.length() - 1) : "";
                e.node = n;
                e.b = new Rect();
                n.getBoundsInScreen(e.b);
                out.add(e);
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) walk(n.getChild(i), out, depth + 1);
    }

    private String render(List<El> els) {
        StringBuilder sb = new StringBuilder("目前 App：").append(appName(lastPkg)).append('\n');
        for (El e : els) {
            sb.append('[').append(e.id).append("] ").append(e.cls).append(" \"").append(e.label).append('"');
            if (!e.flags.isEmpty()) sb.append('（').append(e.flags).append('）');
            sb.append('\n');
        }
        if (els.isEmpty()) sb.append("（讀不到畫面元件，可以 wait 後再試，或按 back/home）\n");
        return sb.toString();
    }

    private String appName(String pkg) {
        String n = apps.get(pkg);
        return n == null ? pkg : n + "（" + pkg + "）";
    }

    // ---------- 手腳 ----------
    private void gesture(float x1, float y1, float x2, float y2, long ms) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build(), null, null);
    }

    private void tap(El e, boolean longPress) {
        AccessibilityNodeInfo n = e.node;
        for (int i = 0; n != null && i < 6; i++, n = n.getParent()) {
            if (longPress ? n.isLongClickable() : n.isClickable()) {
                if (n.performAction(longPress ? AccessibilityNodeInfo.ACTION_LONG_CLICK : AccessibilityNodeInfo.ACTION_CLICK)) return;
                break;
            }
        }
        float x = e.b.exactCenterX(), y = e.b.exactCenterY();
        gesture(x, y, x + 1, y + 1, longPress ? 800 : 60);
    }

    private String type(String text, El target) {
        AccessibilityNodeInfo f = target != null ? target.node : null;
        if (f == null || !f.isEditable()) {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            f = root == null ? null : root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        }
        if (f == null) return "找不到輸入框，請先 tap 輸入框";
        if (f.isPassword()) return "這是密碼欄，不能代為輸入，請用 ask 請使用者自己輸入";
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        return f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b) ? "已輸入" : "輸入失敗";
    }

    private void swipe(String dir) {
        DisplayMetrics m = getResources().getDisplayMetrics();
        float w = m.widthPixels, h = m.heightPixels, cx = w / 2, cy = h / 2;
        switch (dir == null ? "up" : dir) {
            case "down": gesture(cx, h * .3f, cx, h * .7f, 300); break;
            case "left": gesture(w * .8f, cy, w * .2f, cy, 300); break;
            case "right": gesture(w * .2f, cy, w * .8f, cy, 300); break;
            default: gesture(cx, h * .7f, cx, h * .3f, 300);
        }
    }

    private String key(String name) {
        switch (name == null ? "" : name) {
            case "back": performGlobalAction(GLOBAL_ACTION_BACK); return "ok";
            case "home": performGlobalAction(GLOBAL_ACTION_HOME); return "ok";
            case "recent": performGlobalAction(GLOBAL_ACTION_RECENTS); return "ok";
            case "enter":
                AccessibilityNodeInfo root = getRootInActiveWindow();
                AccessibilityNodeInfo f = root == null ? null : root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (f != null && Build.VERSION.SDK_INT >= 30
                        && f.performAction(android.R.id.accessibilityActionImeEnter)) return "ok";
                return "無法按 Enter，請改點畫面上的搜尋或確認按鈕";
            default: return "不支援的按鍵";
        }
    }

    private void loadApps() {
        apps.clear();
        PackageManager pm = getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo r : pm.queryIntentActivities(i, 0)) {
            String pkg = r.activityInfo.packageName;
            if (!pkg.equals(getPackageName())) apps.put(pkg, String.valueOf(r.loadLabel(pm)));
        }
    }

    private String openApp(String pkg, String name) {
        PackageManager pm = getPackageManager();
        Intent li = pkg == null || pkg.isEmpty() ? null : pm.getLaunchIntentForPackage(pkg);
        if (li == null) {
            String want = (name == null || name.isEmpty() ? String.valueOf(pkg) : name).toLowerCase(Locale.ROOT);
            for (Map.Entry<String, String> e : apps.entrySet()) {
                if (e.getValue().toLowerCase(Locale.ROOT).contains(want)) { li = pm.getLaunchIntentForPackage(e.getKey()); break; }
            }
        }
        if (li == null) return "找不到這個 App";
        li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(li); return "已開啟"; } catch (Exception e) { return "開啟失敗：" + e.getMessage(); }
    }

    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) {} }

    // ---------- 主迴圈 ----------
    private String systemPrompt() {
        StringBuilder a = new StringBuilder();
        for (Map.Entry<String, String> e : apps.entrySet()) a.append(e.getValue()).append(" = ").append(e.getKey()).append('\n');
        return "你是一支 Android 手機的操作代理人。使用者用語音下指令，你一次回一個動作來操作手機，直到完成。\n\n"
                + "每一輪你會收到：目標、之前做過的步驟、目前畫面的元件清單（每個元件有編號）。\n"
                + "只回一個 JSON 物件，不要有其他文字：\n"
                + "{\"thought\":\"簡短說明為什麼\",\"action\":\"<動作>\", ...參數, \"risky\":false}\n\n"
                + "可用動作：\n"
                + "- {\"action\":\"tap\",\"id\":3}  點擊編號 3 的元件\n"
                + "- {\"action\":\"long_press\",\"id\":3}  長按\n"
                + "- {\"action\":\"type\",\"id\":5,\"text\":\"文字\"}  把輸入框 5 的內容設為這段文字（省略 id 則用游標所在的輸入框）\n"
                + "- {\"action\":\"swipe\",\"direction\":\"up\"}  滑動畫面：up=往下看更多內容，down，left，right\n"
                + "- {\"action\":\"key\",\"name\":\"back\"}  按鍵：back / home / recent / enter\n"
                + "- {\"action\":\"open_app\",\"package\":\"com.x\"}  開啟 App（套件名稱從下方清單選）\n"
                + "- {\"action\":\"wait\",\"seconds\":2}  等畫面載入\n"
                + "- {\"action\":\"ask\",\"question\":\"…\"}  資訊不足時問使用者\n"
                + "- {\"action\":\"done\",\"say\":\"…\"}  完成，用一兩句口語中文回報結果（會被唸出來）\n\n"
                + "規則：\n"
                + "1. 傳訊息給別人、付款、購買、刪除資料、登入帳號這類動作，把 risky 設為 true。\n"
                + "2. 不要輸入密碼、信用卡或銀行帳號；遇到就用 ask 請使用者自己操作。\n"
                + "3. 畫面沒變或連續失敗兩次，就換方法；真的做不到就 done 並說明原因。\n"
                + "4. 回報要根據畫面上實際看到的內容，不要編造。\n\n"
                + "現在時間：" + new SimpleDateFormat("yyyy-MM-dd EEEE HH:mm", Locale.TAIWAN).format(new Date()) + "\n"
                + "手機上的 App（名稱 = 套件）：\n" + a;
    }

    static JSONObject parseAction(String text) {
        if (text == null) return null;
        text = text.replaceAll("(?s)<think>.*?</think>", "");
        int start = text.indexOf('{');
        while (start != -1) {
            int depth = 0;
            for (int i = start; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '{') depth++;
                else if (c == '}' && --depth == 0) {
                    try {
                        JSONObject o = new JSONObject(text.substring(start, i + 1));
                        if (o.has("action")) return o;
                    } catch (Exception ignored) {}
                    break;
                }
            }
            start = text.indexOf('{', start + 1);
        }
        return null;
    }

    private static String params(JSONObject act) {
        StringBuilder sb = new StringBuilder();
        for (Iterator<String> it = act.keys(); it.hasNext(); ) {
            String k = it.next();
            if (k.equals("action") || k.equals("thought") || k.equals("risky")) continue;
            sb.append(' ').append(k).append('=').append(act.opt(k));
        }
        return sb.toString();
    }

    private void runTask(String goal) {
        running = true;
        stop = false;
        setMic("■", Ui.BAD);
        log("🗣 " + goal);
        try {
            loop(goal);
        } catch (Exception e) {
            say("發生錯誤：" + e.getMessage());
        } finally {
            running = false;
            showConfirm(false);
            setMic("🎤", Ui.ACCENT);
            main.postDelayed(() -> { if (!running) setStatus(""); }, 8000);
        }
    }

    private void loop(String goal) throws Exception {
        SharedPreferences p = getSharedPreferences("cfg", MODE_PRIVATE);
        String brain = p.getString("brain", "nvidia");
        loadApps();
        String system = systemPrompt();
        List<String> hist = new ArrayList<>();
        int bad = 0;
        readScreen();
        if (getPackageName().equals(lastPkg)) { performGlobalAction(GLOBAL_ACTION_HOME); sleep(1200); }
        for (int step = 1; step <= MAX_STEPS; step++) {
            if (stop) { say("已停止。"); return; }
            setStatus("第 " + step + " 步：思考中…");
            List<El> els = readScreen();
            StringBuilder h = new StringBuilder();
            for (int i = Math.max(0, hist.size() - 12); i < hist.size(); i++) h.append(hist.get(i)).append('\n');
            String user = "目標：" + goal + "\n\n已做過的步驟：\n" + (h.length() == 0 ? "（無）\n" : h)
                    + "\n目前畫面：\n" + render(els) + "\n請回下一個動作的 JSON。";
            JSONObject act;
            try {
                act = parseAction(Brain.chat(p, brain, system, user));
            } catch (Exception e) {
                say("模型連線失敗：" + e.getMessage());
                return;
            }
            if (stop) { say("已停止。"); return; }
            if (act == null) {
                hist.add(step + ". （回覆不是合法 JSON，請只回 JSON）");
                if (++bad >= 3) { say("模型一直沒有回出正確的格式，我先停下來。可以換一個模型再試。"); return; }
                continue;
            }
            String a = act.optString("action");
            boolean risky = act.optBoolean("risky", false);
            log("[" + step + "] " + a + params(act) + " — " + act.optString("thought"));
            setStatus("第 " + step + " 步：" + a + params(act));
            String result = "ok";
            El target = null;
            if (act.has("id")) {
                int id = act.optInt("id", -1);
                if (id >= 0 && id < els.size()) target = els.get(id);
            }
            switch (a) {
                case "done":
                    say(act.optString("say", "完成了。"));
                    return;
                case "ask": {
                    say(act.optString("question", "需要更多資訊。"));
                    String ans = listenBlocking();
                    log("🗣 " + ans);
                    result = "使用者回答：" + (ans.isEmpty() ? "（沒有回答）" : ans);
                    break;
                }
                case "tap":
                case "long_press":
                    if (target == null) result = "沒有這個編號";
                    else if ((risky || RISKY.matcher(target.label).find()) && !confirm("我準備點「" + target.label + "」。"))
                        result = "使用者不同意這個動作";
                    else { tap(target, a.equals("long_press")); result = "已點「" + target.label + "」"; }
                    break;
                case "type":
                    result = type(act.optString("text"), target);
                    break;
                case "swipe":
                    swipe(act.optString("direction", "up"));
                    break;
                case "key":
                    if ("enter".equals(act.optString("name")) && risky && !confirm("我準備按下送出。")) result = "使用者不同意這個動作";
                    else result = key(act.optString("name"));
                    break;
                case "open_app":
                    result = openApp(act.optString("package"), act.optString("name"));
                    break;
                case "wait":
                    sleep((long) (Math.min(Math.max(act.optDouble("seconds", 2), 0.5), 10) * 1000));
                    break;
                default:
                    result = "不認識的動作";
            }
            hist.add(step + ". " + a + params(act) + " → " + result);
            sleep(1200);
        }
        say("步驟用完了還沒做完，我先停下來。");
    }
}

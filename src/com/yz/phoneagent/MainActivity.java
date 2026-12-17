package com.yz.phoneagent;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 主畫面：狀態、下指令、選大腦、看紀錄。 */
public class MainActivity extends Activity {
    private static final String[] EXAMPLES = {
            "打開行事曆，看下個禮拜有什麼",
            "打開時鐘，設一個明天早上七點的鬧鐘",
            "打開設定，告訴我現在電池還剩多少",
    };

    private SharedPreferences p;
    private String sel;
    private EditText url, model, key, cmd;
    private TextView log, a11yText, micText, brainText, a11yBtn, micBtn;
    private View a11yDot, micDot, brainDot;
    private final TextView[] chips = new TextView[Brain.NAMES.length];
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;

    private void tick() { refresh(); h.postDelayed(tick, 1000); }

    private int dp(float v) { return Ui.dp(this, v); }

    // ---------- 版面小工具 ----------
    private LinearLayout.LayoutParams lp(int w, int h, float weight, int top) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, h, weight);
        l.topMargin = dp(top);
        return l;
    }

    private static final int MATCH = LinearLayout.LayoutParams.MATCH_PARENT, WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;

    private LinearLayout card(LinearLayout root, String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.round(this, Ui.CARD, 20));
        c.setPadding(dp(18), dp(16), dp(18), dp(18));
        root.addView(c, lp(MATCH, WRAP, 0, 14));
        if (title != null) c.addView(Ui.text(this, title, 17, Ui.TEXT, true));
        return c;
    }

    private LinearLayout row(LinearLayout parent, int top) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(r, lp(MATCH, WRAP, 0, top));
        return r;
    }

    private EditText field(LinearLayout parent, String label, String hint) {
        TextView l = Ui.text(this, label, 12, Ui.SUB, false);
        parent.addView(l, lp(MATCH, WRAP, 0, 12));
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTextSize(15);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.HINT);
        e.setBackground(Ui.outline(this, Ui.FIELD, Ui.LINE, 12));
        e.setPadding(dp(12), dp(11), dp(12), dp(11));
        parent.addView(e, lp(MATCH, WRAP, 0, 5));
        return e;
    }

    /** 一列狀態：圓點＋說明＋（需要時才出現的）動作按鈕。回傳 {dot, text, button}。 */
    private View[] statusRow(LinearLayout parent, String action, View.OnClickListener l) {
        LinearLayout r = row(parent, 12);
        View dot = new View(this);
        LinearLayout.LayoutParams d = new LinearLayout.LayoutParams(dp(10), dp(10));
        d.rightMargin = dp(12);
        r.addView(dot, d);
        TextView t = Ui.text(this, "", 15, Ui.TEXT, false);
        r.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1));
        TextView b = Ui.text(this, action == null ? "" : action, 13, Ui.TEXT, true);
        b.setPadding(dp(14), dp(7), dp(14), dp(7));
        b.setBackground(Ui.ripple(Ui.round(this, Ui.ACCENT, 20)));
        b.setVisibility(View.GONE);
        if (l != null) b.setOnClickListener(l);
        r.addView(b);
        return new View[]{dot, t, b};
    }

    // ---------- 畫面 ----------
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        p = getSharedPreferences("cfg", MODE_PRIVATE);
        sel = p.getString("brain", "nvidia");
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        sv.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(28), dp(18), dp(28));
        sv.addView(root);
        setContentView(sv);

        root.addView(Ui.text(this, "Phone Agent", 30, Ui.TEXT, true));
        root.addView(Ui.text(this, "說一句話，讓 AI 幫你操作這支手機", 14, Ui.SUB, false), lp(MATCH, WRAP, 0, 4));

        // 狀態
        LinearLayout st = card(root, "狀態");
        View[] a = statusRow(st, "去開啟", v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        a11yDot = a[0]; a11yText = (TextView) a[1]; a11yBtn = (TextView) a[2];
        View[] m = statusRow(st, "授權", v -> requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1));
        micDot = m[0]; micText = (TextView) m[1]; micBtn = (TextView) m[2];
        View[] b = statusRow(st, null, null);
        brainDot = b[0]; brainText = (TextView) b[1];

        // 下指令
        LinearLayout c = card(root, "下指令");
        cmd = field(c, "在任何畫面按右側的麥克風也可以直接說", "想請它做什麼？");
        cmd.setSingleLine(false);
        cmd.setMinLines(2);
        cmd.setGravity(Gravity.TOP);
        LinearLayout act = row(c, 12);
        TextView go = Ui.button(this, "執行", Ui.ACCENT, Ui.TEXT);
        go.setOnClickListener(v -> runTyped());
        act.addView(go, new LinearLayout.LayoutParams(0, WRAP, 1));
        TextView speak = Ui.ghost(this, "🎤 用說的");
        speak.setOnClickListener(v -> { AgentService s = service(); if (s != null) { save(false); s.listenThenRun(); } });
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(WRAP, WRAP);
        sl.leftMargin = dp(10);
        act.addView(speak, sl);
        c.addView(Ui.text(this, "試試看", 12, Ui.SUB, false), lp(MATCH, WRAP, 0, 16));
        for (String ex : EXAMPLES) {
            TextView t = Ui.text(this, ex, 14, Ui.TEXT, false);
            t.setPadding(dp(12), dp(10), dp(12), dp(10));
            t.setBackground(Ui.ripple(Ui.outline(this, Ui.FIELD, Ui.LINE, 12)));
            t.setOnClickListener(v -> { cmd.setText(ex); cmd.setSelection(ex.length()); });
            c.addView(t, lp(MATCH, WRAP, 0, 8));
        }

        // 大腦
        LinearLayout br = card(root, "大腦");
        br.addView(Ui.text(this, "選一個 AI 模型服務來思考。之後想換，點一下就能切換。", 13, Ui.SUB, false), lp(MATCH, WRAP, 0, 4));
        LinearLayout chipRow = row(br, 12);
        for (int i = 0; i < Brain.NAMES.length; i++) {
            final String name = Brain.NAMES[i];
            TextView chip = Ui.text(this, Brain.LABELS[i], 14, Ui.TEXT, true);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(0, dp(10), 0, dp(10));
            chip.setOnClickListener(v -> pick(name));
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, WRAP, 1);
            if (i > 0) cl.leftMargin = dp(8);
            chipRow.addView(chip, cl);
            chips[i] = chip;
        }
        key = field(br, "API 金鑰（只存在這支手機）", "貼上金鑰");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        model = field(br, "模型名稱", "按下方「選擇模型」可從清單挑");
        url = field(br, "端點網址（通常不用改）", "https://…/v1");
        LinearLayout bb = row(br, 14);
        TextView pickM = Ui.ghost(this, "選擇模型");
        pickM.setOnClickListener(v -> pickModel());
        bb.addView(pickM, new LinearLayout.LayoutParams(0, WRAP, 1));
        TextView test = Ui.ghost(this, "測試連線");
        test.setOnClickListener(v -> testBrain());
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, WRAP, 1);
        tl.leftMargin = dp(10);
        bb.addView(test, tl);
        TextView sv2 = Ui.button(this, "儲存", Ui.ACCENT, Ui.TEXT);
        sv2.setOnClickListener(v -> save(true));
        br.addView(sv2, lp(MATCH, WRAP, 0, 10));
        br.addView(Ui.text(this, "提醒：執行任務時，畫面上的文字會傳給你選的模型服務。", 12, Ui.SUB, false), lp(MATCH, WRAP, 0, 12));

        // 紀錄
        LinearLayout lg = card(root, null);
        LinearLayout head = row(lg, 0);
        head.addView(Ui.text(this, "紀錄", 17, Ui.TEXT, true), new LinearLayout.LayoutParams(0, WRAP, 1));
        TextView clear = Ui.text(this, "清除", 13, Ui.SUB, false);
        clear.setPadding(dp(10), dp(6), dp(10), dp(6));
        clear.setOnClickListener(v -> { AgentService.clearLog(); refresh(); });
        head.addView(clear);
        log = Ui.text(this, "", 12, Ui.SUB, false);
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextIsSelectable(true);
        log.setLineSpacing(dp(2), 1);
        lg.addView(log, lp(MATCH, WRAP, 0, 10));

        root.addView(Ui.text(this, "Phone Agent 0.3 · 開源專案", 12, Ui.HINT, false), lp(MATCH, WRAP, 0, 18));
        load();
        refresh();
    }

    // ---------- 大腦設定 ----------
    private void pick(String name) {
        if (name.equals(sel)) return;
        store();
        sel = name;
        p.edit().putString("brain", sel).apply();
        load();
        refresh();
    }

    private void load() {
        url.setText(Brain.url(p, sel));
        model.setText(Brain.model(p, sel));
        key.setText(Brain.key(p, sel));
        for (int i = 0; i < chips.length; i++) {
            boolean on = Brain.NAMES[i].equals(sel);
            chips[i].setBackground(Ui.ripple(on ? Ui.round(this, Ui.ACCENT, 12) : Ui.outline(this, Ui.FIELD, Ui.LINE, 12)));
            chips[i].setTextColor(on ? Ui.TEXT : Ui.SUB);
        }
    }

    private void store() {
        p.edit().putString("brain", sel)
                .putString("url_" + sel, url.getText().toString().trim())
                .putString("model_" + sel, model.getText().toString().trim())
                .putString("key_" + sel, key.getText().toString().trim())
                .apply();
    }

    private void save(boolean announce) {
        store();
        if (announce) toast("已儲存");
        refresh();
    }

    private void pickModel() {
        save(false);
        final String b = sel;
        toast("讀取模型清單中…");
        new Thread(() -> {
            try {
                final String[] items = Brain.models(p, b).toArray(new String[0]);
                h.post(() -> {
                    if (isFinishing()) return;
                    new AlertDialog.Builder(this).setTitle("選擇模型（" + items.length + " 個）")
                            .setItems(items, (d, i) -> { model.setText(items[i]); save(true); }).show();
                });
            } catch (Exception e) {
                final String msg = String.valueOf(e.getMessage());
                h.post(() -> dialog("讀取失敗", msg));
            }
        }).start();
    }

    private void testBrain() {
        save(false);
        final String b = sel;
        toast("測試中…");
        new Thread(() -> {
            final String r = Brain.test(p, b);
            AgentService.log("連線測試\n" + r);
            h.post(() -> dialog("連線測試", r));
        }).start();
    }

    // ---------- 動作 ----------
    private AgentService service() {
        AgentService s = AgentService.instance;
        if (s == null) toast("請先在上方「狀態」開啟無障礙服務");
        return s;
    }

    private void runTyped() {
        String g = cmd.getText().toString().trim();
        if (g.isEmpty()) { toast("先輸入想請它做的事"); return; }
        AgentService s = service();
        if (s == null) return;
        save(false);
        s.startTask(g);
    }

    private void dialog(String title, String msg) {
        if (isFinishing()) return;
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("好", null).show();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private void refresh() {
        boolean a11y = AgentService.instance != null;
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        boolean hasKey = !Brain.key(p, sel).isEmpty();
        a11yDot.setBackground(Ui.oval(a11y ? Ui.OK : Ui.BAD));
        a11yText.setText(a11y ? "無障礙服務已開啟" : "無障礙服務未開啟");
        a11yBtn.setVisibility(a11y ? View.GONE : View.VISIBLE);
        micDot.setBackground(Ui.oval(mic ? Ui.OK : Ui.BAD));
        micText.setText(mic ? "麥克風已授權" : "麥克風尚未授權");
        micBtn.setVisibility(mic ? View.GONE : View.VISIBLE);
        brainDot.setBackground(Ui.oval(hasKey ? Ui.OK : Ui.WARN));
        String label = Brain.label(sel);
        brainText.setText(hasKey ? "大腦：" + label + " · " + Brain.model(p, sel) : "大腦：" + label + "（尚未填金鑰）");
        String t = AgentService.logText();
        if (t.length() > 6000) t = t.substring(t.length() - 6000);
        if (t.isEmpty()) t = "還沒有紀錄。";
        if (!t.contentEquals(log.getText())) log.setText(t);
    }

    @Override protected void onResume() { super.onResume(); h.post(tick); }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); store(); }
}

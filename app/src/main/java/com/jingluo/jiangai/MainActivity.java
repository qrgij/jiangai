package com.jingluo.jiangai;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

public class MainActivity extends Activity {

    private static final String PKG = "com.jingluo.jiangai";
    private static final String TOOL = "/data/local/tmp/jian_gai_memtol";
    private static final String STATE = "/data/local/tmp/jian_gai_state.jgs";
    private static final int AUTO_OPEN = 12;
    private static final int PER_GAMES = 8;
    private static final int PER_RES = 6;
    private static final int MAX_GAMES = 120;
    private static final int MAX_LOCKS = 16;

    /* 0 三步页，1 选游戏页，2 结果页，3 改写页 */
    private int screen = 0;
    private boolean busy = false;
    private boolean toolReady = false;
    private boolean toolPreparing = false;

    private String targetPkg = "";
    private int targetPid = 0;

    /* 0 i32, 1 f32, 2 i64, 3 f64 */
    private int typeIndex = 0;
    private int condIndex = 0;
    private String inputBuf = "";

    private boolean hasScan = false;
    private int candCount = 0;
    private boolean candTrunc = false;
    private String mainStatus = "";

    private String[] gamePkgs = new String[MAX_GAMES];
    private int[] gamePids = new int[MAX_GAMES];
    private int gameN = 0;
    private int gamePage = 0;

    private int resPage = 0;
    private int resTotal = 0;
    private String[] resAddr = new String[PER_RES];
    private String[] resVal = new String[PER_RES];

    private String editAddr = "";
    private String editVal = "";
    private String editStatus = "";

    private String[] lockAddr = new String[MAX_LOCKS];
    private int[] lockType = new int[MAX_LOCKS];
    private String[] lockVal = new String[MAX_LOCKS];
    private java.lang.Process[] lockProc = new java.lang.Process[MAX_LOCKS];
    private int lockN = 0;

    private TextView statusText;
    private Button[] typeBtns = new Button[6];
    private Button btnAction;
    private Button btnShow;

    private <T extends View> T find(int id) {
        return (T) this.findViewById(id);
    }

    /* ---------------------------------------------------------------- */
    /* 生命周期                                                          */
    /* ---------------------------------------------------------------- */

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mainStatus = getString(R.string.status_idle);
        enterMain();
    }

    @Override
    protected void onDestroy() {
        killAllLocks();
        super.onDestroy();
    }

    /* ---------------------------------------------------------------- */
    /* 通用小工具：字符串与 shell                                         */
    /* ---------------------------------------------------------------- */

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    private static String[] linesOf(String s) {
        if (s == null) return new String[0];
        String[] tmp = new String[1200];
        int n = 0;
        int L = s.length();
        int st = 0;
        for (int i = 0; i <= L; i++) {
            char c = i < L ? s.charAt(i) : '\n';
            if (i == L || c == '\n') {
                if (n < tmp.length) tmp[n++] = s.substring(st, i);
                st = i + 1;
            }
        }
        String[] r = new String[n];
        for (int i = 0; i < n; i++) r[i] = tmp[i];
        return r;
    }

    private static String[] boxes(String line) {
        String[] tmp = new String[40];
        int n = 0;
        int L = line.length();
        int i = 0;
        while (i < L) {
            while (i < L && isSpace(line.charAt(i))) i++;
            if (i >= L) break;
            int st = i;
            while (i < L && !isSpace(line.charAt(i))) i++;
            if (n < tmp.length) tmp[n++] = line.substring(st, i);
        }
        String[] r = new String[n];
        for (int k = 0; k < n; k++) r[k] = tmp[k];
        return r;
    }

    private static String[] bars(String line, char sep) {
        String[] tmp = new String[16];
        int n = 0;
        int L = line == null ? 0 : line.length();
        int st = 0;
        for (int i = 0; i <= L; i++) {
            char c = i < L ? line.charAt(i) : sep;
            if (i == L || c == sep) {
                if (n < tmp.length) tmp[n++] = line.substring(st, i);
                st = i + 1;
            }
        }
        String[] r = new String[n];
        for (int k = 0; k < n; k++) r[k] = tmp[k];
        return r;
    }

    private static String lineWithPrefix(String out, String prefix) {
        String[] ls = linesOf(out);
        for (int i = 0; i < ls.length; i++) {
            String ln = ls[i].trim();
            if (ln.startsWith(prefix)) return ln;
        }
        return null;
    }

    private static int toInt(String s) {
        if (s == null) return 0;
        int v = 0;
        int i = 0;
        int L = s.length();
        boolean neg = false;
        if (L > 0 && s.charAt(0) == '-') {
            neg = true;
            i = 1;
        }
        for (; i < L; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') break;
            v = v * 10 + (c - '0');
        }
        return neg ? -v : v;
    }

    private static String brief(String s) {
        if (s == null) return "";
        String t = s.trim();
        t = t.replace('\n', ' ');
        if (t.length() > 72) t = t.substring(0, 72);
        return t;
    }

    private String runProc(String[] argv) {
        try {
            java.lang.Process p = java.lang.Runtime.getRuntime().exec(argv);
            java.io.InputStream in = p.getInputStream();
            byte[] buf = new byte[8192];
            String out = "";
            int n;
            while ((n = in.read(buf)) > 0) {
                if (n > buf.length) break;
                out = out.concat(new String(buf, 0, n));
            }
            p.waitFor();
            return out;
        } catch (java.lang.Exception e) {
            return "EX|proc";
        }
    }

    private String sh(String cmd) {
        return runProc(new String[]{"/system/bin/su", "-c", cmd + " 2>&1"});
    }

    private String shPlain(String cmd) {
        return runProc(new String[]{"/system/bin/sh", "-c", cmd + " 2>&1"});
    }

    private static boolean looksLikePs(String out) {
        return out != null && out.indexOf("PID") >= 0;
    }

    private String errText(String out) {
        String e = lineWithPrefix(out, "ERR|");
        if (e == null) e = lineWithPrefix(out, "EX|");
        if (e == null) e = brief(out);
        if (e == null || e.length() == 0) e = getString(R.string.status_tool_fail);
        return e;
    }

    /* ---------------------------------------------------------------- */
    /* 内嵌工具释放                                                      */
    /* ---------------------------------------------------------------- */

    private static byte[] b64dec(String s) {
        int L = s.length();
        byte[] out = new byte[(L / 4) * 3 + 4];
        int oi = 0;
        int accum = 0;
        int bits = 0;
        for (int i = 0; i < L; i++) {
            char c = s.charAt(i);
            int v;
            if (c >= 'A' && c <= 'Z') v = c - 'A';
            else if (c >= 'a' && c <= 'z') v = c - 'a' + 26;
            else if (c >= '0' && c <= '9') v = c - '0' + 52;
            else if (c == '+') v = 62;
            else if (c == '/') v = 63;
            else if (c == '=') break;
            else continue;
            accum = (accum << 6) | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out[oi++] = (byte)((accum >> bits) & 0xff);
            }
        }
        byte[] r = new byte[oi];
        for (int i = 0; i < oi; i++) r[i] = out[i];
        return r;
    }

    private boolean prepareToolSync() {
        try {
            java.io.File dir = getFilesDir();
            java.io.File f = new java.io.File(dir, "memtol.elf");
            java.io.FileOutputStream fo = new java.io.FileOutputStream(f, false);
            String[] chunks = MemPayload.P;
            for (int i = 0; i < chunks.length; i++) {
                byte[] d = b64dec(chunks[i]);
                if (d != null && d.length > 0) fo.write(d, 0, d.length);
            }
            fo.close();
            String path = f.getAbsolutePath();
            String out = sh("mkdir -p /data/local/tmp; cp '" + path + "' " + TOOL
                + "; chmod 755 " + TOOL + "; " + TOOL + " version");
            return out != null && out.indexOf("JG-MEMTOL") >= 0;
        } catch (java.lang.Exception e) {
            return false;
        }
    }

    private void withTool(Runnable action) {
        if (toolReady) {
            action.run();
            return;
        }
        if (toolPreparing) {
            setHereStatus(getString(R.string.status_tool_wait));
            return;
        }
        toolPreparing = true;
        setHereStatus(getString(R.string.status_tool_wait));
        new Thread(() -> {
            boolean ok = prepareToolSync();
            runOnUiThread(() -> {
                toolPreparing = false;
                toolReady = ok;
                if (ok) {
                    action.run();
                } else {
                    if (screen == 0) {
                        mainStatus = getString(R.string.status_tool_fail);
                        refreshMainUi();
                    } else if (screen == 3) {
                        editStatus = getString(R.string.status_tool_fail);
                        refreshEditUi();
                    } else {
                        setHereStatus(getString(R.string.status_tool_fail));
                    }
                }
            });
        }).start();
    }

    /* ---------------------------------------------------------------- */
    /* 状态与显示                                                        */
    /* ---------------------------------------------------------------- */

    private void setHereStatus(String s) {
        if (screen == 0) {
            mainStatus = s;
            if (statusText != null) statusText.setText(s);
        } else if (screen == 2) {
            if (statusText != null) statusText.setText(s);
        } else if (screen == 3) {
            editStatus = s;
            if (statusText != null) statusText.setText(s);
        } else {
            if (statusText != null) statusText.setText(s);
        }
    }

    private static String typeName(int t) {
        if (t == 0) return "i32";
        if (t == 1) return "f32";
        if (t == 2) return "i64";
        if (t == 3) return "f64";
        if (t == 4) return "i8";
        return "i16";
    }

    private static String condName(int c) {
        if (c == 0) return "eq";
        if (c == 1) return "neq";
        if (c == 2) return "big";
        return "small";
    }

    private String typeLabelRes(int t) {
        if (t == 0) return getString(R.string.type_i32);
        if (t == 1) return getString(R.string.type_f32);
        if (t == 2) return getString(R.string.type_i64);
        if (t == 3) return getString(R.string.type_f64);
        if (t == 4) return getString(R.string.type_i8);
        return getString(R.string.type_i16);
    }

    private String condLabelRes(int c) {
        if (c == 0) return getString(R.string.cond_eq);
        if (c == 1) return getString(R.string.cond_neq);
        if (c == 2) return getString(R.string.cond_big);
        return getString(R.string.cond_small);
    }

    private boolean isFloatType(int t) {
        return t == 1 || t == 3;
    }

    private boolean validInput(int t, String s) {
        if (s == null || s.length() == 0) return false;
        int i = 0;
        int L = s.length();
        int digits = 0;
        int dots = 0;
        if (s.charAt(0) == '-') i = 1;
        for (; i < L; i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                digits++;
            } else if (c == '.' && isFloatType(t)) {
                dots++;
                if (dots > 1) return false;
            } else {
                return false;
            }
        }
        return digits > 0;
    }

    private boolean hasChar(String s, char want) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == want) return true;
        }
        return false;
    }

    private void refreshInputDisplay() {
        TextView tv = find(R.id.input_value);
        if (tv != null) {
            tv.setText(inputBuf.length() == 0 ? getString(R.string.input_zero) : inputBuf);
        }
    }

    private void appendDigit(String d) {
        if (screen != 0 && screen != 3) return;
        if (inputBuf.length() >= 16) return;
        inputBuf = inputBuf.concat(d);
        refreshInputDisplay();
    }

    private void appendDot() {
        if (screen != 0 && screen != 3) return;
        if (!isFloatType(typeIndex)) return;
        if (hasChar(inputBuf, '.')) return;
        if (inputBuf.length() == 0) inputBuf = getString(R.string.input_zero).concat(".");
        else if (inputBuf.length() < 16) inputBuf = inputBuf.concat(".");
        refreshInputDisplay();
    }

    private void appendMinus() {
        if (screen != 0 && screen != 3) return;
        if (inputBuf.length() == 0) {
            inputBuf = "-";
            refreshInputDisplay();
        }
    }

    private void clearInput() {
        inputBuf = "";
        refreshInputDisplay();
    }

    private void deleteLast() {
        if (inputBuf.length() > 0) {
            inputBuf = inputBuf.substring(0, inputBuf.length() - 1);
        }
        refreshInputDisplay();
    }

    private void bindKeypad() {
        int[] numIds = {R.id.key_0, R.id.key_1, R.id.key_2, R.id.key_3,
            R.id.key_4, R.id.key_5, R.id.key_6, R.id.key_7, R.id.key_8, R.id.key_9};
        for (int i = 0; i < numIds.length; i++) {
            final int fi = i;
            Button kb = find(numIds[i]);
            if (kb != null) {
                kb.setOnClickListener(v -> {
                    appendDigit(getString(R.string.digit_fmt, fi));
                });
            }
        }
        Button dot = find(R.id.key_dot);
        if (dot != null) dot.setOnClickListener(v -> appendDot());
        Button minus = find(R.id.key_minus);
        if (minus != null) minus.setOnClickListener(v -> appendMinus());
        Button clear = find(R.id.key_clear);
        if (clear != null) clear.setOnClickListener(v -> clearInput());
        Button del = find(R.id.key_del);
        if (del != null) del.setOnClickListener(v -> deleteLast());
    }

    /* ---------------------------------------------------------------- */
    /* 三步页                                                            */
    /* ---------------------------------------------------------------- */

    private void enterMain() {
        screen = 0;
        setContentView(R.layout.activity_main);
        statusText = find(R.id.status_text);
        typeBtns[0] = find(R.id.type_i32);
        typeBtns[1] = find(R.id.type_f32);
        typeBtns[2] = find(R.id.type_i64);
        typeBtns[3] = find(R.id.type_f64);
        typeBtns[4] = find(R.id.type_i8);
        typeBtns[5] = find(R.id.type_i16);
        for (int i = 0; i < 6; i++) {
            final int fi = i;
            if (typeBtns[i] != null) {
                typeBtns[i].setOnClickListener(v -> onTypeClick(fi));
            }
        }
        Button over = find(R.id.btn_overlay);
        if (over != null) over.setOnClickListener(v -> onOverlayClick());
        Button cond = find(R.id.btn_cond);
        if (cond != null) cond.setOnClickListener(v -> onCondClick());
        Button pick = find(R.id.btn_pick);
        if (pick != null) pick.setOnClickListener(v -> onPickClick());
        btnAction = find(R.id.btn_action);
        if (btnAction != null) btnAction.setOnClickListener(v -> onScanClick());
        btnShow = find(R.id.btn_show);
        if (btnShow != null) btnShow.setOnClickListener(v -> onShowClick());
        Button reset = find(R.id.btn_reset);
        if (reset != null) reset.setOnClickListener(v -> onResetClick());
        Button big = find(R.id.btn_big);
        if (big != null) big.setOnClickListener(v -> onQuickFilter("inc"));
        Button small = find(R.id.btn_small);
        if (small != null) small.setOnClickListener(v -> onQuickFilter("dec"));
        Button change = find(R.id.btn_change);
        if (change != null) change.setOnClickListener(v -> onQuickFilter("change"));
        Button same = find(R.id.btn_same);
        if (same != null) same.setOnClickListener(v -> onQuickFilter("same"));
        bindKeypad();
        refreshMainUi();
    }

    private void refreshMainUi() {
        if (screen != 0) return;
        TextView tv = find(R.id.target_text);
        if (tv != null) {
            tv.setText(targetPid > 0
                ? getString(R.string.target_set, targetPkg, targetPid)
                : getString(R.string.target_none));
        }
        if (typeBtns[0] != null) {
            for (int i = 0; i < 6; i++) {
                if (typeBtns[i] != null) {
                    typeBtns[i].setText(i == typeIndex
                        ? getString(R.string.type_on, typeLabelRes(i))
                        : getString(R.string.type_off, typeLabelRes(i)));
                }
            }
        }
        Button cond = find(R.id.btn_cond);
        if (cond != null) cond.setText(condLabelRes(condIndex));
        refreshInputDisplay();
        if (btnAction != null) {
            btnAction.setText((hasScan && candCount > 0)
                ? getString(R.string.scan_filter)
                : getString(R.string.scan_begin));
        }
        if (btnShow != null) {
            btnShow.setText(getString(R.string.btn_results, candCount));
        }
        if (statusText != null) statusText.setText(mainStatus);
    }

    private void onPickClick() {
        if (busy) {
            setHereStatus(getString(R.string.status_busy));
            return;
        }
        enterGames();
    }

    private void onShowClick() {
        if (busy) {
            setHereStatus(getString(R.string.status_busy));
            return;
        }
        if (candCount <= 0) {
            setHereStatus(getString(R.string.status_need_scan));
            return;
        }
        enterResults(0);
    }

    private void onResetClick() {
        if (busy) {
            setHereStatus(getString(R.string.status_busy));
            return;
        }
        hasScan = false;
        candCount = 0;
        candTrunc = false;
        inputBuf = "";
        mainStatus = getString(R.string.status_reset);
        refreshMainUi();
    }

    private void onTypeClick(int k) {
        if (busy) {
            setHereStatus(getString(R.string.status_busy));
            return;
        }
        if (screen != 0 || k == typeIndex) return;
        typeIndex = k;
        hasScan = false;
        candCount = 0;
        candTrunc = false;
        if (inputBuf.length() > 0 && !validInput(typeIndex, inputBuf)) inputBuf = "";
        mainStatus = getString(R.string.status_type_changed);
        refreshMainUi();
    }

    private void onCondClick() {
        if (busy) {
            setHereStatus(getString(R.string.status_busy));
            return;
        }
        if (screen != 0) return;
        condIndex = (condIndex + 1) % 4;
        hasScan = false;
        candCount = 0;
        candTrunc = false;
        mainStatus = getString(R.string.status_cond_changed);
        refreshMainUi();
    }

    private void onOverlayClick() {
        try {
            android.content.Intent it = new android.content.Intent();
            it.setAction("android.settings.action.MANAGE_OVERLAY_PERMISSION");
            startActivity(it);
            mainStatus = getString(R.string.status_overlay);
            if (screen == 0 && statusText != null) statusText.setText(mainStatus);
        } catch (java.lang.Exception e) {
            mainStatus = getString(R.string.overlay_fail);
            if (screen == 0 && statusText != null) statusText.setText(mainStatus);
        }
    }

    private void onScanClick() {
        if (busy) {
            setHereStatus(getString(R.string.status_busy));
            return;
        }
        if (targetPid <= 0) {
            setMainStatusOnly(getString(R.string.status_need_target));
            return;
        }
        if (!toolReady) {
            withTool(() -> onScanClick());
            return;
        }
        if (!validInput(typeIndex, inputBuf)) {
            setMainStatusOnly(getString(R.string.status_need_value));
            return;
        }
        final boolean first = !hasScan || candCount <= 0;
        final int pid = targetPid;
        final int ti = typeIndex;
        final String val = inputBuf;
        final String md = condName(condIndex);
        busy = true;
        setMainStatusOnly(getString(R.string.status_scanning));
        new Thread(() -> {
            String out;
            if (first) {
                out = sh(TOOL + " scan " + pid + " " + typeName(ti) + " " + md + " " + val + " " + STATE);
            } else {
                out = sh(TOOL + " refine " + pid + " " + typeName(ti) + " " + md + " " + val + " " + STATE);
            }
            runOnUiThread(() -> {
                busy = false;
                if (screen != 0) return;
                if (first) handleScanOut(out);
                else handleRefineOut(out);
            });
        }).start();
    }

    private void setMainStatusOnly(String s) {
        mainStatus = s;
        if (screen == 0 && statusText != null) statusText.setText(s);
    }

    private void handleScanOut(String out) {
        String ok = lineWithPrefix(out, "OK|");
        if (ok == null) {
            mainStatus = getString(R.string.status_err, errText(out));
            refreshMainUi();
            return;
        }
        String[] f = bars(ok, '|');
        int cnt = f.length > 1 ? toInt(f[1]) : 0;
        int tr = f.length > 2 ? toInt(f[2]) : 0;
        candCount = cnt;
        candTrunc = tr != 0;
        hasScan = cnt > 0;
        if (cnt <= 0) {
            hasScan = false;
            mainStatus = getString(R.string.status_zero);
            refreshMainUi();
        } else if (cnt <= AUTO_OPEN) {
            mainStatus = getString(R.string.status_one, cnt);
            refreshMainUi();
            enterResults(0);
        } else {
            mainStatus = getString(candTrunc ? R.string.status_hits_trunc : R.string.status_hits, cnt);
            refreshMainUi();
        }
    }

    private void handleRefineOut(String out) {
        String ok = lineWithPrefix(out, "OK|");
        if (ok == null) {
            mainStatus = getString(R.string.status_err, errText(out));
            refreshMainUi();
            return;
        }
        String[] f = bars(ok, '|');
        int cnt = f.length > 1 ? toInt(f[1]) : 0;
        candCount = cnt;
        candTrunc = false;
        hasScan = cnt > 0;
        if (cnt <= 0) {
            hasScan = false;
            mainStatus = getString(R.string.status_filter_zero);
            refreshMainUi();
        } else if (cnt <= AUTO_OPEN) {
            mainStatus = getString(R.string.status_one, cnt);
            refreshMainUi();
            enterResults(0);
        } else {
            mainStatus = getString(R.string.status_filtered, cnt);
            refreshMainUi();
        }
    }

    private void onQuickFilter(String mode) {
        if (busy) {
            setHereStatus(getString(R.string.status_busy));
            return;
        }
        if (targetPid <= 0) {
            setMainStatusOnly(getString(R.string.status_need_target));
            return;
        }
        if (!hasScan || candCount <= 0) {
            setMainStatusOnly(getString(R.string.status_need_scan));
            return;
        }
        if (!toolReady) {
            withTool(() -> onQuickFilter(mode));
            return;
        }
        final int pid = targetPid;
        final int ti = typeIndex;
        final String md = mode;
        busy = true;
        setMainStatusOnly(getString(R.string.status_scanning));
        new Thread(() -> {
            String out = sh(TOOL + " refine " + pid + " " + typeName(ti) + " " + md + " 0 " + STATE);
            runOnUiThread(() -> {
                busy = false;
                if (screen != 0) return;
                handleRefineOut(out);
            });
        }).start();
    }

    /* ---------------------------------------------------------------- */
    /* 选游戏页                                                          */
    /* ---------------------------------------------------------------- */

    private static boolean startsWithStr(String s, String p) {
        if (s == null || p == null) return false;
        if (s.length() < p.length()) return false;
        return s.substring(0, p.length()).equals(p);
    }

    private static boolean junkPkg(String p) {
        if (p == null || p.length() == 0) return true;
        if (p.charAt(0) == '.' || p.charAt(0) == '[') return true;
        if (!hasCharStatic(p, '.')) return true;
        if (hasCharStatic(p, ':')) return true;
        if (p.indexOf(" ") >= 0 || p.indexOf("/") >= 0) return true;
        if (p.equals(PKG)) return true;
        String[] bad = {"com.vivo.", "com.android.", "com.qualcomm.", "com.qti.",
            "com.tencent.soter", "org.codeaurora.", "com.pemPieProcess",
            "dsh.", "shizuku", "com.android.systemui"};
        for (int i = 0; i < bad.length; i++) {
            if (startsWithStr(p, bad[i])) return true;
        }
        return false;
    }

    private static boolean hasCharStatic(String s, char want) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == want) return true;
        }
        return false;
    }

    private void enterGames() {
        screen = 1;
        setContentView(R.layout.activity_games);
        statusText = find(R.id.status_text);
        int[] rowIds = {R.id.game_row_0, R.id.game_row_1, R.id.game_row_2, R.id.game_row_3,
            R.id.game_row_4, R.id.game_row_5, R.id.game_row_6, R.id.game_row_7};
        for (int i = 0; i < rowIds.length; i++) {
            final int fi = i;
            Button b = find(rowIds[i]);
            if (b != null) b.setOnClickListener(v -> onGameRowClick(fi));
        }
        Button prev = find(R.id.btn_prev);
        if (prev != null) prev.setOnClickListener(v -> onGamesPrev());
        Button next = find(R.id.btn_next);
        if (next != null) next.setOnClickListener(v -> onGamesNext());
        Button refresh = find(R.id.btn_refresh);
        if (refresh != null) refresh.setOnClickListener(v -> onGamesRefresh());
        Button back = find(R.id.btn_back);
        if (back != null) back.setOnClickListener(v -> onGamesBack());
        setHereStatus(getString(R.string.status_games_loading));
        loadGamesAsync();
    }

    private void onGamesRefresh() {
        if (busy) {
            setHereStatus(getString(R.string.status_busy));
            return;
        }
        setHereStatus(getString(R.string.status_games_loading));
        loadGamesAsync();
    }

    private void onGamesBack() {
        if (busy) {
            setHereStatus(getString(R.string.status_busy));
            return;
        }
        enterMain();
    }

    private int gamePages() {
        int p = (gameN + PER_GAMES - 1) / PER_GAMES;
        if (p < 1) p = 1;
        return p;
    }

    private void onGamesPrev() {
        if (busy) return;
        if (gamePage > 0) gamePage--;
        renderGames();
    }

    private void onGamesNext() {
        if (busy) return;
        if (gamePage + 1 < gamePages()) gamePage++;
        renderGames();
    }

    private void loadGamesAsync() {
        if (busy) return;
        busy = true;
        new Thread(() -> {
            String res = sh("ps -A");
            if (!looksLikePs(res)) {
                String out2 = shPlain("ps -A");
                if (looksLikePs(out2) || (out2 != null && out2.length() > 0)) res = out2;
            }
            final String fout = res;
            runOnUiThread(() -> {
                busy = false;
                if (screen != 1) return;
                parseGames(fout);
                gamePage = 0;
                renderGames();
            });
        }).start();
    }

    private void parseGames(String out) {
        gameN = 0;
        if (out == null) {
            setHereStatus(getString(R.string.status_games_fail));
            return;
        }
        String[] ls = linesOf(out);
        for (int i = 0; i < ls.length; i++) {
            String line = ls[i].trim();
            if (line.length() == 0) continue;
            String[] t = boxes(line);
            if (t.length < 8) continue;
            String user = t[0];
            if (!startsWithStr(user, "u0_a")) continue;
            String pidS = t[1];
            String name = t[t.length - 1];
            if (junkPkg(name)) continue;
            int pid = toInt(pidS);
            if (pid <= 0) continue;
            boolean dup = false;
            for (int k = 0; k < gameN; k++) {
                if (gamePkgs[k] != null && gamePkgs[k].equals(name)) {
                    dup = true;
                    break;
                }
            }
            if (dup) continue;
            if (gameN < MAX_GAMES) {
                gamePkgs[gameN] = name;
                gamePids[gameN] = pid;
                gameN++;
            }
        }
        if (gameN == 0 && !looksLikePs(out)) {
            setHereStatus(getString(R.string.status_err, errText(out)));
        } else if (gameN == 0) {
            setHereStatus(getString(R.string.games_empty));
        } else {
            setHereStatus(getString(R.string.status_games_count, gameN));
        }
    }

    private void renderGames() {
        if (screen != 1) return;
        int pages = gamePages();
        if (gamePage < 0) gamePage = 0;
        if (gamePage >= pages) gamePage = pages - 1;
        TextView pt = find(R.id.page_text);
        if (pt != null) pt.setText(getString(R.string.page_info, gamePage + 1, pages));
        int[] rowIds = {R.id.game_row_0, R.id.game_row_1, R.id.game_row_2, R.id.game_row_3,
            R.id.game_row_4, R.id.game_row_5, R.id.game_row_6, R.id.game_row_7};
        for (int i = 0; i < rowIds.length; i++) {
            Button b = find(rowIds[i]);
            if (b == null) continue;
            int idx = gamePage * PER_GAMES + i;
            if (idx < gameN) {
                b.setText(getString(R.string.game_row, gamePkgs[idx], gamePids[idx]));
                b.setVisibility(View.VISIBLE);
            } else {
                b.setVisibility(View.GONE);
            }
        }
    }

    private void onGameRowClick(int i) {
        if (busy) return;
        if (screen != 1) return;
        int idx = gamePage * PER_GAMES + i;
        if (idx >= gameN) return;
        String pkg = gamePkgs[idx];
        int pid = gamePids[idx];
        if (pkg == null || pkg.length() == 0 || pid <= 0) return;
        killAllLocks();
        targetPkg = pkg;
        targetPid = pid;
        hasScan = false;
        candCount = 0;
        candTrunc = false;
        inputBuf = "";
        mainStatus = getString(R.string.status_target, pkg);
        enterMain();
    }

    /* ---------------------------------------------------------------- */
    /* 结果页                                                            */
    /* ---------------------------------------------------------------- */

    private void enterResults(int page) {
        screen = 2;
        resPage = page < 0 ? 0 : page;
        setContentView(R.layout.activity_results);
        statusText = find(R.id.status_text);
        TextView rt = find(R.id.res_target);
        if (rt != null) rt.setText(getString(R.string.res_target, targetPkg));
        int[] rowIds = {R.id.res_row_0, R.id.res_row_1, R.id.res_row_2,
            R.id.res_row_3, R.id.res_row_4, R.id.res_row_5};
        for (int i = 0; i < rowIds.length; i++) {
            final int fi = i;
            Button b = find(rowIds[i]);
            if (b != null) {
                b.setVisibility(View.GONE);
                b.setOnClickListener(v -> onResRowClick(fi));
            }
        }
        Button prev = find(R.id.btn_prev);
        if (prev != null) prev.setOnClickListener(v -> onResPrev());
        Button next = find(R.id.btn_next);
        if (next != null) next.setOnClickListener(v -> onResNext());
        Button refresh = find(R.id.btn_refresh);
        if (refresh != null) refresh.setOnClickListener(v -> onResRefresh());
        Button lockPage = find(R.id.btn_lock_page);
        if (lockPage != null) lockPage.setOnClickListener(v -> onLockPage());
        Button unLockPage = find(R.id.btn_unlock_page);
        if (unLockPage != null) unLockPage.setOnClickListener(v -> onUnlockPage());
        Button back = find(R.id.btn_back);
        if (back != null) back.setOnClickListener(v -> onResBack());
        for (int i = 0; i < PER_RES; i++) {
            resAddr[i] = "";
            resVal[i] = "";
        }
        refreshResults();
    }

    private void onResRefresh() {
        if (busy) return;
        refreshResults();
    }

    private void onResBack() {
        if (busy) return;
        enterMain();
    }

    private void refreshResultRowLabels() {
        if (screen != 2) return;
        int[] rowIds = {R.id.res_row_0, R.id.res_row_1, R.id.res_row_2,
            R.id.res_row_3, R.id.res_row_4, R.id.res_row_5};
        for (int i = 0; i < PER_RES; i++) {
            if (resAddr[i] == null || resAddr[i].length() == 0) continue;
            Button b = find(rowIds[i]);
            if (b == null) continue;
            int idx = resPage * PER_RES + i;
            String addrDisp = getString(R.string.add_fmt, resAddr[i]);
            if (isLocked(resAddr[i])) {
                b.setText(getString(R.string.res_row_locked, idx + 1, addrDisp, resVal[i]));
            } else {
                b.setText(getString(R.string.res_row, idx + 1, addrDisp, resVal[i]));
            }
            b.setVisibility(View.VISIBLE);
        }
    }

    private void onLockPage() {
        if (busy) {
            setHereStatus(getString(R.string.status_busy));
            return;
        }
        if (!toolReady) {
            withTool(() -> onLockPage());
            return;
        }
        int locked = 0;
        for (int i = 0; i < PER_RES; i++) {
            if (resAddr[i] == null || resAddr[i].length() == 0) continue;
            if (!isLocked(resAddr[i])) startLock(resAddr[i], typeIndex, resVal[i]);
            if (isLocked(resAddr[i])) locked++;
        }
        if (locked == 0) setHereStatus(getString(R.string.status_lock_none));
        else setHereStatus(getString(R.string.status_lock_page, locked));
        refreshResultRowLabels();
    }

    private void onUnlockPage() {
        if (busy) {
            setHereStatus(getString(R.string.status_busy));
            return;
        }
        int un = 0;
        for (int i = 0; i < PER_RES; i++) {
            if (resAddr[i] == null || resAddr[i].length() == 0) continue;
            int idx = lockIndex(resAddr[i]);
            if (idx >= 0) {
                stopLockAt(idx);
                un++;
            }
        }
        if (un == 0) setHereStatus(getString(R.string.status_unlock_none));
        else setHereStatus(getString(R.string.status_unlock_page, un));
        refreshResultRowLabels();
    }

    private void onResPrev() {
        if (busy) return;
        if (resPage > 0) {
            resPage--;
            refreshResults();
        }
    }

    private void onResNext() {
        if (busy) return;
        int pages = (resTotal + PER_RES - 1) / PER_RES;
        if (resPage + 1 < pages) {
            resPage++;
            refreshResults();
        }
    }

    private void refreshResults() {
        if (busy) return;
        if (targetPid <= 0) {
            setHereStatus(getString(R.string.status_need_target));
            return;
        }
        if (candCount <= 0) {
            setHereStatus(getString(R.string.games_empty));
            return;
        }
        int off = resPage * PER_RES;
        final int pid = targetPid;
        final int ti = typeIndex;
        final int offV = off;
        busy = true;
        setHereStatus(getString(R.string.status_res_loading));
        int[] rowIds = {R.id.res_row_0, R.id.res_row_1, R.id.res_row_2,
            R.id.res_row_3, R.id.res_row_4, R.id.res_row_5};
        for (int i = 0; i < rowIds.length; i++) {
            Button b = find(rowIds[i]);
            if (b != null) b.setVisibility(View.GONE);
            resAddr[i] = "";
            resVal[i] = "";
        }
        new Thread(() -> {
            String out = sh(TOOL + " show " + pid + " " + typeName(ti) + " " + STATE
                + " " + offV + " " + PER_RES);
            runOnUiThread(() -> {
                busy = false;
                if (screen != 2) return;
                applyShow(out, offV);
            });
        }).start();
    }

    private void applyShow(String out, int off) {
        String c = lineWithPrefix(out, "CNT|");
        if (c == null) {
            TextView st = find(R.id.res_summary);
            if (st != null) st.setText(getString(R.string.res_empty));
            setHereStatus(getString(R.string.status_err, errText(out)));
            return;
        }
        String[] cf = bars(c, '|');
        resTotal = cf.length > 1 ? toInt(cf[1]) : 0;
        TextView sum = find(R.id.res_summary);
        if (sum != null) sum.setText(getString(R.string.res_summary, resTotal, resPage + 1));
        int pages = (resTotal + PER_RES - 1) / PER_RES;
        if (pages < 1) pages = 1;
        TextView pi = find(R.id.res_page_info);
        if (pi != null) pi.setText(getString(R.string.page_info, resPage + 1, pages));

        int[] rowIds = {R.id.res_row_0, R.id.res_row_1, R.id.res_row_2,
            R.id.res_row_3, R.id.res_row_4, R.id.res_row_5};
        for (int i = 0; i < rowIds.length; i++) {
            Button b = find(rowIds[i]);
            if (b != null) b.setVisibility(View.GONE);
            resAddr[i] = "";
            resVal[i] = "";
        }
        if (resTotal <= 0) {
            setHereStatus(getString(R.string.res_empty));
            return;
        }
        String[] ls = linesOf(out);
        for (int li = 0; li < ls.length; li++) {
            String ln = ls[li].trim();
            if (!ln.startsWith("R|")) continue;
            String[] f = bars(ln, '|');
            if (f.length < 4) continue;
            int idx = toInt(f[1]);
            int j = idx - off;
            if (j < 0 || j >= PER_RES) continue;
            String addrHex = f[2];
            String valS = f[3];
            resAddr[j] = addrHex;
            resVal[j] = valS;
            Button b = find(rowIds[j]);
            if (b == null) continue;
            String addrDisp = getString(R.string.add_fmt, addrHex);
            if (isLocked(addrHex)) {
                b.setText(getString(R.string.res_row_locked, idx + 1, addrDisp, valS));
            } else {
                b.setText(getString(R.string.res_row, idx + 1, addrDisp, valS));
            }
            b.setVisibility(View.VISIBLE);
        }
        setHereStatus(getString(R.string.status_res_ready));
    }

    private void onResRowClick(int i) {
        if (busy) return;
        if (screen != 2 || i < 0 || i >= PER_RES) return;
        if (resAddr[i] == null || resAddr[i].length() == 0) return;
        editAddr = resAddr[i];
        editVal = resVal[i];
        inputBuf = "";
        editStatus = getString(R.string.edit_idle);
        enterEdit();
    }

    /* ---------------------------------------------------------------- */
    /* 改写页                                                            */
    /* ---------------------------------------------------------------- */

    private void enterEdit() {
        screen = 3;
        setContentView(R.layout.activity_edit);
        statusText = find(R.id.status_text);
        Button write = find(R.id.btn_write);
        if (write != null) write.setOnClickListener(v -> onEditWrite());
        Button lock = find(R.id.btn_edit_lock);
        if (lock != null) lock.setOnClickListener(v -> onEditLockClick());
        Button back = find(R.id.btn_edit_back);
        if (back != null) back.setOnClickListener(v -> onEditBack());
        bindKeypad();
        refreshEditUi();
    }

    private void refreshEditUi() {
        if (screen != 3) return;
        TextView info = find(R.id.edit_info);
        if (info != null) {
            info.setText(getString(R.string.edit_info,
                getString(R.string.add_fmt, editAddr), editVal));
        }
        refreshInputDisplay();
        Button lock = find(R.id.btn_edit_lock);
        if (lock != null) {
            lock.setText(isLocked(editAddr)
                ? getString(R.string.lock_on)
                : getString(R.string.lock_off));
        }
        if (statusText != null) statusText.setText(editStatus);
    }

    private void onEditBack() {
        if (busy) return;
        inputBuf = "";
        enterResults(resPage);
    }

    private void onEditWrite() {
        if (busy) {
            setHereStatus(getString(R.string.status_busy));
            return;
        }
        if (!toolReady) {
            withTool(() -> onEditWrite());
            return;
        }
        if (!validInput(typeIndex, inputBuf)) {
            editStatus = getString(R.string.status_invalid);
            refreshEditUi();
            return;
        }
        final int pid = targetPid;
        final int ti = typeIndex;
        final String addr = editAddr;
        final String val = inputBuf;
        busy = true;
        editStatus = getString(R.string.status_writing);
        refreshEditUi();
        new Thread(() -> {
            String out = sh(TOOL + " write " + pid + " " + typeName(ti) + " " + addr + " " + val);
            runOnUiThread(() -> {
                busy = false;
                if (screen != 3) return;
                String ok = lineWithPrefix(out, "OK|");
                if (ok == null) {
                    editStatus = getString(R.string.status_err, errText(out));
                    refreshEditUi();
                    return;
                }
                String[] f = bars(ok, '|');
                String oldV = f.length > 1 ? f[1] : "?";
                String newV = f.length > 2 ? f[2] : val;
                editVal = newV;
                inputBuf = "";
                editStatus = getString(R.string.status_write_ok, oldV, newV);
                refreshEditUi();
            });
        }).start();
    }

    private int lockIndex(String addr) {
        for (int i = 0; i < lockN; i++) {
            if (lockAddr[i] != null && lockAddr[i].equals(addr)) return i;
        }
        return -1;
    }

    private boolean isLocked(String addr) {
        return lockIndex(addr) >= 0;
    }

    private boolean startLock(String addr, int ti, String val) {
        if (addr == null || addr.length() == 0) return false;
        if (isLocked(addr)) return true;
        if (!toolReady) return false;
        if (lockN >= MAX_LOCKS) return false;
        String cmd = TOOL + " hold " + targetPid + " " + typeName(ti) + " " + addr
            + " " + val + " " + android.os.Process.myPid() + " 2>&1";
        try {
            java.lang.Process p = java.lang.Runtime.getRuntime().exec(
                new String[]{"/system/bin/su", "-c", cmd});
            if (p == null) return false;
            lockAddr[lockN] = addr;
            lockType[lockN] = ti;
            lockVal[lockN] = val;
            lockProc[lockN] = p;
            lockN++;
            return true;
        } catch (java.lang.Exception e) {
            return false;
        }
    }

    private void stopLockAt(int idx) {
        if (idx < 0 || idx >= lockN) return;
        if (lockProc[idx] != null) {
            lockProc[idx].destroyForcibly();
        }
        for (int i = idx; i < lockN - 1; i++) {
            lockAddr[i] = lockAddr[i + 1];
            lockType[i] = lockType[i + 1];
            lockVal[i] = lockVal[i + 1];
            lockProc[i] = lockProc[i + 1];
        }
        lockN--;
        lockAddr[lockN] = null;
        lockVal[lockN] = null;
        lockProc[lockN] = null;
    }

    private void killAllLocks() {
        for (int i = 0; i < lockN; i++) {
            if (lockProc[i] != null) lockProc[i].destroyForcibly();
            lockAddr[i] = null;
            lockVal[i] = null;
            lockProc[i] = null;
        }
        lockN = 0;
    }

    private void onEditLockClick() {
        if (busy) {
            setHereStatus(getString(R.string.status_busy));
            return;
        }
        if (!toolReady) {
            withTool(() -> onEditLockClick());
            return;
        }
        int idx = lockIndex(editAddr);
        if (idx >= 0) {
            stopLockAt(idx);
            editStatus = getString(R.string.status_hold_stopped);
            refreshEditUi();
            return;
        }
        String v = validInput(typeIndex, inputBuf) ? inputBuf : editVal;
        if (!validInput(typeIndex, v)) {
            editStatus = getString(R.string.status_invalid);
            refreshEditUi();
            return;
        }
        if (startLock(editAddr, typeIndex, v)) {
            inputBuf = "";
            editStatus = getString(R.string.status_hold_started, v);
        } else {
            editStatus = getString(R.string.status_hold_fail);
        }
        refreshEditUi();
    }
}
